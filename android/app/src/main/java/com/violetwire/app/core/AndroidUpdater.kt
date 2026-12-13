package com.violetwire.app.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdate(
    val version: String,
    val tag: String,
    val apkUrl: String,
    val apkName: String,
    val sizeBytes: Long,
    val releaseUrl: String,
    val notes: String,
)

sealed class UpdateState {
    data object Idle : UpdateState()
    data object Checking : UpdateState()
    data object UpToDate : UpdateState()
    data class Available(val update: AppUpdate) : UpdateState()
    data class Downloading(val update: AppUpdate, val progress: Float) : UpdateState()
    data class ReadyToInstall(val update: AppUpdate, val apkFile: File) : UpdateState()
    data class NeedsInstallPermission(val update: AppUpdate, val apkFile: File) : UpdateState()
    data class Error(val message: String) : UpdateState()
}

enum class InstallOutcome {
    Launched,
    NeedsPermission,
    Failed,
}

@Serializable
private data class GhRelease(
    @SerialName("tag_name") val tagName: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
    val draft: Boolean = false,
    val body: String? = null,
    val assets: List<GhAsset> = emptyList(),
)

@Serializable
private data class GhAsset(
    val name: String = "",
    val size: Long = 0,
    @SerialName("browser_download_url") val downloadUrl: String = "",
)

object AndroidUpdater {
    private const val RELEASES_API = "https://api.github.com/repos/lucaboox/VioletWire/releases?per_page=8"
    private const val ALLOWED_DOWNLOAD_PREFIX = "https://github.com/lucaboox/VioletWire/releases/download/"
    private val ALLOWED_REDIRECT_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
    )
    private val json = Json { ignoreUnknownKeys = true }

    fun currentVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty().ifEmpty { "0.0.0" }

    fun normalizeTagVersion(tag: String): String =
        tag.trim().removePrefix("rust-v").removePrefix("v")

    /** Semver + prerelease comparison matching Desktop's updater. */
    fun isNewerVersion(candidate: String, current: String): Boolean {
        val c = parseVersion(candidate) ?: return false
        val cur = parseVersion(current) ?: return false
        for (i in 0 until 3) {
            if (c.core[i] != cur.core[i]) return c.core[i] > cur.core[i]
        }
        // Stable release beats any pre-release of the same core version.
        if (c.pre.isEmpty() && cur.pre.isEmpty()) return false
        if (c.pre.isEmpty()) return true
        if (cur.pre.isEmpty()) return false
        val maxLen = maxOf(c.pre.size, cur.pre.size)
        for (i in 0 until maxLen) {
            val a = c.pre.getOrNull(i) ?: return false
            val b = cur.pre.getOrNull(i) ?: return true
            val ai = a.toLongOrNull()
            val bi = b.toLongOrNull()
            val cmp = when {
                ai != null && bi != null -> ai.compareTo(bi)
                ai != null -> -1
                bi != null -> 1
                else -> a.compareTo(b)
            }
            if (cmp != 0) return cmp > 0
        }
        return false
    }

    private data class ParsedVersion(val core: List<Long>, val pre: List<String>)

    private fun parseVersion(raw: String): ParsedVersion? {
        val clean = normalizeTagVersion(raw).substringBefore('+')
        val parts = clean.split('-', limit = 2)
        val nums = parts[0].split('.').map { it.toLongOrNull() ?: return null }
        if (nums.size < 2) return null
        val core = listOf(nums[0], nums[1], nums.getOrElse(2) { 0L })
        val pre = parts.getOrNull(1)?.split('.')?.filter { it.isNotEmpty() }.orEmpty()
        return ParsedVersion(core, pre)
    }

    suspend fun checkForUpdate(currentVersion: String): Result<AppUpdate?> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(RELEASES_API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 12_000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "VioletWire-Android/$currentVersion")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("GitHub answered HTTP $code.")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val releases = json.decodeFromString<List<GhRelease>>(body)
                var best: AppUpdate? = null
                for (rel in releases) {
                    if (rel.draft) continue
                    val apk = rel.assets.firstOrNull {
                        it.name.endsWith(".apk", ignoreCase = true) &&
                            it.downloadUrl.startsWith(ALLOWED_DOWNLOAD_PREFIX)
                    } ?: continue
                    val ver = normalizeTagVersion(rel.tagName)
                    if (!isNewerVersion(ver, currentVersion)) continue
                    if (best == null || isNewerVersion(ver, best.version)) {
                        best = AppUpdate(
                            version = ver,
                            tag = rel.tagName,
                            apkUrl = apk.downloadUrl,
                            apkName = apk.name,
                            sizeBytes = apk.size,
                            releaseUrl = rel.htmlUrl.ifBlank {
                                "https://github.com/lucaboox/VioletWire/releases/tag/${rel.tagName}"
                            },
                            notes = rel.body.orEmpty().trim(),
                        )
                    }
                }
                best
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun downloadApk(
        context: Context,
        update: AppUpdate,
        onProgress: (Float) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            if (!update.apkUrl.startsWith(ALLOWED_DOWNLOAD_PREFIX)) {
                throw IllegalArgumentException("Untrusted APK download URL.")
            }
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            // Remove older cached APKs before downloading.
            dir.listFiles()?.forEach { runCatching { it.delete() } }

            val safeName = "VioletWire-${update.version.replace(Regex("[^A-Za-z0-9._-]"), "_")}.apk"
            val partFile = File(dir, "$safeName.part")
            val finalFile = File(dir, safeName)

            val conn = openValidatedConnection(update.apkUrl, currentVersion(context))
            try {
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: update.sizeBytes
                var downloaded = 0L
                val buf = ByteArray(32 * 1024)
                var firstBytes: ByteArray? = null

                conn.inputStream.use { input ->
                    FileOutputStream(partFile).use { out ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n <= 0) break
                            if (firstBytes == null && n >= 4) {
                                firstBytes = buf.copyOfRange(0, 4)
                            }
                            out.write(buf, 0, n)
                            downloaded += n
                            if (total > 0) {
                                onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
                // Verify ZIP/APK magic header (`PK\x03\x04`) and non-trivial size.
                val magic = firstBytes
                if (downloaded < 100_000 || magic == null ||
                    magic[0] != 0x50.toByte() || magic[1] != 0x4B.toByte() ||
                    magic[2] != 0x03.toByte() || magic[3] != 0x04.toByte()
                ) {
                    partFile.delete()
                    throw IllegalStateException("Downloaded file is not a valid Android APK.")
                }
                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }
                onProgress(1f)
                finalFile
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun openValidatedConnection(startUrl: String, version: String): HttpURLConnection {
        var current = startUrl
        repeat(6) {
            val url = URL(current)
            if (url.protocol != "https" || url.host.lowercase() !in ALLOWED_REDIRECT_HOSTS) {
                throw IllegalStateException("Blocked redirect to untrusted host.")
            }
            val conn = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 12_000
                readTimeout = 30_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "VioletWire-Android/$version")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IllegalStateException("Empty redirect location.")
                current = URL(url, loc).toString()
            } else if (code in 200..299) {
                return conn
            } else {
                conn.disconnect()
                throw IllegalStateException("Download failed (HTTP $code).")
            }
        }
        throw IllegalStateException("Too many redirects while downloading APK.")
    }

    fun installApk(context: Context, apkFile: File): InstallOutcome {
        if (!apkFile.exists()) return InstallOutcome.Failed
        if (!context.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
            return InstallOutcome.NeedsPermission
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(intent) }.isSuccess) {
            InstallOutcome.Launched
        } else {
            InstallOutcome.Failed
        }
    }
}
