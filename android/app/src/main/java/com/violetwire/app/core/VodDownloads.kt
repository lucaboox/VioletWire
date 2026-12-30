package com.violetwire.app.core

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.scheduler.Scheduler
import com.violetwire.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.concurrent.Executors

@Serializable
data class VodItem(
    val platform: String,
    val id: String,
    val channel: String,
    @SerialName("display_name") val displayName: String,
    val title: String = "",
    @SerialName("game_name") val gameName: String = "",
    @SerialName("thumbnail_url") val thumbnailUrl: String? = null,
    @SerialName("duration_secs") val durationSecs: Long = 0,
    @SerialName("created_at") val createdAt: String = "",
    val views: Long = 0,
    val recording: Boolean = false,
) {
    val key: String get() = "$platform:$id"
}

@Serializable
data class VodQuality(
    val name: String,
    val url: String,
    val bandwidth: Long = 0,
) {
    val label: String get() = if (name == "audio_only") "Audio only" else name

    /** Close to the real size: playlists give the average rate. */
    fun estimatedBytes(durationSecs: Long): Long = bandwidth / 8 * durationSecs
}

/** Stored with the download itself, so the Downloads tab works without a connection. */
@Serializable
data class VodDownloadInfo(val vod: VodItem, val quality: String)

enum class VodDownloadState { QUEUED, WAITING_FOR_NETWORK, DOWNLOADING, PAUSED, COMPLETED, FAILED, REMOVING }

data class VodDownload(
    val info: VodDownloadInfo,
    val state: VodDownloadState,
    val percent: Float,
    val bytes: Long,
    val url: String,
) {
    val key: String get() = info.vod.key
}

/** Twitch lists muted parts under a name its servers refuse; the playable copy ends in `-muted`. */
internal fun playableSegment(url: String): String = url.replace("-unmuted.ts", "-muted.ts")

/** Past broadcasts saved for offline viewing, kept in the app's private storage. */
@OptIn(UnstableApi::class)
class VodDownloads internal constructor(private val context: Context) {
    private val prefs = context.getSharedPreferences("violetwire_vods", Context.MODE_PRIVATE)
    private val folder = File(context.filesDir, "vod-downloads")
    private val database = StandaloneDatabaseProvider(context)
    private val cache = SimpleCache(folder, NoOpCacheEvictor(), database)

    val networkFactory: DataSource.Factory = ResolvingDataSource.Factory(
        DefaultHttpDataSource.Factory().setConnectTimeoutMs(15_000).setReadTimeoutMs(15_000),
    ) { spec -> spec.withUri(Uri.parse(playableSegment(spec.uri.toString()))) }

    /** Reads saved videos only and never falls back to the network. */
    val offlineFactory: DataSource.Factory = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(null)
        .setCacheWriteDataSinkFactory(null)

    val manager: DownloadManager =
        DownloadManager(context, database, cache, networkFactory, Executors.newFixedThreadPool(4)).apply {
            maxParallelDownloads = 2
            requirements = requirementsFor(wifiOnly)
        }

    var wifiOnly: Boolean
        get() = prefs.getBoolean("wifi_only", true)
        set(value) {
            prefs.edit().putBoolean("wifi_only", value).apply()
            manager.requirements = requirementsFor(value)
            if (manager.currentDownloads.isNotEmpty()) resumeInBackground()
        }

    val freeBytes: Long get() = context.filesDir.usableSpace

    private fun requirementsFor(wifiOnly: Boolean) =
        Requirements(if (wifiOnly) Requirements.NETWORK_UNMETERED else Requirements.NETWORK)

    fun start(vod: VodItem, quality: VodQuality) {
        val info = VodDownloadInfo(vod, quality.label)
        val request = DownloadRequest.Builder(vod.key, Uri.parse(quality.url))
            .setMimeType(MimeTypes.APPLICATION_M3U8)
            .setData(VioletWireCore.json.encodeToString(info).toByteArray())
            .build()
        DownloadService.sendAddDownload(context, VodDownloadService::class.java, request, false)
    }

    fun pause(key: String) = setStopReason(key, STOP_PAUSED)

    fun resume(key: String) = setStopReason(key, Download.STOP_REASON_NONE)

    private fun setStopReason(key: String, reason: Int) =
        DownloadService.sendSetStopReason(context, VodDownloadService::class.java, key, reason, false)

    /** Keeps the parts that already arrived. */
    suspend fun retry(key: String) {
        val request = withContext(Dispatchers.IO) { manager.downloadIndex.getDownload(key)?.request } ?: return
        DownloadService.sendAddDownload(context, VodDownloadService::class.java, request, false)
    }

