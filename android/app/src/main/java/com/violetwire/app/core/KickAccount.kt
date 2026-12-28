package com.violetwire.app.core

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.resume

private const val ORIGIN = "https://kick.com"
private val slugPattern = Regex("[a-z0-9_-]{1,40}")
private val imageHosts = setOf("files.kick.com", "stream.kick.com", "images.kick.com", "ext.cdn.kick.com", "web.kick.com")
private val emoteUrl = Regex("https://files\\.kick\\.com/emotes/([0-9]{1,12})/fullsize")

internal fun kickLoginUrlAllowed(url: String): Boolean = runCatching {
    val uri = URI(url)
    val host = uri.host?.lowercase() ?: return false
    uri.scheme == "https" && uri.userInfo == null && uri.port in setOf(-1, 443) &&
        (host == "kick.com" || host.endsWith(".kick.com") ||
            host in setOf("accounts.google.com", "appleid.apple.com", "challenges.cloudflare.com"))
}.getOrDefault(false)

private fun JsonObject.field(vararg names: String): String? =
    names.firstNotNullOfOrNull { (this[it] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }

private fun image(raw: String?): String? = raw?.takeIf {
    it.length <= 2048 && runCatching {
        val uri = URI(it)
        uri.scheme == "https" && uri.userInfo == null && uri.port == -1 && uri.host in imageHosts
    }.getOrDefault(false)
}

private fun JsonObject.thumbnail(): String? {
    val preview = this["thumbnail"]
    return image((preview as? JsonObject)?.field("src", "url") ?: (preview as? JsonPrimitive)?.contentOrNull)
}

internal fun kickName(payload: JsonElement): String? {
    if (payload is JsonArray && payload.isEmpty()) return null
    val root = payload as? JsonObject ?: error("Invalid Kick account.")
    val user = root["data"] as? JsonObject ?: root
    return user.field("username")?.take(40) ?: error("Unexpected Kick profile.")
}

internal fun kickFollowPage(payload: JsonElement): Pair<List<ChannelItem>, String?> {
    val root = (payload as? JsonObject)?.get("data")?.takeIf { it is JsonArray || it is JsonObject } ?: payload
    val page = root as? JsonObject
    val entries = root as? JsonArray ?: page?.get("channels") as? JsonArray ?: error("Unexpected Kick follows.")
    val live = entries.mapNotNull { raw ->
        val row = raw as? JsonObject ?: return@mapNotNull null
        if (row.field("is_live", "isLive") !in setOf("true", "1")) return@mapNotNull null
        val slug = row.field("channel_slug", "slug")?.lowercase()?.takeIf(slugPattern::matches)
            ?: return@mapNotNull null
        val id = row.field("channel_id", "id")?.toLongOrNull()?.takeIf { it > 0 }
        ChannelItem(
            platform = "kick",
            id = row.field("user_id", "userId")?.toLongOrNull()?.takeIf { it > 0 }?.toString().orEmpty(),
            login = slug,
            displayName = row.field("user_username", "username")?.take(40) ?: slug,
            profileImageUrl = image(row.field("profile_picture", "profile_pic", "profilePic")),
            live = true,
            title = row.field("session_title", "title").orEmpty().take(200),
            gameName = (row.field("category_name", "category")
                ?: (row["category"] as? JsonObject)?.field("name")).orEmpty().take(80),
            viewerCount = row.field("viewer_count", "viewers")?.toLongOrNull() ?: 0,
            startedAt = row.field("start_time", "created_at").orEmpty(),
            thumbnailUrl = row.thumbnail() ?: id?.let { "https://web.kick.com/api/v1/channels/$it/thumbnail.jpeg?height=720" },
        )
    }
    val next = page?.field("next_cursor")?.takeIf { it != "0" && it.length <= 200 }
    return live.distinctBy { it.login } to next
}

internal fun kickContent(text: String, emotes: Map<String, String>) = text.split(' ').joinToString(" ") { word ->
    val id = emotes[word]?.let { emoteUrl.matchEntire(it)?.groupValues?.get(1) }
    if (id != null) "[emote:$id:$word]" else word
}

private class Expired : Exception()
private class KickFailure(message: String) : Exception(message)

// WebView's app-private profile is the only persistent store. Restrict the
// account header to Kick's exact origin and never follow a redirect with it.
private suspend fun kickRequest(path: String, body: JsonObject? = null, signed: Boolean = true): JsonElement =
    withContext(Dispatchers.IO) {
        require(path.startsWith("/api/") && !path.contains(".."))
        val connection = URI(ORIGIN + path).toURL().openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 6000
            connection.readTimeout = 9000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Referer", "$ORIGIN/")
            connection.setRequestProperty("X-App-Platform", "web")
            if (signed) {
                val cookies = CookieManager.getInstance().getCookie(ORIGIN) ?: throw Expired()
                val token = cookies.split(';').map { it.trim() }.firstOrNull { it.startsWith("session_token=") }
                    ?.substringAfter('=')?.let { Uri.decode(it) }
                    ?.takeIf { it.length in 1..1024 && it.all { c -> c.code in 33..126 } } ?: throw Expired()
                connection.setRequestProperty("Cookie", cookies)
                connection.setRequestProperty("Authorization", "Bearer $token")
            }
            if (body != null) {
                val bytes = body.toString().toByteArray()
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(bytes) }
            }
            when (connection.responseCode) {
                401, 419 -> throw Expired()
                429 -> throw KickFailure("Kick is busy. Please try again shortly.")
                403 -> throw KickFailure("Kick declined this request. Try again or check your account in Settings.")
                in 200..299 -> Unit
                else -> throw KickFailure("Kick could not complete this request.")
            }
            if (body != null) return@withContext JsonNull
            val text = connection.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(8192)
                buildString {
                    while (true) {
                        val n = reader.read(buffer)
                        if (n < 0) break
                        check(length + n <= 2_000_000)
                        append(buffer, 0, n)
                    }
                }
            }
            Json.parseToJsonElement(text)
        } finally {
            connection.disconnect()
        }
    }

