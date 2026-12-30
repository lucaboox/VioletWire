package com.violetwire.app.core

import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VodDownloadsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val hits = ConcurrentHashMap<String, Int>()
    private lateinit var server: MockWebServer
    private lateinit var downloads: VodDownloads
    private lateinit var service: ServiceController<VodDownloadService>

    @Volatile
    private var refuseLastPart = false

    private val vod = VodItem("twitch", "123", "someone", "Someone", "A title", durationSecs = 30)

    @Before
    fun setUp() {
        server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val name = request.path.orEmpty().removePrefix("/")
                    hits.merge(name, 1, Int::plus)
                    return when {
                        name == "index.m3u8" -> MockResponse().setBody(PLAYLIST)
                        // Twitch refuses the address its own playlists give for muted parts.
                        name.endsWith("-unmuted.ts") || (name == "2.ts" && refuseLastPart) ->
                            MockResponse().setResponseCode(403)
                        else -> MockResponse().setBody("x".repeat(50_000))
                    }
                }
            }
            start(InetAddress.getByName("127.0.0.1"), 0)
        }
        downloads = VodDownloads.get(app)
        downloads.manager.requirements = Requirements(0)
        downloads.manager.minRetryCount = 0
        service = Robolectric.buildService(VodDownloadService::class.java).create()
    }

    @After
    fun tearDown() {
        service.destroy()
        // The service remembers its manager for the life of the app; each test needs a new one.
        DownloadService.clearDownloadManagerHelpers()
        downloads.release()
        VodDownloads::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        server.shutdown()
    }

    private val quality get() = VodQuality("720p60", "http://127.0.0.1:${server.port}/index.m3u8", 3_000_000)

    /** Hands the requests the app made to the service, as Android would. */
    private fun deliver() {
        while (true) {
            val intent = shadowOf(app).nextStartedService ?: break
            service.get().onStartCommand(intent, 0, 1)
        }
    }

    private fun waitFor(what: String, check: (List<VodDownload>) -> Boolean): List<VodDownload> {
        repeat(250) {
            shadowOf(Looper.getMainLooper()).idle()
            val items = runBlocking { downloads.list() }
            if (check(items)) return items
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for $what: ${runBlocking { downloads.list() }}")
    }

    private fun readOffline(name: String): ByteArray =
        DataSourceInputStream(
            downloads.offlineFactory.createDataSource(),
            DataSpec(Uri.parse(quality.url.replace("index.m3u8", name))),
        ).use { it.readBytes() }

    @Test
    fun savesEveryPartIncludingMutedOnesForOfflineUse() {
        downloads.start(vod, quality)
        deliver()
        val item = waitFor("the download") { it.singleOrNull()?.state == VodDownloadState.COMPLETED }.single()
        assertEquals(VodDownloadInfo(vod, "720p60"), item.info)
        assertEquals(100f, item.percent)
        assertEquals(1, hits["1-muted.ts"])
        assertFalse(hits.containsKey("1-unmuted.ts"))

        server.shutdown()
        assertEquals(PLAYLIST, String(readOffline("index.m3u8")))
        for (part in listOf("0.ts", "1-unmuted.ts", "2.ts")) assertEquals(50_000, readOffline(part).size)
    }

    @Test
    fun retryFetchesOnlyWhatIsMissing() {
        refuseLastPart = true
        downloads.start(vod, quality)
        deliver()
        waitFor("the failure") { it.singleOrNull()?.state == VodDownloadState.FAILED }

        refuseLastPart = false
        runBlocking { downloads.retry(vod.key) }
        deliver()
        waitFor("the retry") { it.single().state == VodDownloadState.COMPLETED }
        assertEquals(1, hits["0.ts"])
        assertEquals(1, hits["1-muted.ts"])
    }

    @Test
    fun pausedDownloadsStayPausedUntilResumed() {
        downloads.manager.requirements = Requirements(Requirements.DEVICE_CHARGING)
        downloads.start(vod, quality)
        deliver()
        waitFor("the queue") { it.singleOrNull()?.state == VodDownloadState.WAITING_FOR_NETWORK }
        downloads.pause(vod.key)
        deliver()
        waitFor("the pause") { it.single().state == VodDownloadState.PAUSED }
        downloads.manager.requirements = Requirements(0)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(VodDownloadState.PAUSED, runBlocking { downloads.list() }.single().state)
        downloads.resume(vod.key)
        deliver()
        waitFor("the download") { it.single().state == VodDownloadState.COMPLETED }
    }

    @Test
    fun deletingFreesTheSpace() {
        downloads.start(vod, quality)
        deliver()
        waitFor("the download") { it.singleOrNull()?.state == VodDownloadState.COMPLETED }
        downloads.savePosition(vod.key, 60_000, 600_000)
        val folder = File(app.filesDir, "vod-downloads")
        fun saved() = folder.walk().filter { it.isFile && it.extension == "exo" }.sumOf { it.length() }
        assertTrue(saved() > 150_000)

        downloads.delete(vod.key)
        deliver()
        waitFor("the removal") { it.isEmpty() }
        assertEquals(0L, saved())
        assertEquals(0L, downloads.savedPosition(vod.key))
    }

    @Test
    fun showsANotificationWhileDownloading() {
        downloads.start(vod, quality)
        deliver()
        waitFor("the download") { it.singleOrNull()?.state == VodDownloadState.COMPLETED }
        assertNotNull(shadowOf(service.get()).lastForegroundNotification)
    }

    @Test
    fun remembersWhereToContinueUntilTheVideoIsFinished() {
        downloads.savePosition(vod.key, 60_000, 600_000)
        assertEquals(60_000L, downloads.savedPosition(vod.key))
        downloads.savePosition(vod.key, 595_000, 600_000)
        assertEquals(0L, downloads.savedPosition(vod.key))
    }

    private companion object {
        val PLAYLIST = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:10
            #EXT-X-PLAYLIST-TYPE:EVENT
            #EXT-X-MEDIA-SEQUENCE:0
            #EXTINF:10.000,
            0.ts
            #EXTINF:10.000,
            1-unmuted.ts
            #EXTINF:10.000,
            2.ts
            #EXT-X-ENDLIST
        """.trimIndent() + "\n"
    }
}
