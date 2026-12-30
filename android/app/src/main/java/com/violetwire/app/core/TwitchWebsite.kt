package com.violetwire.app.core

import android.webkit.CookieManager
import androidx.compose.runtime.*
import kotlinx.serialization.Serializable
import java.net.URI

/** The viewer's sign-in on twitch.tv itself, used only for channel points. */
@Serializable
data class WebsiteSession(val token: String, val login: String? = null)

private val twitchToken = Regex("[A-Za-z0-9]{20,64}")

/** Twitch's own sign-in, and the identity providers it offers. */
internal fun twitchLoginUrlAllowed(url: String): Boolean = runCatching {
    val uri = URI(url)
    val host = uri.host?.lowercase() ?: return false
    uri.scheme == "https" && uri.userInfo == null && uri.port in setOf(-1, 443) &&
        (host == "twitch.tv" || host.endsWith(".twitch.tv") || host == "amazon.com" || host.endsWith(".amazon.com") ||
            host in setOf("accounts.google.com", "appleid.apple.com"))
}.getOrDefault(false)

internal fun websiteToken(cookies: String?): String? = cookies.orEmpty().split(';')
    .map { it.trim() }
    .firstOrNull { it.startsWith("auth-token=") }
    ?.substringAfter('=')
    ?.takeIf(twitchToken::matches)

private val twitchOrigins = listOf("https://www.twitch.tv", "https://m.twitch.tv", "https://id.twitch.tv", "https://passport.twitch.tv")

/** The token lives in the encrypted store, so the WebView need not stay signed in. */
internal fun forgetTwitchCookies() {
    val jar = CookieManager.getInstance()
    for (origin in twitchOrigins) {
        val names = jar.getCookie(origin).orEmpty().split(';').map { it.trim().substringBefore('=') }.filter { it.isNotEmpty() }
        for (name in names) {
            jar.setCookie(origin, "$name=; Max-Age=0; Path=/; Secure")
            jar.setCookie(origin, "$name=; Max-Age=0; Path=/; Secure; Domain=.twitch.tv")
        }
    }
    jar.flush()
}

internal val LocalTwitchWebsite = staticCompositionLocalOf<TwitchWebsite> { error("No Twitch website scope") }

internal class TwitchWebsite(private val store: AppStore) {
    var session by mutableStateOf(store.loadWebsiteSession())
        private set
    /** Twitch signed the session out; it has to be linked again. */
    var expired by mutableStateOf(false)
        private set

    fun link(token: String, login: String?) {
        val linked = WebsiteSession(token, login)
        store.saveWebsiteSession(linked)
        session = linked
        expired = false
    }

    fun unlink() {
        store.saveWebsiteSession(null)
        session = null
        expired = false
    }

    fun refused(token: String) {
        if (session?.token != token) return
        unlink()
        expired = true
    }
}
