package com.violetwire.app.core

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
data class SavedSession(
    val token: Token,
    val identity: Identity,
)

enum class ChatLayoutMode(val key: String, val label: String) {
    AUTO("auto", "Auto (Bottom vertical, Side landscape)"),
    SIDE("side", "Always Side"),
    BOTTOM("bottom", "Always Bottom"),
    ;

    companion object {
        fun fromKey(key: String?): ChatLayoutMode =
            entries.firstOrNull { it.key == key } ?: AUTO
    }
}

enum class FeedLayoutMode(val key: String, val label: String) {
    COMPACT("compact", "Compact"),
    LARGE("large", "Large"),
    ;

    companion object {
        fun fromKey(key: String?): FeedLayoutMode =
            entries.firstOrNull { it.key == key } ?: COMPACT
    }
}

data class AppPrefs(
    // Appearance
    val oledMode: Boolean = false,
    val feedLayoutMode: FeedLayoutMode = FeedLayoutMode.COMPACT,
    val navRailOnRight: Boolean = false,
    // Playback
    val defaultQuality: String = "best",
    val lowLatency: Boolean = true,
    val autoPip: Boolean = true,
    val keepScreenOn: Boolean = true,
    val showStreamStats: Boolean = true,
    // Chat & Fold layout
    val chatLayoutMode: ChatLayoutMode = ChatLayoutMode.AUTO,
    val chatOnLeft: Boolean = false,
    val sideChatWidthDp: Float = 320f,
    val chatFontSizeSp: Float = 13.5f,
    val showTimestamps: Boolean = false,
    val showBadges: Boolean = true,
    val thirdPartyEmotes: Boolean = true,
    // Chat overlay (matches desktop overlay settings)
    val chatOverlayOpacity: Int = 80,
    val chatOverlayLeftDp: Float = -1f,
    val chatOverlayTopDp: Float = -1f,
    val chatOverlayWidthDp: Float = 300f,
    val chatOverlayHeightDp: Float = 360f,
    val favoriteEmotes: List<String> = emptyList(),
    // Twitch channel points, off unless the viewer turns them on
    val channelPoints: Boolean = false,
    val channelPointsAutoClaim: Boolean = false,
)

class AppStore(context: Context) {
    private val securePrefs: SharedPreferences = createSecurePrefs(context)

    private fun createSecurePrefs(context: Context): SharedPreferences {
        fun build(): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                "violetwire_secure_auth",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }
        return runCatching { build() }.getOrElse {
            // Recover from Android Keystore corruption (e.g. after OS upgrade/backup restore)
            // instead of crashing on every launch.
            runCatching { context.deleteSharedPreferences("violetwire_secure_auth") }
            runCatching {
                val ks = java.security.KeyStore.getInstance("AndroidKeyStore")
                ks.load(null)
                ks.deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
            }
            runCatching { build() }.getOrElse {
                context.getSharedPreferences("violetwire_auth_fallback", Context.MODE_PRIVATE)
            }
        }
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences("violetwire_prefs", Context.MODE_PRIVATE)

    fun loadSession(): SavedSession? {
        val raw = securePrefs.getString("twitch_session", null) ?: return null
        return runCatching { VioletWireCore.json.decodeFromString<SavedSession>(raw) }.getOrNull()
    }

    fun saveSession(session: SavedSession) {
        val raw = VioletWireCore.json.encodeToString(session)
        securePrefs.edit().putString("twitch_session", raw).apply()
    }

    fun clearSession() {
        securePrefs.edit().remove("twitch_session").apply()
    }

    fun loadWebsiteSession(): WebsiteSession? {
        val raw = securePrefs.getString("twitch_website_session", null) ?: return null
        return runCatching { VioletWireCore.json.decodeFromString<WebsiteSession>(raw) }.getOrNull()
    }

    fun saveWebsiteSession(session: WebsiteSession?) {
        val edit = securePrefs.edit()
        if (session == null) edit.remove("twitch_website_session")
        else edit.putString("twitch_website_session", VioletWireCore.json.encodeToString(session))
        edit.apply()
    }

