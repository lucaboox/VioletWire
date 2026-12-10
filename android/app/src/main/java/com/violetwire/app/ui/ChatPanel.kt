package com.violetwire.app.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Public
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
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import com.violetwire.app.core.*
import com.violetwire.app.ui.theme.VwColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private const val MAX_MESSAGES = 350
private val PROVIDER_ORDER = listOf("7TV", "Twitch", "BTTV", "FFZ")

private data class ChatEntry(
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

@Composable
fun ChatPanel(
    platform: String,
    channel: String,
    initialRoomId: String,
    session: SavedSession?,
    prefs: AppPrefs,
    modifier: Modifier = Modifier,
    overlayMode: Boolean = false,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val pickerGridState = rememberLazyGridState()

    val gifImageLoader = remember(context) {
        ImageLoader.Builder(context)
            .components {
                if (Build.VERSION.SDK_INT >= 28) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .build()
    }

    var connectionState by remember(platform, channel) { mutableStateOf("Connecting") }
    var roomId by remember(platform, channel) { mutableStateOf(initialRoomId) }
    var assets by remember(platform, channel) { mutableStateOf(ChatAssets()) }
    val messages = remember(platform, channel) { mutableStateListOf<ChatEntry>() }
    var nextSeq by remember(platform, channel) { mutableLongStateOf(1L) }
    var draft by remember { mutableStateOf("") }
    var sendError by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var emotePickerOpen by remember { mutableStateOf(false) }
    var emoteQuery by remember { mutableStateOf("") }
    var activeProvider by remember { mutableStateOf("7TV") }

    DisposableEffect(platform, channel) {
        val chatId = VioletWireCore.startChat(platform, channel)
        val job = scope.launch {
            while (true) {
                val events = VioletWireCore.pollChat(chatId)
                for (ev in events) {
                    when (ev.kind) {
                        "state" -> ev.state?.let { connectionState = it }
                        "room" -> ev.roomId?.let { if (it.isNotEmpty()) roomId = it }
                        "message" -> ev.message?.let { msg ->
                            messages.add(ChatEntry(nextSeq++, msg))
                        }
                        "delete" -> ev.messageId?.let { id ->
                            messages.removeAll { it.message.id == id }
                        }
                        "clear_user" -> ev.login?.let { login ->
                            messages.removeAll { it.message.login == login }
                        }
                        "clear" -> messages.clear()
                    }
                }
                if (messages.size > MAX_MESSAGES) {
                    messages.removeRange(0, messages.size - MAX_MESSAGES)
                }
                delay(120)
            }
        }
        onDispose {
            job.cancel()
            VioletWireCore.stopChat(chatId)
        }
    }

    LaunchedEffect(platform, roomId, session?.token?.accessToken, prefs.thirdPartyEmotes) {
        var resolvedRoom = roomId
        if (resolvedRoom.isEmpty() && platform == "twitch" && session != null) {
            VioletWireCore.lookupTwitchUserId(session.token.accessToken, channel)
                .onSuccess { if (!it.isNullOrEmpty()) { resolvedRoom = it; roomId = it } }
        }
        assets = VioletWireCore.loadChatAssets(
            platform = platform,
            roomId = resolvedRoom,
            accessToken = session?.token?.accessToken.orEmpty(),
            thirdParty = prefs.thirdPartyEmotes,
        )
    }

    val availableProviders = remember(assets.categories) {
        val present = assets.categories.map { it.provider }.toSet()
        PROVIDER_ORDER.filter { it in present }.ifEmpty { PROVIDER_ORDER }
    }
    LaunchedEffect(availableProviders) {
        if (activeProvider !in availableProviders && availableProviders.isNotEmpty()) {
            activeProvider = availableProviders.first()
        }
    }

    val visibleSections = remember(assets.categories, activeProvider, emoteQuery) {
        val q = emoteQuery.trim()
        if (q.isNotEmpty()) {
            // Search across every provider, just like desktop `picker_sections`.
            assets.categories.mapNotNull { cat ->
                val matched = cat.emotes.filter { it.code.contains(q, ignoreCase = true) }
                if (matched.isEmpty()) null else cat.copy(
                    label = "${cat.provider} · ${cat.label}",
                    emotes = matched,
                )
            }
        } else {
            assets.categories.filter { it.provider == activeProvider }
        }
    }

    // Keep chat pinned to the newest message unless the user explicitly drags up.
    // Keying on `nextSeq` (not `messages.size`) ensures auto-scroll keeps working
    // once the ring buffer hits MAX_MESSAGES, and checking `isUserDragging`
    // ensures fast message bursts or programmatic scrolls never trip pause mode.
    var autoScroll by remember(platform, channel) { mutableStateOf(true) }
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
        val s = session ?: return
        if (sending || draft.isBlank() || roomId.isEmpty()) return
        val textToSend = draft.trim()
        draft = ""
        sendError = null
        sending = true
        scope.launch {
            VioletWireCore.sendChatMessage(
                accessToken = s.token.accessToken,
                broadcasterId = roomId,
                senderId = s.identity.userId,
                message = textToSend,
            ).onFailure { err ->
                sendError = err.message
                draft = textToSend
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
                Text(
                    text = connectionState,
                    fontSize = 11.sp,
                    color = if (connectionState == "Connected") Color(0xFF4ADE80) else VwColors.TextDim,
                    maxLines = 1,
                )
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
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

        if (platform == "twitch" && session != null && roomId.isNotEmpty()) {
            // Desktop-style categorized Emote Picker (provider tabs + side rail + sections)
            if (emotePickerOpen) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, VwColors.Border),
                ) {
                    // Provider tabs row + search
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        for (prov in availableProviders) {
                            val selected = emoteQuery.isBlank() && activeProvider == prov
                            Column(
                                modifier = Modifier
                                    .clickable {
                                        activeProvider = prov
                                        emoteQuery = ""
                                        scope.launch { pickerGridState.scrollToItem(0) }
                                    }
                                    .padding(vertical = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = prov,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) VwColors.VioletHover else VwColors.TextDim,
                                )
                                Spacer(Modifier.height(3.dp))
                                Box(
                                    Modifier
                                        .width(34.dp)
                                        .height(2.dp)
                                        .background(if (selected) VwColors.VioletHover else Color.Transparent),
                                )
                            }
                        }
                    }

                    // Search box
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.background)
                            .border(1.dp, VwColors.Border, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        if (emoteQuery.isEmpty()) {
                            Text("Search all emotes…", fontSize = 12.sp, color = VwColors.TextDim)
                        }
                        BasicTextField(
                            value = emoteQuery,
                            onValueChange = { emoteQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(color = VwColors.Text, fontSize = 12.5.sp),
                            cursorBrush = SolidColor(VwColors.VioletHover),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Spacer(Modifier.height(6.dp))

                    // Side rail + categorized emote grid
                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        // Left side rail for quick section jump (Channel / Global)
                        if (visibleSections.size > 1 && emoteQuery.isBlank()) {
                            Column(
                                modifier = Modifier
                                    .width(40.dp)
                                    .fillMaxHeight()
                                    .background(MaterialTheme.colorScheme.background)
                                    .padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                var runningIndex = 0
                                for (sec in visibleSections) {
                                    val targetIdx = runningIndex
                                    runningIndex += 1 + sec.emotes.size
                                    IconButton(
                                        onClick = {
                                            scope.launch { pickerGridState.animateScrollToItem(targetIdx) }
                                        },
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surfaceVariant),
                                    ) {
                                        Icon(
                                            imageVector = if (sec.label.contains("Global", ignoreCase = true)) {
                                                Icons.Default.Public
                                            } else {
                                                Icons.Default.Tv
                                            },
                                            contentDescription = sec.label,
                                            tint = VwColors.TextSecondary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }

                        if (visibleSections.isEmpty()) {
                            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                                Text(
                                    if (assets.emotes.isEmpty()) "Loading emotes…" else "No matching emotes",
                                    color = VwColors.TextDim,
                                    fontSize = 12.sp,
                                )
                            }
                        } else {
                            LazyVerticalGrid(
                                state = pickerGridState,
                                columns = GridCells.Adaptive(minSize = 54.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            ) {
                                for (sec in visibleSections) {
                                    item(
                                        key = "hdr:${sec.provider}:${sec.label}",
                                        span = { GridItemSpan(maxLineSpan) },
                                    ) {
                                        Text(
                                            text = "${sec.label} (${sec.emotes.size})",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = VwColors.TextDim,
                                            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                                        )
                                    }
                                    items(
                                        sec.emotes,
                                        key = { "${sec.provider}:${sec.label}:${it.code}" },
                                    ) { emote ->
                                        Column(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable {
                                                    val prefix = if (draft.isEmpty() || draft.endsWith(" ")) "" else " "
                                                    draft = "$draft$prefix${emote.code} "
                                                }
                                                .padding(4.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            AsyncImage(
                                                model = emote.url,
                                                contentDescription = emote.code,
                                                imageLoader = gifImageLoader,
                                                modifier = Modifier.size(30.dp),
                                            )
                                            Text(
                                                text = emote.code,
                                                fontSize = 9.sp,
                                                color = VwColors.TextDim,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Composer row with inline animated emote rendering inside the text field
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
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
                val (_, inlineSpans) = remember(draft, assets.emotes) {
                    buildComposerTransform(draft, assets.emotes)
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
                    if (draft.isEmpty()) {
                        Text("Send a message…", fontSize = 13.5.sp, color = VwColors.TextDim)
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it },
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
                    enabled = !sending && draft.isNotBlank(),
                    onClick = { sendCurrent() },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send",
                        tint = if (draft.isNotBlank()) VwColors.Violet else VwColors.TextDim,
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
        assets.emotes.size,
        assets.badges.size,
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

private fun parseHexColor(hex: String): Color = runCatching {
    val clean = hex.removePrefix("#")
    Color(0xFF000000L or clean.toLong(16))
}.getOrDefault(VwColors.VioletHover)
