package com.violetwire.app.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive

object NativeCore {
    init {
        System.loadLibrary("violetwire_core")
    }

    external fun startDeviceFlow(): String
    external fun pollDeviceFlow(deviceCode: String): String
    external fun validateToken(accessToken: String): String
    external fun refreshToken(refreshToken: String): String
    external fun revokeToken(accessToken: String)

    external fun followedLive(accessToken: String, userId: String): String
    external fun topCategories(platform: String, accessToken: String, cursor: String): String
    external fun categoryStreams(
        platform: String,
        accessToken: String,
        categoryId: String,
        cursor: String,
    ): String
    external fun search(platform: String, accessToken: String, query: String): String
    external fun lookupTwitchUserId(accessToken: String, login: String): String
    external fun sendChatMessage(
        accessToken: String,
        broadcasterId: String,
        senderId: String,
        message: String,
        replyId: String,
    ): String

    external fun openStream(
        platform: String,
        channel: String,
        quality: String,
        lowLatency: Boolean,
    ): String
    external fun stopRelay(sessionId: Long)
    external fun relayStatus(sessionId: Long): String
    external fun channelViewers(platform: String, channel: String): String
    external fun channelMeta(platform: String, channel: String): String

    external fun channelVods(platform: String, channel: String): String
    external fun resolveVod(platform: String, id: String): String

    external fun startChat(platform: String, channel: String): Long
    external fun pollChat(sessionId: Long): String
    external fun stopChat(sessionId: Long)
    external fun loadChatAssets(
        platform: String,
        roomId: String,
        channel: String,
        accessToken: String,
        userId: String,
        thirdParty: Boolean,
    ): String
}

@Serializable
data class DeviceCode(
    @SerialName("device_code") val deviceCode: String,
    @SerialName("user_code") val userCode: String,
    @SerialName("verification_uri") val verificationUri: String,
    @SerialName("expires_in") val expiresIn: Long,
    val interval: Long,
)

@Serializable
data class Token(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_at") val expiresAt: Long,
    val scopes: List<String> = emptyList(),
)

@Serializable
data class Identity(
    @SerialName("user_id") val userId: String,
    val login: String,
)

@Serializable
data class PollResult(
    val status: String,
    val token: Token? = null,
    val identity: Identity? = null,
)

@Serializable
data class ChannelItem(
    val platform: String,
    val id: String,
    val login: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("profile_image_url") val profileImageUrl: String? = null,
    val live: Boolean = false,
    val title: String = "",
    @SerialName("game_name") val gameName: String = "",
    @SerialName("viewer_count") val viewerCount: Long = 0,
    @SerialName("started_at") val startedAt: String = "",
    @SerialName("thumbnail_url") val thumbnailUrl: String? = null,
)

@Serializable
data class CategoryItem(
    val platform: String,
    val id: String,
    val name: String,
    @SerialName("box_art_url") val boxArtUrl: String? = null,
    val viewers: Long? = null,
)

@Serializable
data class CategoryPage(
    val categories: List<CategoryItem> = emptyList(),
    val cursor: String? = null,
)

@Serializable
data class StreamPage(
    val streams: List<ChannelItem> = emptyList(),
    val cursor: String? = null,
)

@Serializable
data class SearchResults(
    val channels: List<ChannelItem> = emptyList(),
    val categories: List<CategoryItem> = emptyList(),
)

@Serializable
data class ResolvedPlayback(
    val qualities: List<String> = emptyList(),
    @SerialName("selected_quality") val selectedQuality: String = "best",
    @SerialName("relay_session_id") val relaySessionId: Long,
    @SerialName("relay_url") val relayUrl: String,
)

@Serializable
data class RelayStatus(
    val active: Boolean = false,
    @SerialName("ad_break") val adBreak: Boolean = false,
    @SerialName("ads_skipped") val adsSkipped: Int = 0,
    val ended: Boolean = false,
)

@Serializable
data class ChannelLiveMeta(
    val live: Boolean = false,
    val title: String = "",
    @SerialName("game_name") val gameName: String = "",
    @SerialName("viewer_count") val viewerCount: Long? = null,
    @SerialName("started_at") val startedAt: String = "",
)

@Serializable
data class EmoteSpan(
    val start: Int,
    val end: Int,
    val url: String,
)

@Serializable
data class ChatMessage(
    val id: String,
    val login: String,
    @SerialName("display_name") val displayName: String,
    val color: String = "#a78bfa",
    val badges: List<String> = emptyList(),
    val text: String,
    val emotes: List<EmoteSpan> = emptyList(),
    @SerialName("reply_to_user") val replyToUser: String? = null,
    @SerialName("reply_to_text") val replyToText: String? = null,
    val action: Boolean = false,
    @SerialName("timestamp_ms") val timestampMs: Long = 0,
)

@Serializable
data class ChatEvent(
    val kind: String,
    val state: String? = null,
    @SerialName("room_id") val roomId: String? = null,
    @SerialName("kick_chatroom_id") val kickChatroomId: Long? = null,
    val message: ChatMessage? = null,
    @SerialName("message_id") val messageId: String? = null,
    val login: String? = null,
)

@Serializable
data class EmoteEntry(
    val code: String,
    val url: String,
)

@Serializable
data class EmoteCategory(
    val provider: String,
    val label: String,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val emotes: List<EmoteEntry> = emptyList(),
)