    fun loadPrefs(): AppPrefs = AppPrefs(
        oledMode = prefs.getBoolean("oled_mode", false),
        feedLayoutMode = FeedLayoutMode.fromKey(prefs.getString("feed_layout_mode", "compact")),
        navRailOnRight = prefs.getBoolean("nav_rail_on_right", false),
        defaultQuality = prefs.getString("default_quality", "best") ?: "best",
        lowLatency = prefs.getBoolean("low_latency", true),
        autoPip = prefs.getBoolean("auto_pip", true),
        keepScreenOn = prefs.getBoolean("keep_screen_on", true),
        showStreamStats = prefs.getBoolean("show_stream_stats", true),
        chatLayoutMode = ChatLayoutMode.fromKey(prefs.getString("chat_layout_mode_v2", "auto")),
        chatOnLeft = prefs.getBoolean("chat_on_left", false),
        sideChatWidthDp = prefs.getFloat("side_chat_width_dp", 320f).coerceIn(240f, 440f),
        chatFontSizeSp = prefs.getFloat("chat_font_size", 13.5f).coerceIn(11f, 20f),
        showTimestamps = prefs.getBoolean("show_timestamps", false),
        showBadges = prefs.getBoolean("show_badges", true),
        thirdPartyEmotes = prefs.getBoolean("third_party_emotes", true),
        chatOverlayOpacity = prefs.getInt("chat_overlay_opacity", 80).coerceIn(20, 100),
        chatOverlayLeftDp = prefs.getFloat("chat_overlay_left_dp", -1f),
        chatOverlayTopDp = prefs.getFloat("chat_overlay_top_dp", -1f),
        chatOverlayWidthDp = prefs.getFloat("chat_overlay_width_dp", 300f).coerceIn(200f, 520f),
        chatOverlayHeightDp = prefs.getFloat("chat_overlay_height_dp", 360f).coerceIn(160f, 800f),
        favoriteEmotes = prefs.getString("favorite_emotes", "")
            .orEmpty()
            .split("\n")
            .filter { it.isNotBlank() },
        channelPoints = prefs.getBoolean("channel_points", false),
        channelPointsAutoClaim = prefs.getBoolean("channel_points_auto_claim", false),
    )

    fun savePrefs(value: AppPrefs) {
        prefs.edit()
            .putBoolean("oled_mode", value.oledMode)
            .putString("feed_layout_mode", value.feedLayoutMode.key)
            .putBoolean("nav_rail_on_right", value.navRailOnRight)
            .putString("default_quality", value.defaultQuality)
            .putBoolean("low_latency", value.lowLatency)
            .putBoolean("auto_pip", value.autoPip)
            .putBoolean("keep_screen_on", value.keepScreenOn)
            .putBoolean("show_stream_stats", value.showStreamStats)
            .putString("chat_layout_mode_v2", value.chatLayoutMode.key)
            .putBoolean("chat_on_left", value.chatOnLeft)
            .putFloat("side_chat_width_dp", value.sideChatWidthDp)
            .putFloat("chat_font_size", value.chatFontSizeSp)
            .putBoolean("show_timestamps", value.showTimestamps)
            .putBoolean("show_badges", value.showBadges)
            .putBoolean("third_party_emotes", value.thirdPartyEmotes)
            .putInt("chat_overlay_opacity", value.chatOverlayOpacity.coerceIn(20, 100))
            .putFloat("chat_overlay_left_dp", value.chatOverlayLeftDp)
            .putFloat("chat_overlay_top_dp", value.chatOverlayTopDp)
            .putFloat("chat_overlay_width_dp", value.chatOverlayWidthDp)
            .putFloat("chat_overlay_height_dp", value.chatOverlayHeightDp)
            .putString("favorite_emotes", value.favoriteEmotes.joinToString("\n"))
            .putBoolean("channel_points", value.channelPoints)
            .putBoolean("channel_points_auto_claim", value.channelPointsAutoClaim)
            .apply()
    }
}
