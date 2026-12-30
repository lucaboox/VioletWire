package com.violetwire.app.ui

import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import com.violetwire.app.R
import com.violetwire.app.core.LocalKick
import com.violetwire.app.core.kickContent
import com.violetwire.app.core.*
import com.violetwire.app.ui.theme.VwColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private const val MAX_MESSAGES = 350
private val PROVIDER_ORDER = listOf("Favorites", "7TV", "Twitch", "Kick", "FFZ", "BTTV", "Emoji")

private val EMOJI_SECTIONS: List<EmoteCategory> = listOf(
    EmoteCategory("Emoji", "Smileys", "😀", listOf("😀","😃","😄","😁","😆","😅","😂","🤣","😊","😇","🙂","😉","😍","🥰","😘","😋","😜","🤪","🤨","🧐","🤓","😎","🥳","😏","😒","😞","😔","😢","😭","😤","😠","😡","🤯","😳","🥵","🥶","😱","😨","🤔","🤭","🤫","🤥","😶","😐","😑","😬","🙄","😴","🤮","🤢","🤧","😷","🤒","🤕","🤑","🤠","😈","👻","💀","👽","🤖","🤡").map { EmoteEntry(it, "emoji:$it") }),
    EmoteCategory("Emoji", "Gestures", "👍", listOf("👋","🤚","👌","✌️","🤞","🤟","🤘","🤙","👈","👉","👆","👇","👍","👎","✊","👊","🤛","🤜","👏","🙌","👐","🤲","🤝","🙏","💪","🫡","🫶").map { EmoteEntry(it, "emoji:$it") }),
    EmoteCategory("Emoji", "Hearts", "❤️", listOf("❤️","🧡","💛","💚","💙","💜","🖤","🤍","🤎","💔","❣️","💕","💞","💓","💗","💖","💘","💝","🔥","✨","⭐","🌟","💫","💯","💢","💥","💤","💬","👀").map { EmoteEntry(it, "emoji:$it") }),
    EmoteCategory("Emoji", "Animals", "🐱", listOf("🐶","🐱","🐭","🐹","🐰","🦊","🐻","🐼","🐨","🐯","🦁","🐮","🐷","🐸","🐵","🙈","🙉","🙊","🐔","🐧","🐦","🦆","🦅","🦉","🦇","🐺","🐴","🦄","🐝","🦋","🐢","🐍","🦖","🐙","🐬","🐳","🦈").map { EmoteEntry(it, "emoji:$it") }),
    EmoteCategory("Emoji", "Food", "🍕", listOf("🍕","🍔","🍟","🌭","🍿","🥓","🥚","🧇","🥞","🍞","🥐","🥨","🧀","🍗","🍖","🌮","🌯","🍜","🍝","🍣","🍤","🍦","🍩","🍪","🎂","🍰","🧁","🍫","🍬","☕","🍵","🥤","🍺","🍻","🥂","🍷","🥃").map { EmoteEntry(it, "emoji:$it") }),
    EmoteCategory("Emoji", "Gaming", "🎮", listOf("🎮","🕹️","🎲","♟️","🎯","🏆","🥇","🥈","🥉","⚽","🏀","🏈","⚾","🎾","🏐","🎱","🎳","🎸","🎹","🥁","🎤","🎧","🎬","🎨","🎭","🎪","🚀","✈️","🚗","🏎️","⛵").map { EmoteEntry(it, "emoji:$it") }),
    EmoteCategory("Emoji", "Objects", "💡", listOf("💻","🖥️","⌨️","🖱️","📱","📷","🎥","📺","📻","⏰","🔋","💡","🔦","💰","💵","💎","🔧","🔨","⚙️","🔒","🔑","📦","🎁","🎈","🎉","🎊","📌","📎","📝","📚","🎵","🎶","🔔","📢").map { EmoteEntry(it, "emoji:$it") }),
)

data class ChatEntry(
    val seq: Long,
    val message: ChatMessage,
)

private data class ComposerEmoteSpan(
    val origStart: Int,
    val origEnd: Int,
    val transStart: Int,
    val transEnd: Int,
    val url: String,
    val code: String,
)

/**
 * Mirrors desktop `input.rs`: reserves width in the shaped line with two em-spaces
 * (`\u2003\u2003`) for every typed word matching a known emote, keeping cursor and
 * backspace offsets mapped cleanly so animated emote images draw directly over them.
 */
private fun buildComposerTransform(
    raw: String,
    emotes: Map<String, String>,
): Pair<TransformedText, List<ComposerEmoteSpan>> {
    if (raw.isEmpty() || emotes.isEmpty()) {
        return TransformedText(AnnotatedString(raw), OffsetMapping.Identity) to emptyList()
    }
    val out = StringBuilder(raw.length)
    val origToTrans = IntArray(raw.length + 1)
    val transToOrig = mutableListOf<Int>()
    val spans = mutableListOf<ComposerEmoteSpan>()

    var i = 0
    while (i < raw.length) {
        if (raw[i].isWhitespace()) {
            origToTrans[i] = out.length
            transToOrig.add(i)
            out.append(raw[i])
            i++
            continue
        }
        val start = i
        while (i < raw.length && !raw[i].isWhitespace()) i++
        val word = raw.substring(start, i)
        val url = emotes[word]
        if (url != null) {
            val transStart = out.length
            out.append("\u2003\u2003")
            val transEnd = out.length
            for (k in start until i) {
                origToTrans[k] = if (k - start < (i - start) / 2) transStart else transEnd
            }
            transToOrig.add(start)
            transToOrig.add(i)
            spans.add(ComposerEmoteSpan(start, i, transStart, transEnd, url, word))
        } else {
            for (k in start until i) {
                origToTrans[k] = out.length
                transToOrig.add(k)
                out.append(raw[k])
            }
        }
    }
    origToTrans[raw.length] = out.length
    transToOrig.add(raw.length)

    val transLen = out.length
    val mapping = object : OffsetMapping {
        override fun originalToTransformed(offset: Int): Int =
            origToTrans[offset.coerceIn(0, raw.length)]

        override fun transformedToOriginal(offset: Int): Int =
            transToOrig[offset.coerceIn(0, transLen)]
    }
    return TransformedText(AnnotatedString(out.toString()), mapping) to spans
}