internal suspend fun kickPreview(slug: String): String? {
    if (!slugPattern.matches(slug)) return null
    return try {
        val page = kickRequest("/api/v2/channels/$slug/livestream", signed = false)
        (page.jsonObject["data"] as? JsonObject)?.thumbnail()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}

internal val LocalKick = staticCompositionLocalOf<KickAccount> { error("No Kick account scope") }

internal class KickAccount {
    var name by mutableStateOf<String?>(null)
        private set
    var checking by mutableStateOf(true)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var channels by mutableStateOf<List<ChannelItem>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    private var generation = 0

    suspend fun verify(): Boolean {
        val attempt = ++generation
        checking = true
        loading = false
        return try {
            val user = kickName(kickRequest("/api/v1/user")) ?: throw Expired()
            if (attempt != generation) return false
            if (user != name) channels = emptyList()
            name = user
            notice = null
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (attempt == generation) {
                if (e is Expired) forget() else notice = "Could not verify Kick. Try again."
            }
            false
        } finally {
            if (attempt == generation) checking = false
        }
    }

    private fun forget() {
        name = null
        channels = emptyList()
        loading = false
        notice = null
    }

    suspend fun signOut() = withContext(NonCancellable) {
        generation++
        checking = true
        forget()
        try {
            // The Kick sign-in is VioletWire's only Android WebView. Twitch
            // uses device authorization and a separate encrypted store.
            val manager = CookieManager.getInstance()
            suspendCancellableCoroutine { continuation ->
                manager.removeAllCookies { continuation.resume(Unit) }
            }
            WebStorage.getInstance().deleteAllData()
            withContext(Dispatchers.IO) { manager.flush() }
        } catch (_: Exception) {
            notice = "Could not clear Kick data. Check Android System WebView."
        } finally {
            checking = false
        }
    }

    suspend fun refresh() {
        if (loading || name == null) return
        val attempt = generation
        loading = true
        try {
            val seen = mutableSetOf<String>()
            val followed = mutableListOf<ChannelItem>()
            var cursor = ""
            while (seen.size < 10 && seen.add(cursor)) {
                val query = if (cursor.isEmpty()) "" else "?cursor=" + Uri.encode(cursor)
                val (items, next) = kickFollowPage(kickRequest("/api/v2/channels/followed$query"))
                if (attempt != generation) return
                followed += items
                cursor = next ?: break
            }
            channels = followed.distinctBy { it.login }
            notice = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (attempt != generation) return
            if (e is Expired) {
                forget()
                notice = "Kick session expired. Sign in again in Settings."
            } else notice = "Could not refresh Kick follows. Tap Refresh to retry."
        } finally {
            if (attempt == generation) loading = false
        }
    }

    suspend fun send(room: Long, content: String): String? {
        if (room <= 0 || name == null) return "Sign in to Kick in Settings."
        val attempt = generation
        return try {
            kickRequest("/api/v2/messages/send/$room", buildJsonObject {
                put("content", content)
                put("type", "message")
                put("message_ref", System.currentTimeMillis().toString())
            })
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            when (e) {
                is Expired -> {
                    if (attempt == generation) forget()
                    "Kick session expired. Sign in again in Settings."
                }
                is KickFailure -> e.message
                else -> "Could not confirm delivery to Kick."
            }
        }
    }
}