@Serializable
data class ChatAssets(
    val emotes: Map<String, String> = emptyMap(),
    val badges: Map<String, String> = emptyMap(),
    val categories: List<EmoteCategory> = emptyList(),
)

object VioletWireCore {
    val json = Json { ignoreUnknownKeys = true }

    private inline fun <reified T> unwrap(raw: String): Result<T> = runCatching {
        val obj = json.parseToJsonElement(raw) as JsonObject
        obj["error"]?.let { err ->
            throw IllegalStateException(err.jsonPrimitive.content)
        }
        val ok = obj["ok"] ?: throw IllegalStateException("Malformed native response.")
        json.decodeFromJsonElement<T>(ok)
    }

    suspend fun startDeviceFlow(): Result<DeviceCode> = withContext(Dispatchers.IO) {
        unwrap(NativeCore.startDeviceFlow())
    }

    suspend fun pollDeviceFlow(deviceCode: String): Result<PollResult> = withContext(Dispatchers.IO) {
        unwrap(NativeCore.pollDeviceFlow(deviceCode))
    }

    suspend fun validateToken(accessToken: String): Result<Identity?> = withContext(Dispatchers.IO) {
        unwrap(NativeCore.validateToken(accessToken))
    }

    suspend fun refreshToken(refreshToken: String): Result<Token?> = withContext(Dispatchers.IO) {
        unwrap(NativeCore.refreshToken(refreshToken))
    }

    suspend fun revokeToken(accessToken: String) = withContext(Dispatchers.IO) {
        NativeCore.revokeToken(accessToken)
    }

    suspend fun followedLive(accessToken: String, userId: String): Result<List<ChannelItem>> =
        withContext(Dispatchers.IO) { unwrap(NativeCore.followedLive(accessToken, userId)) }

    suspend fun topCategories(
        platform: String,
        accessToken: String,
        cursor: String = "",
    ): Result<CategoryPage> = withContext(Dispatchers.IO) {
        unwrap(NativeCore.topCategories(platform, accessToken, cursor))
    }

    suspend fun categoryStreams(
        platform: String,
        accessToken: String,
        categoryId: String,
        cursor: String = "",
    ): Result<StreamPage> = withContext(Dispatchers.IO) {
        unwrap(NativeCore.categoryStreams(platform, accessToken, categoryId, cursor))
    }

    suspend fun search(
        platform: String,
        accessToken: String,
        query: String,
    ): Result<SearchResults> = withContext(Dispatchers.IO) {
        unwrap(NativeCore.search(platform, accessToken, query))
    }

    suspend fun lookupTwitchUserId(accessToken: String, login: String): Result<String?> =
        withContext(Dispatchers.IO) { unwrap(NativeCore.lookupTwitchUserId(accessToken, login)) }

    suspend fun sendChatMessage(
        accessToken: String,
        broadcasterId: String,
        senderId: String,
        message: String,
        replyId: String = "",
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        unwrap(NativeCore.sendChatMessage(accessToken, broadcasterId, senderId, message, replyId))
    }

    suspend fun openStream(
        platform: String,
        channel: String,
        quality: String = "best",
        lowLatency: Boolean = true,
    ): Result<ResolvedPlayback> = withContext(Dispatchers.IO) {
        unwrap(NativeCore.openStream(platform, channel, quality, lowLatency))
    }

    fun stopRelay(sessionId: Long) = NativeCore.stopRelay(sessionId)

    suspend fun relayStatus(sessionId: Long): RelayStatus = withContext(Dispatchers.IO) {
        unwrap<RelayStatus>(NativeCore.relayStatus(sessionId)).getOrDefault(RelayStatus())
    }

    suspend fun channelViewers(platform: String, channel: String): Long? = withContext(Dispatchers.IO) {
        unwrap<Long?>(NativeCore.channelViewers(platform, channel)).getOrNull()
    }

    suspend fun channelMeta(platform: String, channel: String): ChannelLiveMeta? = withContext(Dispatchers.IO) {
        unwrap<ChannelLiveMeta>(NativeCore.channelMeta(platform, channel)).getOrNull()
    }

    suspend fun channelVods(platform: String, channel: String): Result<List<VodItem>> =
        withContext(Dispatchers.IO) { unwrap(NativeCore.channelVods(platform, channel)) }

    suspend fun resolveVod(vod: VodItem): Result<List<VodQuality>> = withContext(Dispatchers.IO) {
        unwrap(NativeCore.resolveVod(vod.platform, vod.id))
    }

    fun startChat(platform: String, channel: String): Long = NativeCore.startChat(platform, channel)

    suspend fun pollChat(sessionId: Long): List<ChatEvent> = withContext(Dispatchers.IO) {
        unwrap<List<ChatEvent>>(NativeCore.pollChat(sessionId)).getOrDefault(emptyList())
    }

    fun stopChat(sessionId: Long) = NativeCore.stopChat(sessionId)

    suspend fun loadChatAssets(
        platform: String,
        roomId: String,
        channel: String,
        accessToken: String,
        userId: String = "",
        thirdParty: Boolean,
    ): ChatAssets = withContext(Dispatchers.IO) {
        unwrap<ChatAssets>(NativeCore.loadChatAssets(platform, roomId, channel, accessToken, userId, thirdParty))
            .getOrDefault(ChatAssets())
    }
}