/**
 * Holds a live chat connection, message buffer, emotes, and composer state above
 * layout branches so toggling fullscreen, overlay mode, side/bottom chat, or PiP
 * never disconnects chat or clears messages.
 */
class ChatController(
    val platform: String,
    val channel: String,
    initialRoomId: String,
) {
    var connectionState by mutableStateOf("Connecting")
    var roomId by mutableStateOf(initialRoomId)
    var kickChatroomId by mutableStateOf<Long?>(null)
    var assets by mutableStateOf(ChatAssets())
    val messages = mutableStateListOf<ChatEntry>()
    var nextSeq by mutableLongStateOf(1L)
    var draft by mutableStateOf(TextFieldValue(""))
    var sendError by mutableStateOf<String?>(null)
    var sending by mutableStateOf(false)
    var emotePickerOpen by mutableStateOf(false)
    var emoteQuery by mutableStateOf("")
    var activeProvider by mutableStateOf("7TV")
    var autoScroll by mutableStateOf(true)
}

private object SharedChatImageLoader {
    @Volatile
    private var instance: ImageLoader? = null

    fun get(context: android.content.Context): ImageLoader {
        return instance ?: synchronized(this) {
            instance ?: ImageLoader.Builder(context.applicationContext)
                .components {
                    if (Build.VERSION.SDK_INT >= 28) {
                        add(ImageDecoderDecoder.Factory())
                    } else {
                        add(GifDecoder.Factory())
                    }
                }
                .build()
                .also { instance = it }
        }
    }
}