    fun delete(key: String) {
        prefs.edit().remove("position:$key").apply()
        DownloadService.sendRemoveDownload(context, VodDownloadService::class.java, key, false)
    }

    /** Continues downloads that were cut off when the app or phone was closed. */
    suspend fun resumeUnfinished() {
        val unfinished = withContext(Dispatchers.IO) {
            manager.downloadIndex.getDownloads(
                Download.STATE_QUEUED,
                Download.STATE_DOWNLOADING,
                Download.STATE_REMOVING,
                Download.STATE_RESTARTING,
            ).use { it.count > 0 }
        }
        if (unfinished) resumeInBackground()
    }

    private fun resumeInBackground() {
        // Android refuses this if the app left the screen in the meantime; the next launch retries.
        runCatching { DownloadService.start(context, VodDownloadService::class.java) }
    }

    /** Newest first. Call from the main thread. */
    suspend fun list(): List<VodDownload> {
        // The index is only written every few seconds, so running downloads report their own progress.
        val running = manager.currentDownloads.associateBy { it.request.id }
        val waiting = manager.notMetRequirements != 0
        return withContext(Dispatchers.IO) {
            val saved = mutableListOf<Download>()
            manager.downloadIndex.getDownloads().use { cursor ->
                while (cursor.moveToNext()) saved += cursor.download
            }
            saved.sortedByDescending { it.startTimeMs }.mapNotNull { stored ->
                val download = running[stored.request.id] ?: stored
                val info = runCatching {
                    VioletWireCore.json.decodeFromString<VodDownloadInfo>(String(download.request.data))
                }.getOrNull() ?: return@mapNotNull null
                VodDownload(
                    info = info,
                    state = stateOf(download, waiting),
                    percent = if (download.state == Download.STATE_COMPLETED) {
                        100f
                    } else {
                        download.percentDownloaded.coerceIn(0f, 100f)
                    },
                    bytes = download.bytesDownloaded,
                    url = download.request.uri.toString(),
                )
            }
        }
    }

    private fun stateOf(download: Download, waiting: Boolean) = when (download.state) {
        Download.STATE_COMPLETED -> VodDownloadState.COMPLETED
        Download.STATE_FAILED -> VodDownloadState.FAILED
        Download.STATE_DOWNLOADING -> VodDownloadState.DOWNLOADING
        Download.STATE_REMOVING -> VodDownloadState.REMOVING
        Download.STATE_STOPPED -> VodDownloadState.PAUSED
        else -> if (waiting) VodDownloadState.WAITING_FOR_NETWORK else VodDownloadState.QUEUED
    }

    fun savedPosition(key: String): Long = prefs.getLong("position:$key", 0)

    /** Remembers where to continue, or starts over once the video was watched to the end. */
    fun savePosition(key: String, positionMs: Long, durationMs: Long) {
        val finished = durationMs > 0 && positionMs > durationMs - 15_000
        prefs.edit().apply {
            if (finished || positionMs < 5_000) remove("position:$key") else putLong("position:$key", positionMs)
        }.apply()
    }

    internal fun release() {
        manager.release()
        cache.release()
        database.close()
    }

    companion object {
        private const val STOP_PAUSED = 1

        @Volatile
        private var instance: VodDownloads? = null

        /** Create it from the main thread: the download manager reports there. */
        fun get(context: Context): VodDownloads = instance ?: synchronized(this) {
            instance ?: VodDownloads(context.applicationContext).also { instance = it }
        }
    }
}

@OptIn(UnstableApi::class)
class VodDownloadService : DownloadService(
    NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL_ID,
    R.string.vod_downloads_channel,
    0,
) {
    override fun getDownloadManager(): DownloadManager = VodDownloads.get(this).manager

    // Restarting from a system job is not allowed on current Android versions, so
    // MainActivity picks unfinished downloads up again instead.
    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(
        downloads: MutableList<Download>,
        notMetRequirements: Int,
    ): Notification {
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
        return DownloadNotificationHelper(this, CHANNEL_ID).buildProgressNotification(
            this,
            android.R.drawable.stat_sys_download,
            open,
            null,
            downloads,
            notMetRequirements,
        )
    }

    // A restart by the system could not show its notification from the background and would crash.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    /** Android 15 and later cap background downloads at six hours a day. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        downloadManager.pauseDownloads()
        stopSelf()
    }

    private companion object {
        const val NOTIFICATION_ID = 41
        const val CHANNEL_ID = "vod-downloads"
    }
}