@Composable
fun rememberChatController(
    platform: String,
    channel: String,
    initialRoomId: String,
    session: SavedSession?,
    prefs: AppPrefs,
    onRefreshSession: suspend () -> SavedSession? = { null },
): ChatController {
    val scope = rememberCoroutineScope()
    val controller = remember(platform, channel) {
        ChatController(platform, channel, initialRoomId)
    }

    DisposableEffect(controller) {
        val chatId = VioletWireCore.startChat(controller.platform, controller.channel)
        val job = scope.launch {
            while (true) {
                val events = VioletWireCore.pollChat(chatId)
                for (ev in events) {
                    when (ev.kind) {
                        "state" -> ev.state?.let { controller.connectionState = it }
                        "room" -> {
                            ev.roomId?.let { if (it.isNotEmpty()) controller.roomId = it }
                            controller.kickChatroomId = ev.kickChatroomId
                        }
                        "message" -> ev.message?.let { msg ->
                            controller.messages.add(ChatEntry(controller.nextSeq++, msg))
                        }
                        "delete" -> ev.messageId?.let { id ->
                            controller.messages.removeAll { it.message.id == id }
                        }
                        "clear_user" -> ev.login?.let { login ->
                            controller.messages.removeAll { it.message.login == login }
                        }
                        "clear" -> controller.messages.clear()
                    }
                }
                if (controller.messages.size > MAX_MESSAGES) {
                    controller.messages.removeRange(0, controller.messages.size - MAX_MESSAGES)
                }
                delay(120)
            }
        }
        onDispose {
            job.cancel()
            VioletWireCore.stopChat(chatId)
        }
    }

    LaunchedEffect(controller, controller.roomId, session?.token?.accessToken, prefs.thirdPartyEmotes) {
        var activeSession = session.takeIf { controller.platform == "twitch" }
        if (activeSession != null && controller.platform == "twitch") {
            val nowSec = System.currentTimeMillis() / 1000L
            if (activeSession.token.expiresAt > 0 && activeSession.token.expiresAt <= nowSec + 120) {
                activeSession = onRefreshSession() ?: activeSession
            }
        }
        var resolvedRoom = controller.roomId
        if (resolvedRoom.isEmpty() && controller.platform == "twitch" && activeSession != null) {
            val lookup = VioletWireCore.lookupTwitchUserId(activeSession.token.accessToken, controller.channel)
            lookup.onSuccess {
                if (!it.isNullOrEmpty()) {
                    resolvedRoom = it
                    controller.roomId = it
                }
            }.onFailure { err ->
                val msg = err.message.orEmpty()
                if (msg.contains("unauthorized", ignoreCase = true) || msg.contains("401")) {
                    val renewed = onRefreshSession()
                    if (renewed != null) {
                        activeSession = renewed
                        VioletWireCore.lookupTwitchUserId(renewed.token.accessToken, controller.channel)
                            .onSuccess {
                                if (!it.isNullOrEmpty()) {
                                    resolvedRoom = it
                                    controller.roomId = it
                                }
                            }
                    }
                }
            }
        }
        controller.assets = VioletWireCore.loadChatAssets(
            platform = controller.platform,
            roomId = resolvedRoom,
            channel = controller.channel,
            accessToken = activeSession?.token?.accessToken.orEmpty(),
            userId = activeSession?.identity?.userId.orEmpty(),
            thirdParty = prefs.thirdPartyEmotes,
        )
    }

    return controller
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChatPanel(
    controller: ChatController,
    points: PointsController?,
    session: SavedSession?,
    prefs: AppPrefs,
    modifier: Modifier = Modifier,
    overlayMode: Boolean = false,
    showComposer: Boolean = true,
    onOverlayTap: (() -> Unit)? = null,
    onRefreshSession: suspend () -> SavedSession? = { null },
    onPrefsChanged: (AppPrefs) -> Unit = {},
) {
    val platform = controller.platform
    val kick = LocalKick.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val pickerGridState = rememberLazyGridState()

    val gifImageLoader = remember(context) { SharedChatImageLoader.get(context) }

    val connectionState = controller.connectionState
    val roomId = controller.roomId
    val assets = controller.assets
    val messages = controller.messages
    val nextSeq = controller.nextSeq
    var draft by remember(controller) {
        object : MutableState<TextFieldValue> {
            override var value: TextFieldValue
                get() = controller.draft
                set(v) { controller.draft = v }
            override fun component1() = value
            override fun component2(): (TextFieldValue) -> Unit = { value = it }
        }
    }
    var sendError by remember(controller) {
        object : MutableState<String?> {
            override var value: String?
                get() = controller.sendError
                set(v) { controller.sendError = v }
            override fun component1() = value
            override fun component2(): (String?) -> Unit = { value = it }
        }
    }
    var sending by remember(controller) {
        object : MutableState<Boolean> {
            override var value: Boolean
                get() = controller.sending
                set(v) { controller.sending = v }
            override fun component1() = value
            override fun component2(): (Boolean) -> Unit = { value = it }
        }
    }
    var emotePickerOpen by remember(controller) {
        object : MutableState<Boolean> {
            override var value: Boolean
                get() = controller.emotePickerOpen
                set(v) { controller.emotePickerOpen = v }
            override fun component1() = value
            override fun component2(): (Boolean) -> Unit = { value = it }
        }
    }
    var emoteQuery by remember(controller) {
        object : MutableState<String> {
            override var value: String
                get() = controller.emoteQuery
                set(v) { controller.emoteQuery = v }
            override fun component1() = value
            override fun component2(): (String) -> Unit = { value = it }
        }
    }
    var activeProvider by remember(controller) {
        object : MutableState<String> {
            override var value: String
                get() = controller.activeProvider
                set(v) { controller.activeProvider = v }
            override fun component1() = value
            override fun component2(): (String) -> Unit = { value = it }
        }
    }
    var autoScroll by remember(controller) {
        object : MutableState<Boolean> {
            override var value: Boolean
                get() = controller.autoScroll
                set(v) { controller.autoScroll = v }
            override fun component1() = value
            override fun component2(): (Boolean) -> Unit = { value = it }
        }
    }

    val availableProviders = remember(assets.categories) {
        val present = assets.categories.map { it.provider }.toSet()
        PROVIDER_ORDER.filter { it == "Favorites" || it == "Emoji" || it in present }
    }
    LaunchedEffect(availableProviders) {
        if (activeProvider !in availableProviders && availableProviders.isNotEmpty()) {
            activeProvider = availableProviders.firstOrNull { it != "Favorites" } ?: availableProviders.first()
        }
    }

    val favoriteSet = remember(prefs.favoriteEmotes) { prefs.favoriteEmotes.toSet() }
    val allCategories = remember(assets.categories, favoriteSet, assets.emotes) {
        val favEntries = prefs.favoriteEmotes.mapNotNull { code ->
            val url = assets.emotes[code] ?: if (code.all { !it.isLetterOrDigit() }) "emoji:$code" else null
            url?.let { EmoteEntry(code, it) }
        }
        val favCat = if (favEntries.isNotEmpty()) {
            listOf(EmoteCategory("Favorites", "Favorites", null, favEntries))
        } else {
            emptyList()
        }
        favCat + assets.categories + EMOJI_SECTIONS
    }

    val visibleSections = remember(allCategories, activeProvider, emoteQuery) {
        val q = emoteQuery.trim()
        if (q.isNotEmpty()) {
            allCategories.filter { it.provider != "Favorites" }.mapNotNull { cat ->
                val matched = cat.emotes.filter { it.code.contains(q, ignoreCase = true) }
                if (matched.isEmpty()) null else cat.copy(
                    label = "${cat.provider} · ${cat.label}",
                    emotes = matched,
                )
            }
        } else {
            allCategories.filter { it.provider == activeProvider }
        }
    }

    // Keep chat pinned to the newest message unless the user explicitly drags up.
    val isUserDragging by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(listState) {
        snapshotFlow { isUserDragging to listState.canScrollForward }
            .collect { (dragging, canScrollDown) ->
                if (dragging && canScrollDown) {
                    autoScroll = false
                } else if (!canScrollDown) {
                    autoScroll = true
                }
            }
    }
    LaunchedEffect(nextSeq, autoScroll) {
        if (autoScroll && messages.isNotEmpty()) {
            listState.scrollToItem(messages.lastIndex, Int.MAX_VALUE)
        }
    }

    fun sendCurrent() {
        if (platform == "kick") {
            val room = controller.kickChatroomId ?: return
            val text = draft.text.trim()
            if (sending || text.isBlank()) return
            if (text.codePointCount(0, text.length) > 500) {
                sendError = "Kick messages can be up to 500 characters."
                return
            }
            sending = true
            sendError = null
            scope.launch {
                try {
                    sendError = kick.send(room, kickContent(text, assets.emotes))
                    if (sendError == null && draft.text.trim() == text) draft = TextFieldValue("")
                } finally {
                    sending = false
                }
            }
            return
        }
        val s = session ?: return
        if (sending || draft.text.isBlank() || roomId.isEmpty()) return
        val textToSend = draft.text.trim()
        draft = TextFieldValue("")
        sendError = null
        sending = true
        scope.launch {
            val first = VioletWireCore.sendChatMessage(
                accessToken = s.token.accessToken,
                broadcasterId = roomId,
                senderId = s.identity.userId,
                message = textToSend,
            )
            first.onFailure { err ->
                val msg = err.message.orEmpty()
                if (msg.contains("unauthorized", ignoreCase = true) || msg.contains("401")) {
                    val renewed = onRefreshSession()
                    if (renewed != null && renewed.token.accessToken != s.token.accessToken) {
                        VioletWireCore.sendChatMessage(
                            accessToken = renewed.token.accessToken,
                            broadcasterId = roomId,
                            senderId = renewed.identity.userId,
                            message = textToSend,
                        ).onFailure { retryErr ->
                            sendError = retryErr.message
                            draft = TextFieldValue(textToSend, selection = TextRange(textToSend.length))
                        }
                    } else {
                        sendError = "Session expired. Please sign in again in Settings."
                        draft = TextFieldValue(textToSend, selection = TextRange(textToSend.length))
                    }
                } else {
                    sendError = msg.ifEmpty { "Could not send message." }
                    draft = TextFieldValue(textToSend, selection = TextRange(textToSend.length))
                }
            }
            sending = false
        }
    }

    val overlayAlpha = (prefs.chatOverlayOpacity.coerceIn(20, 100) / 100f)
    val panelBg = if (overlayMode) {
        Color(0xFF0A0A0D).copy(alpha = overlayAlpha)
    } else {
        MaterialTheme.colorScheme.background
    }
    Column(
        modifier = modifier
            .background(panelBg)
            .then(
                if (overlayMode) Modifier else Modifier.windowInsetsPadding(WindowInsets.ime.exclude(WindowInsets.navigationBars)),
            ),
    ) {
        if (!overlayMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Chat",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = VwColors.Text,
                )
                Spacer(Modifier.weight(1f))
                points?.let { PointsButton(it) }
                Text(
                    text = connectionState,
                    fontSize = 11.sp,
                    color = if (connectionState == "Connected") Color(0xFF4ADE80) else VwColors.TextDim,
                    maxLines = 1,
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .then(
                    if (onOverlayTap != null) {
                        Modifier.clickable(
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = null,
                            onClick = onOverlayTap,
                        )
                    } else {
                        Modifier
                    },
                ),
        ) {
            if (messages.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (connectionState == "Connected") "Connected · waiting for messages…" else connectionState,
                        color = VwColors.TextDim,
                        fontSize = 12.sp,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    items(messages, key = { it.seq }) { entry ->
                        ChatMessageRow(
                            msg = entry.message,
                            assets = assets,
                            prefs = prefs,
                            imageLoader = gifImageLoader,
                        )
                    }
                }
            }

            if (!autoScroll && messages.isNotEmpty()) {
                FilledTonalButton(
                    onClick = {
                        autoScroll = true
                        scope.launch { listState.scrollToItem(messages.lastIndex, Int.MAX_VALUE) }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Text("Jump to latest", fontSize = 12.sp)
                }
            }
        }

        sendError?.let {
            Text(
                text = it,
                color = Color(0xFFF87171),
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
            )
        }

        val canSend = when (platform) {
            "kick" -> kick.name != null && controller.kickChatroomId != null
            "twitch" -> session != null && roomId.isNotEmpty()
            else -> false
        }
        if (canSend && showComposer) {
            // Spacious popup Emote Picker (not constrained to the narrow chat column)
            // with desktop-style left provider rail + right section rail and clear icons.
            if (emotePickerOpen) {
                val pickerBg = if (prefs.oledMode) Color.Black else Color(0xFF121216)
                val pickerBar = if (prefs.oledMode) Color(0xFF0A0A0D) else Color(0xFF18181E)
                val pickerRail = if (prefs.oledMode) Color.Black else Color(0xFF0C0C10)
                val pickerBorder = if (prefs.oledMode) Color(0xFF1E1E24) else Color(0xFF2B2B33)
                val pickerTile = if (prefs.oledMode) Color(0xFF0E0E12) else Color(0xFF1A1A20)
                val pickerSelected = if (prefs.oledMode) Color(0xFF1C1C22) else Color(0xFF282832)

                Dialog(
                    onDismissRequest = { emotePickerOpen = false },
                    properties = DialogProperties(usePlatformDefaultWidth = false),
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth(0.94f)
                            .widthIn(max = 580.dp)
                            .fillMaxHeight(0.74f)
                            .heightIn(min = 360.dp, max = 580.dp),
                        shape = RoundedCornerShape(14.dp),
                        color = pickerBg,
                        border = androidx.compose.foundation.BorderStroke(1.dp, pickerBorder),
                        tonalElevation = 0.dp,
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            // Neutral dark header bar
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(pickerBar)
                                    .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = if (emoteQuery.isBlank()) "Emotes · $activeProvider" else "Search Emotes",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = VwColors.Text,
                                )
                                IconButton(
                                    onClick = { emotePickerOpen = false },
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Close emote picker",
                                        tint = VwColors.TextSecondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }

                            HorizontalDivider(color = pickerBorder)

                            // Main body: Left Provider Sidebar | Center Emote Grid | Right Section Rail
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                            ) {
                                // Left sidebar: Provider tabs with icons (scrollable so nothing clips)
                                Column(
                                    modifier = Modifier
                                        .width(58.dp)
                                        .fillMaxHeight()
                                        .background(pickerRail)
                                        .verticalScroll(rememberScrollState())
                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    for (prov in availableProviders) {
                                        val selected = emoteQuery.isBlank() && activeProvider == prov
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (selected) pickerSelected else Color.Transparent)
                                                .border(
                                                    width = if (selected) 1.dp else 0.dp,
                                                    color = if (selected) Color(0xFF454552) else Color.Transparent,
                                                    shape = RoundedCornerShape(10.dp),
                                                )
                                                .clickable {
                                                    activeProvider = prov
                                                    emoteQuery = ""
                                                    scope.launch { pickerGridState.scrollToItem(0) }
                                                }
                                                .padding(vertical = 7.dp, horizontal = 2.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            ProviderRailIcon(provider = prov, platform = platform)
                                            Text(
                                                text = when {
                                                    prov == "Twitch" && platform == "kick" -> "Kick"
                                                    prov == "Favorites" -> "Favs"
                                                    else -> prov
                                                },
                                                fontSize = 9.5.sp,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                color = if (selected) VwColors.Text else VwColors.TextDim,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }

                                VerticalDivider(color = pickerBorder)

                                // Center: Categorized Emote Grid
                                if (visibleSections.isEmpty()) {
                                    Box(
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            when {
                                                activeProvider == "Favorites" -> "Long-press any emote to favorite it"
                                                assets.emotes.isEmpty() -> "Loading emotes…"
                                                else -> "No matching emotes"
                                            },
                                            color = VwColors.TextDim,
                                            fontSize = 12.5.sp,
                                        )
                                    }
                                } else {
                                    LazyVerticalGrid(
                                        state = pickerGridState,
                                        columns = GridCells.Adaptive(minSize = 62.dp),
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                    ) {
                                        visibleSections.forEachIndexed { secIdx, sec ->
                                            item(
                                                key = "hdr:$secIdx:${sec.provider}:${sec.label}",
                                                span = { GridItemSpan(maxLineSpan) },
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                                                ) {
                                                    if (sec.avatarUrl != null && sec.avatarUrl.startsWith("https://")) {
                                                        AsyncImage(
                                                            model = sec.avatarUrl,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(18.dp).clip(CircleShape),
                                                        )
                                                    }
                                                    Text(
                                                        text = sec.label.uppercase(),
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = VwColors.TextSecondary,
                                                    )
                                                    Text(
                                                        text = sec.emotes.size.toString(),
                                                        fontSize = 10.5.sp,
                                                        color = VwColors.TextDim,
                                                    )
                                                }
                                            }
                                            itemsIndexed(
                                                sec.emotes,
                                                key = { emoteIdx, it -> "$secIdx:$emoteIdx:${sec.provider}:${it.code}" },
                                            ) { _, emote ->
                                                val isEmoji = emote.url.startsWith("emoji:")
                                                val starred = emote.code in favoriteSet
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(pickerTile)
                                                        .combinedClickable(
                                                            onClick = {
                                                                val curText = draft.text
                                                                val pos = draft.selection.end.coerceIn(0, curText.length)
                                                                val before = curText.substring(0, pos)
                                                                val after = curText.substring(pos)
                                                                val prefix = if (before.isEmpty() || before.endsWith(" ")) "" else " "
                                                                val suffix = if (after.startsWith(" ")) "" else " "
                                                                val inserted = "$prefix${emote.code}$suffix"
                                                                val nextText = before + inserted + after
                                                                draft = TextFieldValue(
                                                                    text = nextText,
                                                                    selection = TextRange(before.length + inserted.length),
                                                                )
                                                            },
                                                            onLongClick = {
                                                                val next = if (starred) {
                                                                    prefs.favoriteEmotes - emote.code
                                                                } else {
                                                                    prefs.favoriteEmotes + emote.code
                                                                }
                                                                onPrefsChanged(prefs.copy(favoriteEmotes = next))
                                                            },
                                                        )
                                                        .padding(horizontal = 4.dp, vertical = 6.dp),
                                                ) {
                                                    Column(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalAlignment = Alignment.CenterHorizontally,
                                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                                    ) {
                                                        if (isEmoji) {
                                                            Text(
                                                                text = emote.code,
                                                                fontSize = 26.sp,
                                                            )
                                                        } else {
                                                            AsyncImage(
                                                                model = emote.url,
                                                                contentDescription = emote.code,
                                                                imageLoader = gifImageLoader,
                                                                modifier = Modifier.size(36.dp),
                                                            )
                                                            Text(
                                                                text = emote.code,
                                                                fontSize = 9.5.sp,
                                                                color = VwColors.TextDim,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                        }
                                                    }
                                                    if (starred) {
                                                        Icon(
                                                            Icons.Default.Star,
                                                            contentDescription = "Favorited",
                                                            tint = Color(0xFFFACC15),
                                                            modifier = Modifier
                                                                .align(Alignment.TopEnd)
                                                                .size(11.dp),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // Right sidebar: Desktop-style section jump rail (broadcaster profile picture, Globe, emoji glyph, etc.)
                                if (visibleSections.size > 1 && emoteQuery.isBlank()) {
                                    VerticalDivider(color = pickerBorder)
                                    Column(
                                        modifier = Modifier
                                            .width(46.dp)
                                            .fillMaxHeight()
                                            .background(pickerRail)
                                            .verticalScroll(rememberScrollState())
                                            .padding(vertical = 8.dp, horizontal = 4.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        var runningIndex = 0
                                        for (sec in visibleSections) {
                                            val targetIdx = runningIndex
                                            runningIndex += 1 + sec.emotes.size
                                            val isGlobal = sec.label.equals("Global", ignoreCase = true)
                                            val isEffects = sec.label.contains("Effect", ignoreCase = true)
                                            val isEmojiGlyph = sec.provider == "Emoji" && !sec.avatarUrl.isNullOrEmpty()
                                            Box(
                                                modifier = Modifier
                                                    .size(34.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(pickerTile)
                                                    .clickable {
                                                        scope.launch { pickerGridState.animateScrollToItem(targetIdx) }
                                                    },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                when {
                                                    sec.avatarUrl != null && sec.avatarUrl.startsWith("https://") -> {
                                                        AsyncImage(
                                                            model = sec.avatarUrl,
                                                            contentDescription = sec.label,
                                                            modifier = Modifier.size(26.dp).clip(CircleShape),
                                                        )
                                                    }
                                                    isEmojiGlyph -> {
                                                        Text(sec.avatarUrl!!, fontSize = 18.sp)
                                                    }
                                                    isGlobal -> {
                                                        Icon(
                                                            Icons.Default.Public,
                                                            contentDescription = sec.label,
                                                            tint = VwColors.TextSecondary,
                                                            modifier = Modifier.size(18.dp),
                                                        )
                                                    }
                                                    isEffects -> {
                                                        Icon(
                                                            Icons.Default.AutoAwesome,
                                                            contentDescription = sec.label,
                                                            tint = VwColors.TextSecondary,
                                                            modifier = Modifier.size(18.dp),
                                                        )
                                                    }
                                                    else -> {
                                                        Text(
                                                            text = sec.label.take(1).uppercase(),
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = VwColors.Text,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(color = pickerBorder)

                            // Bottom Search Bar (matches desktop layout)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(pickerBar)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(pickerRail)
                                        .border(1.dp, pickerBorder, RoundedCornerShape(8.dp))
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        Icons.Default.Search,
                                        contentDescription = null,
                                        tint = VwColors.TextDim,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Box(modifier = Modifier.weight(1f)) {
                                        if (emoteQuery.isEmpty()) {
                                            Text("Search all emotes…", fontSize = 13.sp, color = VwColors.TextDim)
                                        }
                                        BasicTextField(
                                            value = emoteQuery,
                                            onValueChange = { emoteQuery = it },
                                            singleLine = true,
                                            textStyle = TextStyle(color = VwColors.Text, fontSize = 13.sp),
                                            cursorBrush = SolidColor(VwColors.Text),
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    if (emoteQuery.isNotEmpty()) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = "Clear search",
                                            tint = VwColors.TextDim,
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clickable { emoteQuery = "" },
                                        )
                                    }
                                }
                                TextButton(onClick = { emotePickerOpen = false }) {
                                    Text("Done", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = VwColors.Text)
                                }
                            }
                        }
                    }
                }
            }

            // Composer row with inline animated emote rendering inside the text field
            val imeVisible = WindowInsets.ime.getBottom(density) > 0
            val composerBg = if (overlayMode) {
                (if (prefs.oledMode) Color.Black else Color(0xFF14141A))
                    .copy(alpha = (overlayAlpha + 0.15f).coerceAtMost(0.96f))
            } else {
                MaterialTheme.colorScheme.surface
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(composerBg)
                    .padding(
                        start = 8.dp,
                        end = 8.dp,
                        top = 6.dp,
                        bottom = if (imeVisible) 14.dp else 8.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (overlayMode) points?.let { PointsButton(it) }
                IconButton(
                    onClick = {
                        emotePickerOpen = !emotePickerOpen
                        if (emotePickerOpen) {
                            keyboardController?.hide()
                        }
                    },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.Default.EmojiEmotions,
                        contentDescription = "Emotes",
                        tint = if (emotePickerOpen) VwColors.VioletHover else VwColors.TextSecondary,
                    )
                }

                // Inline-emote BasicTextField (renders typed emotes as images over em-space slots)
                var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
                val (_, inlineSpans) = remember(draft.text, assets.emotes) {
                    buildComposerTransform(draft.text, assets.emotes)
                }
                val visualTransform = remember(assets.emotes) {
                    VisualTransformation { text -> buildComposerTransform(text.text, assets.emotes).first }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.background)
                        .border(1.dp, VwColors.Border, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (draft.text.isEmpty()) {
                        Text("Send a message…", fontSize = 13.5.sp, color = VwColors.TextDim)
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = { updated ->
                            draft = applyAtomicEmoteDelete(draft, updated, assets.emotes)
                        },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = VwColors.Text,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        ),
                        cursorBrush = SolidColor(VwColors.VioletHover),
                        visualTransformation = visualTransform,
                        onTextLayout = { textLayout = it },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { sendCurrent() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    // Draw inline emote images directly over each reserved `\u2003\u2003` slot
                    val layout = textLayout
                    if (layout != null && inlineSpans.isNotEmpty()) {
                        for (span in inlineSpans) {
                            if (span.transStart < layout.layoutInput.text.length &&
                                span.transEnd <= layout.layoutInput.text.length
                            ) {
                                val startBox = layout.getBoundingBox(span.transStart)
                                val endBox = layout.getBoundingBox((span.transEnd - 1).coerceAtLeast(span.transStart))
                                val widthPx = (endBox.right - startBox.left).coerceAtLeast(startBox.height)
                                val heightPx = startBox.height.coerceAtLeast(1f)
                                val sizeDp = with(density) { (heightPx * 1.15f).toDp() }
                                val widthDp = with(density) { widthPx.toDp() }
                                Box(
                                    modifier = Modifier
                                        .offset {
                                            IntOffset(
                                                x = startBox.left.roundToInt(),
                                                y = (startBox.top - heightPx * 0.08f).roundToInt(),
                                            )
                                        }
                                        .width(widthDp)
                                        .height(sizeDp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    AsyncImage(
                                        model = span.url,
                                        contentDescription = span.code,
                                        imageLoader = gifImageLoader,
                                        modifier = Modifier.size(sizeDp),
                                    )
                                }
                            }
                        }
                    }
                }

                IconButton(
                    enabled = !sending && draft.text.isNotBlank(),
                    onClick = { sendCurrent() },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send",
                        tint = if (draft.text.isNotBlank()) VwColors.Violet else VwColors.TextDim,
                    )
                }
            }
        }
    }
}

private val timeFormatter = SimpleDateFormat("HH:mm", Locale.getDefault())

private fun codePointOffsetSafe(text: String, cpIndex: Int): Int {
    val total = text.codePointCount(0, text.length)
    val clamped = cpIndex.coerceIn(0, total)
    return text.offsetByCodePoints(0, clamped)
}

@Composable
private fun ChatMessageRow(
    msg: ChatMessage,
    assets: ChatAssets,
    prefs: AppPrefs,
    imageLoader: ImageLoader,
) {
    val fontSizeSp = prefs.chatFontSizeSp
    val nameColor = remember(msg.color) { parseHexColor(msg.color) }
    val emoteSize = (fontSizeSp * 1.6f).sp
    val badgeSize = (fontSizeSp * 1.15f).sp

    val (annotated, inlineContent) = remember(
        msg.id,
        msg.text,
        msg.emotes,
        assets,
        fontSizeSp,
        prefs.showTimestamps,
        prefs.showBadges,
    ) {
        val inlineMap = mutableMapOf<String, InlineTextContent>()
        var inlineIdx = 0

        val text = buildAnnotatedString {
            if (prefs.showTimestamps && msg.timestampMs > 0) {
                val stamp = synchronized(timeFormatter) { timeFormatter.format(Date(msg.timestampMs)) }
                withStyle(SpanStyle(color = VwColors.TextDim, fontSize = (fontSizeSp - 2f).coerceAtLeast(10f).sp)) {
                    append("$stamp ")
                }
            }
            if (prefs.showBadges) {
                for (badgeKey in msg.badges) {
                    val url = assets.badges[badgeKey] ?: continue
                    val key = "b_${inlineIdx++}"
                    inlineMap[key] = InlineTextContent(
                        Placeholder(badgeSize, badgeSize, PlaceholderVerticalAlign.TextCenter),
                    ) {
                        AsyncImage(
                            model = url,
                            contentDescription = badgeKey,
                            imageLoader = imageLoader,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    appendInlineContent(key, "[$badgeKey]")
                    append(" ")
                }
            }

            withStyle(SpanStyle(color = nameColor, fontWeight = FontWeight.Bold)) {
                append(msg.displayName)
            }
            if (!msg.action) {
                withStyle(SpanStyle(color = VwColors.TextDim)) { append(": ") }
            } else {
                append(" ")
            }

            val bodyStyle = if (msg.action) {
                SpanStyle(color = nameColor, fontStyle = FontStyle.Italic)
            } else {
                SpanStyle(color = VwColors.Text)
            }
            withStyle(bodyStyle) {
                val chars = msg.text
                var cursorUtf16 = 0
                val sortedSpans = msg.emotes.sortedBy { it.start }
                for (span in sortedSpans) {
                    val startUtf16 = codePointOffsetSafe(chars, span.start)
                    val endUtf16 = codePointOffsetSafe(chars, span.end)
                    if (startUtf16 > cursorUtf16) {
                        appendThirdPartyEmotes(
                            segment = chars.substring(cursorUtf16, startUtf16),
                            emotes = assets.emotes,
                            emoteSize = emoteSize,
                            imageLoader = imageLoader,
                            inlineMap = inlineMap,
                            nextId = { "e_${inlineIdx++}" },
                        )
                    }
                    if (startUtf16 >= cursorUtf16 && endUtf16 > startUtf16) {
                        val key = "e_${inlineIdx++}"
                        val label = chars.substring(startUtf16, endUtf16)
                        inlineMap[key] = InlineTextContent(
                            Placeholder(emoteSize, emoteSize, PlaceholderVerticalAlign.TextCenter),
                        ) {
                            AsyncImage(
                                model = span.url,
                                contentDescription = label,
                                imageLoader = imageLoader,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        appendInlineContent(key, label)
                        cursorUtf16 = endUtf16
                    }
                }
                if (cursorUtf16 < chars.length) {
                    appendThirdPartyEmotes(
                        segment = chars.substring(cursorUtf16),
                        emotes = assets.emotes,
                        emoteSize = emoteSize,
                        imageLoader = imageLoader,
                        inlineMap = inlineMap,
                        nextId = { "e_${inlineIdx++}" },
                    )
                }
            }
        }
        text to inlineMap
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        if (msg.replyToUser != null) {
            Text(
                text = "Replying to @${msg.replyToUser}: ${msg.replyToText.orEmpty()}",
                fontSize = (fontSizeSp - 2.5f).coerceAtLeast(10f).sp,
                color = VwColors.TextDim,
                maxLines = 1,
            )
        }
        Text(
            text = annotated,
            inlineContent = inlineContent,
            fontSize = fontSizeSp.sp,
            lineHeight = (fontSizeSp * 1.38f).sp,
        )
    }
}

private fun AnnotatedString.Builder.appendThirdPartyEmotes(
    segment: String,
    emotes: Map<String, String>,
    emoteSize: androidx.compose.ui.unit.TextUnit,
    imageLoader: ImageLoader,
    inlineMap: MutableMap<String, InlineTextContent>,
    nextId: () -> String,
) {
    if (emotes.isEmpty()) {
        append(segment)
        return
    }
    val words = segment.split(" ")
    words.forEachIndexed { idx, word ->
        val url = emotes[word]
        if (url != null) {
            val key = nextId()
            inlineMap[key] = InlineTextContent(
                Placeholder(emoteSize, emoteSize, PlaceholderVerticalAlign.TextCenter),
            ) {
                AsyncImage(
                    model = url,
                    contentDescription = word,
                    imageLoader = imageLoader,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            appendInlineContent(key, word)
        } else {
            append(word)
        }
        if (idx < words.lastIndex) append(" ")
    }
}

@Composable
private fun ProviderRailIcon(provider: String, platform: String) {
    when (provider) {
        "Favorites" -> Icon(
            Icons.Default.Star,
            contentDescription = "Favorites",
            tint = Color(0xFFFACC15),
            modifier = Modifier.size(20.dp),
        )
        "Kick", "Twitch" -> Icon(
            painter = painterResource(if (platform == "kick") R.drawable.ic_kick else R.drawable.ic_twitch),
            contentDescription = provider,
            tint = Color.Unspecified,
            modifier = Modifier.size(20.dp),
        )
        "7TV" -> Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF0EA5E9)),
            contentAlignment = Alignment.Center,
        ) {
            Text("7TV", fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 1)
        }
        "BTTV" -> Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFFD50014)),
            contentAlignment = Alignment.Center,
        ) {
            Text("BT", fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 1)
        }
        "FFZ" -> Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF6366F1)),
            contentAlignment = Alignment.Center,
        ) {
            Text("FFZ", fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 1)
        }
        else -> Icon(
            Icons.Default.EmojiEmotions,
            contentDescription = provider,
            tint = VwColors.TextSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * Treats known emote tokens as atomic characters on single-character backspace:
 * backspacing into an emote (or into the trailing space right after a freshly
 * inserted emote at the end) removes the whole emote in one tap and places the
 * cursor cleanly where the emote was.
 */
private fun applyAtomicEmoteDelete(
    oldValue: TextFieldValue,
    newValue: TextFieldValue,
    emotes: Map<String, String>,
): TextFieldValue {
    val oldText = oldValue.text
    val newText = newValue.text
    if (emotes.isEmpty() || newText.length != oldText.length - 1) return newValue
    var delIdx = oldText.lastIndex
    for (i in newText.indices) {
        if (oldText[i] != newText[i]) {
            delIdx = i
            break
        }
    }
    var i = 0
    while (i < oldText.length) {
        if (oldText[i].isWhitespace()) {
            i++
            continue
        }
        val start = i
        while (i < oldText.length && !oldText[i].isWhitespace()) i++
        val end = i
        val word = oldText.substring(start, end)
        if (word in emotes) {
            if (delIdx in start until end) {
                val removeEnd = if (end < oldText.length && oldText[end] == ' ' && (start == 0 || oldText[start - 1] == ' ')) {
                    end + 1
                } else {
                    end
                }
                val result = oldText.removeRange(start, removeEnd)
                return TextFieldValue(result, selection = TextRange(start.coerceIn(0, result.length)))
            }
            if (delIdx == end && delIdx == oldText.lastIndex && oldText[delIdx] == ' ') {
                val result = oldText.removeRange(start, end + 1)
                return TextFieldValue(result, selection = TextRange(start.coerceIn(0, result.length)))
            }
        }
    }
    return newValue
}

private fun parseHexColor(hex: String): Color = runCatching {
    val clean = hex.removePrefix("#")
    Color(0xFF000000L or clean.toLong(16))
}.getOrDefault(VwColors.VioletHover)
