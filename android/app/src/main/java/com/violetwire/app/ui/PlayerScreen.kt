package com.violetwire.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.ViewSidebar
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.violetwire.app.core.*
import com.violetwire.app.ui.theme.VwColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    platform: String,
    channel: String,
    displayName: String,
    roomId: String,
    session: SavedSession?,
    prefs: AppPrefs,
    inPipMode: Boolean,
    isFullscreen: Boolean,
    onFullscreenChanged: (Boolean) -> Unit,
    onPrefsChanged: (AppPrefs) -> Unit,
    onEnterPip: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var playback by remember(platform, channel) { mutableStateOf<ResolvedPlayback?>(null) }
    var selectedQuality by remember(platform, channel) { mutableStateOf(prefs.defaultQuality) }
    var loading by remember(platform, channel) { mutableStateOf(true) }
    var buffering by remember(platform, channel) { mutableStateOf(false) }
    var isOffline by remember(platform, channel) { mutableStateOf(false) }
    var error by remember(platform, channel) { mutableStateOf<String?>(null) }
    var relayStatus by remember(platform, channel) { mutableStateOf(RelayStatus()) }
    var qualitySheetOpen by remember { mutableStateOf(false) }
    var quickSettingsOpen by remember { mutableStateOf(false) }
    var chatVisible by remember { mutableStateOf(true) }
    var overlayChat by remember { mutableStateOf(false) }
    var viewerCount by remember(platform, channel) { mutableStateOf<Long?>(null) }
    var isPaused by remember { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var controlsInteractionTick by remember { mutableIntStateOf(0) }

    // Hoist chat connection & messages above fullscreen/overlay/side-bottom branches
    // so toggling fullscreen or chat layout never reconnects or loses messages.
    val chatController = rememberChatController(
        platform = platform,
        channel = channel,
        initialRoomId = roomId,
        session = session,
        prefs = prefs,
    )

    // Live draggable chat sizes
    var sideChatWidthDp by remember(prefs.sideChatWidthDp) { mutableFloatStateOf(prefs.sideChatWidthDp) }
    var portraitVideoWeight by remember { mutableFloatStateOf(0.36f) }

    BackHandler(enabled = isFullscreen) {
        onFullscreenChanged(false)
    }

    val exoPlayer = remember(context) {
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = true
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                buffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_ENDED) {
                    isOffline = true
                    error = null
                }
            }

            override fun onPlayerError(playbackError: PlaybackException) {
                if (relayStatus.ended) {
                    isOffline = true
                    error = null
                } else {
                    error = playbackError.message ?: "Playback interrupted."
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
            playback?.relaySessionId?.let { VioletWireCore.stopRelay(it) }
            onFullscreenChanged(false)
        }
    }

    LaunchedEffect(controlsVisible, isPaused, controlsInteractionTick) {
        if (controlsVisible && !isPaused) {
            delay(3500)
            controlsVisible = false
        }
    }

    fun togglePlayPause() {
        controlsInteractionTick++
        if (isPaused) {
            isPaused = false
            exoPlayer.seekToDefaultPosition()
            exoPlayer.playWhenReady = true
            exoPlayer.play()
        } else {
            isPaused = true
            exoPlayer.playWhenReady = false
            exoPlayer.pause()
        }
    }

    fun toggleMute() {
        controlsInteractionTick++
        isMuted = !isMuted
        exoPlayer.volume = if (isMuted) 0f else 1f
    }

    fun loadStream(quality: String) {
        scope.launch {
            loading = true
            isOffline = false
            error = null
            isPaused = false
            val previousRelay = playback?.relaySessionId
            VioletWireCore.openStream(platform, channel, quality, prefs.lowLatency)
                .onSuccess { resolved ->
                    playback = resolved
                    selectedQuality = resolved.selectedQuality
                    val item = MediaItem.Builder()
                        .setUri(resolved.relayUrl)
                        .setMimeType(MimeTypes.APPLICATION_M3U8)
                        .build()
                    exoPlayer.setMediaItem(item)
                    exoPlayer.prepare()
                    exoPlayer.playWhenReady = true
                    exoPlayer.volume = if (isMuted) 0f else 1f
                    previousRelay?.let { VioletWireCore.stopRelay(it) }
                }
                .onFailure { err ->
                    val msg = err.message.orEmpty()
                    if (msg.contains("offline", ignoreCase = true)) {
                        isOffline = true
                        error = null
                    } else {
                        error = msg.ifEmpty { "Could not start playback." }
                    }
                }
            loading = false
        }
    }

    LaunchedEffect(platform, channel, prefs.lowLatency) {
        loadStream(prefs.defaultQuality)
    }

    LaunchedEffect(platform, channel) {
        while (true) {
            viewerCount = VioletWireCore.channelViewers(platform, channel)
            delay(45_000)
        }
    }

    LaunchedEffect(playback?.relaySessionId) {
        val id = playback?.relaySessionId ?: return@LaunchedEffect
        while (true) {
            val status = VioletWireCore.relayStatus(id)
            relayStatus = status
            if (status.ended) {
                isOffline = true
                error = null
            }
            delay(1500)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // Portrait/vertical puts chat on the bottom; landscape puts chat on the side.
        val isLandscape = maxWidth > maxHeight
        val sideBySide = when (prefs.chatLayoutMode) {
            ChatLayoutMode.AUTO -> isLandscape
            ChatLayoutMode.SIDE -> true
            ChatLayoutMode.BOTTOM -> false
        }

        val qualityLabel = if (selectedQuality == "best") "Auto" else selectedQuality

    val videoBox: @Composable (Modifier) -> Unit = { mod ->
        Box(
            modifier = mod
                .background(Color.Black)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    if (!inPipMode) {
                        controlsVisible = !controlsVisible
                        controlsInteractionTick++
                    }
                },
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = false
                        keepScreenOn = prefs.keepScreenOn
                    }
                },
                update = { view ->
                    view.useController = false
                    view.keepScreenOn = prefs.keepScreenOn
                },
                modifier = Modifier.fillMaxSize(),
            )

            if ((loading || buffering) && error == null && !isOffline) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = VwColors.Violet)
                }
            }

            if (isOffline && !loading) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color(0xE60B0B0F)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(16.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(Color(0xFF3F3F46))
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                        ) {
                            Text(
                                "OFFLINE",
                                color = Color(0xFFE4E4E7),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                        Text(
                            "$displayName is offline",
                            color = VwColors.Text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "This channel isn't streaming right now.",
                            color = VwColors.TextDim,
                            fontSize = 12.5.sp,
                        )
                        Spacer(Modifier.height(2.dp))
                        Button(
                            onClick = { loadStream(selectedQuality) },
                            colors = ButtonDefaults.buttonColors(containerColor = VwColors.Primary),
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Try again")
                        }
                    }
                }
            } else if (error != null && !loading) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color(0xCC000000)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(16.dp),
                    ) {
                        Text(error!!, color = VwColors.Text, fontSize = 14.sp)
                        Button(
                            onClick = { loadStream(selectedQuality) },
                            colors = ButtonDefaults.buttonColors(containerColor = VwColors.Primary),
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Try again")
                        }
                    }
                }
            }

            if (relayStatus.adBreak && !inPipMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 10.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xCC000000))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(
                        "Ad break · filtering Twitch ad…",
                        color = VwColors.Text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // Custom VioletWire Live Overlay Controls (tap video to show, auto-hides)
            // Also stays accessible on error/offline so Back/Settings remain reachable.
            if (controlsVisible && !inPipMode) {
                // Top gradient bar: Back + Quality icon (no text) + Streamer Name on left;
                // Side/Bottom layout + Quick Settings on right.
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xD8000000), Color.Transparent),
                            ),
                        )
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = {
                            controlsInteractionTick++
                            if (isFullscreen) onFullscreenChanged(false) else onBack()
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = Color.White,
                        )
                    }
                    Text(
                        text = displayName,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp),
                    )
                    IconButton(
                        onClick = {
                            controlsInteractionTick++
                            qualitySheetOpen = true
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            Icons.Default.Tune,
                            contentDescription = "Quality",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            controlsInteractionTick++
                            quickSettingsOpen = true
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            Icons.Default.Settings,
                            contentDescription = "Stream settings",
                            tint = Color.White,
                        )
                    }
                }

                // Bottom gradient bar: LIVE + viewers on left; PiP, Overlay, Chat, Fullscreen (far right) on right.
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color(0xD8000000)),
                            ),
                        )
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                controlsInteractionTick++
                                exoPlayer.seekToDefaultPosition()
                                exoPlayer.playWhenReady = true
                                exoPlayer.play()
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (isOffline) Color(0xFF71717A) else VwColors.LiveRed),
                        )
                        Text(
                            text = if (isOffline) "OFFLINE" else "LIVE",
                            color = if (isOffline) Color(0xFFD4D4D8) else Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        if (!isOffline && viewerCount != null) {
                            Text(
                                text = "· ${compactCount(viewerCount!!)} viewers",
                                color = Color(0xFFE4E4E7),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    Spacer(Modifier.weight(1f))

                    IconButton(
                        onClick = {
                            controlsInteractionTick++
                            onEnterPip()
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            Icons.Default.PictureInPictureAlt,
                            contentDescription = "Picture-in-Picture",
                            tint = Color.White,
                        )
                    }
                    IconButton(
                        onClick = {
                            controlsInteractionTick++
                            overlayChat = !overlayChat
                            if (overlayChat) chatVisible = true
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            Icons.Default.Layers,
                            contentDescription = "Toggle chat overlay",
                            tint = if (overlayChat && chatVisible) VwColors.VioletHover else Color.White,
                        )
                    }
                    IconButton(
                        onClick = {
                            controlsInteractionTick++
                            chatVisible = !chatVisible
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Chat,
                            contentDescription = "Toggle chat",
                            tint = if (chatVisible) VwColors.VioletHover else Color.White,
                        )
                    }
                    IconButton(
                        onClick = {
                            controlsInteractionTick++
                            onFullscreenChanged(!isFullscreen)
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                            contentDescription = if (isFullscreen) "Exit fullscreen" else "Fullscreen",
                            tint = Color.White,
                        )
                    }
                }
            }

            // Movable & resizable translucent chat overlay over the video (matches desktop)
            if (overlayChat && chatVisible && !inPipMode) {
                ChatOverlayBox(
                    chatController = chatController,
                    session = session,
                    prefs = prefs,
                    onPrefsChanged = onPrefsChanged,
                )
            }
        }
    }

    // Vertical drag bar between video and side chat
    val sideDragHandle: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .width(12.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.surface)
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { deltaPx ->
                        val deltaDp = with(density) { deltaPx.toDp().value }
                        val adjusted = if (prefs.chatOnLeft) sideChatWidthDp + deltaDp else sideChatWidthDp - deltaDp
                        sideChatWidthDp = adjusted.coerceIn(220f, 480f)
                    },
                    onDragStopped = {
                        onPrefsChanged(prefs.copy(sideChatWidthDp = sideChatWidthDp))
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(36.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(VwColors.Border),
            )
        }
    }

    if (inPipMode) {
        videoBox(Modifier.fillMaxSize())
    } else if (overlayChat) {
        videoBox(Modifier.fillMaxSize())
    } else if (sideBySide) {
        Row(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            val chatEl: @Composable () -> Unit = {
                if (chatVisible) {
                    ChatPanel(
                        controller = chatController,
                        session = session,
                        prefs = prefs,
                        modifier = Modifier.width(sideChatWidthDp.dp).fillMaxHeight(),
                        onPrefsChanged = onPrefsChanged,
                    )
                }
            }
            if (prefs.chatOnLeft) {
                chatEl()
                if (chatVisible) sideDragHandle()
                videoBox(Modifier.weight(1f).fillMaxHeight())
            } else {
                videoBox(Modifier.weight(1f).fillMaxHeight())
                if (chatVisible) sideDragHandle()
                chatEl()
            }
        }
    } else if (isFullscreen || !chatVisible) {
        videoBox(Modifier.fillMaxSize())
    } else {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val totalHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
            Column(modifier = Modifier.fillMaxSize()) {
                videoBox(Modifier.fillMaxWidth().weight(portraitVideoWeight))
                // Horizontal drag bar to resize chat height in portrait/bottom mode
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .background(MaterialTheme.colorScheme.surface)
                        .draggable(
                            orientation = Orientation.Vertical,
                            state = rememberDraggableState { deltaPx ->
                                portraitVideoWeight =
                                    (portraitVideoWeight + deltaPx / totalHeightPx).coerceIn(0.22f, 0.72f)
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(40.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(VwColors.Border),
                    )
                }
                ChatPanel(
                    controller = chatController,
                    session = session,
                    prefs = prefs,
                    modifier = Modifier.fillMaxWidth().weight(1f - portraitVideoWeight),
                    onPrefsChanged = onPrefsChanged,
                )
            }
        }
    }

    if (qualitySheetOpen) {
        val qualities = listOf("best") + (playback?.qualities.orEmpty().filter { it != "best" })
        AlertDialog(
            onDismissRequest = { qualitySheetOpen = false },
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            title = { Text("Stream Quality", color = VwColors.Text, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (q in qualities) {
                        val active = q == selectedQuality || (q == "best" && selectedQuality == "best")
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) VwColors.Primary.copy(alpha = 0.25f) else Color.Transparent)
                                .clickable {
                                    qualitySheetOpen = false
                                    loadStream(q)
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = if (q == "best") "Auto (Best)" else q,
                                color = if (active) VwColors.VioletHover else VwColors.Text,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            )
                            if (active) {
                                Text("Active", fontSize = 11.sp, color = VwColors.VioletHover)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { qualitySheetOpen = false }) { Text("Close") }
            },
        )
    }

    if (quickSettingsOpen) {
        QuickSettingsDialog(
            prefs = prefs,
            overlayChat = overlayChat,
            onOverlayChatChanged = { enabled ->
                overlayChat = enabled
                if (enabled) chatVisible = true
            },
            onPrefsChanged = onPrefsChanged,
            onDismiss = { quickSettingsOpen = false },
        )
    }
    }
}

@Composable
private fun ChatOverlayBox(
    chatController: ChatController,
    session: SavedSession?,
    prefs: AppPrefs,
    onPrefsChanged: (AppPrefs) -> Unit,
) {
    val density = LocalDensity.current
    val latestPrefs by rememberUpdatedState(prefs)
    val latestOnPrefsChanged by rememberUpdatedState(onPrefsChanged)

    var chromeVisible by remember { mutableStateOf(false) }
    var chromeTick by remember { mutableIntStateOf(0) }
    var isDragging by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val areaW = maxWidth.value
        val areaH = maxHeight.value
        val margin = 8f
        // Keep the overlay clear of the bottom player control bar so buttons stay tappable.
        val bottomMargin = 56f
        val minW = 200f.coerceAtMost((areaW - margin * 2f).coerceAtLeast(140f))
        val maxW = 520f.coerceAtMost((areaW - margin * 2f).coerceAtLeast(minW))
        val minH = 160f.coerceAtMost((areaH - margin - bottomMargin).coerceAtLeast(120f))
        val maxH = 800f.coerceAtMost((areaH - margin - bottomMargin).coerceAtLeast(minH))

        var widthDp by remember(prefs.chatOverlayWidthDp, areaW) {
            mutableFloatStateOf(prefs.chatOverlayWidthDp.coerceIn(minW, maxW))
        }
        var heightDp by remember(prefs.chatOverlayHeightDp, prefs.chatOverlayTopDp, areaH) {
            val defaultH = if (prefs.chatOverlayTopDp < 0f) (areaH - margin - bottomMargin).coerceIn(minH, maxH) else prefs.chatOverlayHeightDp
            mutableFloatStateOf(defaultH.coerceIn(minH, maxH))
        }
        var leftDp by remember(prefs.chatOverlayLeftDp, areaW) {
            val w = prefs.chatOverlayWidthDp.coerceIn(minW, maxW)
            val initial = if (prefs.chatOverlayLeftDp < 0f) areaW - w - 10f else prefs.chatOverlayLeftDp
            mutableFloatStateOf(initial.coerceIn(margin, (areaW - w - margin).coerceAtLeast(margin)))
        }
        var topDp by remember(prefs.chatOverlayTopDp, areaH) {
            val h = (if (prefs.chatOverlayTopDp < 0f) areaH - margin - bottomMargin else prefs.chatOverlayHeightDp).coerceIn(minH, maxH)
            val initial = if (prefs.chatOverlayTopDp < 0f) margin else prefs.chatOverlayTopDp
            mutableFloatStateOf(initial.coerceIn(margin, (areaH - h - bottomMargin).coerceAtLeast(margin)))
        }

        val saveGeometry: () -> Unit = {
            latestOnPrefsChanged(
                latestPrefs.copy(
                    chatOverlayLeftDp = leftDp,
                    chatOverlayTopDp = topDp,
                    chatOverlayWidthDp = widthDp,
                    chatOverlayHeightDp = heightDp,
                ),
            )
        }

        // Lift the overlay above the soft keyboard when typing so the composer stays visible,
        // and otherwise keep its bottom edge above the player controls bar.
        val imePx = WindowInsets.ime.getBottom(density)
        val navPx = WindowInsets.navigationBars.getBottom(density)
        val keyboardDp = with(density) { (imePx - navPx).coerceAtLeast(0).toDp().value }
        val activeBottomReserve = if (keyboardDp > 0f) keyboardDp + 12f else bottomMargin
        val usableH = (areaH - activeBottomReserve - margin).coerceAtLeast(120f)
        val renderHeightDp = heightDp.coerceAtMost(usableH)
        val renderTopDp = topDp.coerceIn(
            margin,
            (areaH - activeBottomReserve - renderHeightDp).coerceAtLeast(margin),
        )

        // Auto-hide the overlay chrome (border, top mover, composer) after 5s of idle.
        LaunchedEffect(chromeVisible, chromeTick, isDragging, keyboardDp > 0f, chatController.emotePickerOpen) {
            if (chromeVisible && !isDragging && keyboardDp == 0f && !chatController.emotePickerOpen) {
                delay(5000)
                chromeVisible = false
            }
        }

        var moveBarCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
        var resizeCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
        var resizeBrCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
        // GPU-only live drag translation so moving the overlay never recomposes chat messages.
        var dragTranslationX by remember { mutableFloatStateOf(0f) }
        var dragTranslationY by remember { mutableFloatStateOf(0f) }
        val showChrome = chromeVisible || isDragging || keyboardDp > 0f || chatController.emotePickerOpen

        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        x = with(density) { leftDp.dp.toPx() }.roundToInt(),
                        y = with(density) { renderTopDp.dp.toPx() }.roundToInt(),
                    )
                }
                .graphicsLayer {
                    translationX = dragTranslationX
                    translationY = dragTranslationY
                }
                .width(widthDp.dp)
                .height(renderHeightDp.dp)
                .clip(RoundedCornerShape(10.dp))
                .then(
                    if (showChrome) {
                        Modifier.border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(10.dp))
                    } else {
                        Modifier
                    },
                ),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top move bar + top-left resize handle (shown on tap, auto-hides when idle)
                if (chromeVisible || isDragging) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(30.dp)
                            .background(Color(0xFF0A0A0D).copy(alpha = (prefs.chatOverlayOpacity / 100f).coerceIn(0.55f, 1f)))
                            .onGloballyPositioned { moveBarCoords = it }
                            .pointerInput(areaW, areaH) {
                                var startRoot: Offset? = null
                                var startLeftPx = 0f
                                var startTopPx = 0f
                                val minLeftPx = with(density) { margin.dp.toPx() }
                                val maxLeftPx = with(density) { (areaW - widthDp - margin).coerceAtLeast(margin).dp.toPx() }
                                val minTopPx = with(density) { margin.dp.toPx() }
                                val maxTopPx = with(density) { (areaH - heightDp - bottomMargin).coerceAtLeast(margin).dp.toPx() }
                                detectDragGestures(
                                    onDragStart = { startOffset ->
                                        isDragging = true
                                        chromeTick++
                                        startLeftPx = with(density) { leftDp.dp.toPx() }
                                        startTopPx = with(density) { renderTopDp.dp.toPx() }
                                        startRoot = moveBarCoords?.localToRoot(startOffset)
                                    },
                                    onDragEnd = {
                                        leftDp = with(density) { (startLeftPx + dragTranslationX).coerceIn(minLeftPx, maxLeftPx).toDp().value }
                                        topDp = with(density) { (startTopPx + dragTranslationY).coerceIn(minTopPx, maxTopPx).toDp().value }
                                        dragTranslationX = 0f
                                        dragTranslationY = 0f
                                        isDragging = false
                                        startRoot = null
                                        saveGeometry()
                                    },
                                    onDragCancel = {
                                        dragTranslationX = 0f
                                        dragTranslationY = 0f
                                        isDragging = false
                                        startRoot = null
                                    },
                                ) { change, _ ->
                                    change.consume()
                                    val coords = moveBarCoords ?: return@detectDragGestures
                                    val origin = startRoot ?: return@detectDragGestures
                                    val curRoot = coords.localToRoot(change.position)
                                    val targetX = (startLeftPx + (curRoot.x - origin.x)).coerceIn(minLeftPx, maxLeftPx)
                                    val targetY = (startTopPx + (curRoot.y - origin.y)).coerceIn(minTopPx, maxTopPx)
                                    dragTranslationX = targetX - startLeftPx
                                    dragTranslationY = targetY - startTopPx
                                }
                            },
                    ) {
                        // Top-left resize corner handle (drag to resize, double-tap to reset)
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .size(34.dp, 30.dp)
                                .onGloballyPositioned { resizeCoords = it }
                                .pointerInput(areaW, areaH) {
                                    detectTapGestures(
                                        onDoubleTap = {
                                            chromeTick++
                                            latestOnPrefsChanged(
                                                latestPrefs.copy(
                                                    chatOverlayLeftDp = -1f,
                                                    chatOverlayTopDp = -1f,
                                                    chatOverlayWidthDp = 300f,
                                                    chatOverlayHeightDp = 360f,
                                                ),
                                            )
                                        },
                                    )
                                }
                                .pointerInput(areaW, areaH) {
                                    var lastRoot: Offset? = null
                                    detectDragGestures(
                                        onDragStart = { startOffset ->
                                            isDragging = true
                                            chromeTick++
                                            lastRoot = resizeCoords?.localToRoot(startOffset)
                                        },
                                        onDragEnd = {
                                            isDragging = false
                                            lastRoot = null
                                            saveGeometry()
                                        },
                                        onDragCancel = {
                                            isDragging = false
                                            lastRoot = null
                                            saveGeometry()
                                        },
                                    ) { change, _ ->
                                        change.consume()
                                        val coords = resizeCoords ?: return@detectDragGestures
                                        val curRoot = coords.localToRoot(change.position)
                                        val prev = lastRoot
                                        lastRoot = curRoot
                                        if (prev != null) {
                                            val dx = with(density) { (curRoot.x - prev.x).toDp().value }
                                            val dy = with(density) { (curRoot.y - prev.y).toDp().value }
                                            val rightEdge = leftDp + widthDp
                                            val bottomEdge = topDp + heightDp
                                            val newW = (widthDp - dx).coerceIn(minW, maxW)
                                            val newH = (heightDp - dy).coerceIn(minH, maxH)
                                            leftDp = (rightEdge - newW).coerceIn(margin, (areaW - newW - margin).coerceAtLeast(margin))
                                            topDp = (bottomEdge - newH).coerceIn(margin, (areaH - newH - bottomMargin).coerceAtLeast(margin))
                                            widthDp = newW
                                            heightDp = newH
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.OpenInFull,
                                contentDescription = "Resize chat overlay",
                                tint = Color.White.copy(alpha = 0.8f),
                                modifier = Modifier.size(15.dp),
                            )
                        }

                        // Centered move pill
                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .width(46.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(Color.White.copy(alpha = 0.4f)),
                        )
                    }
                }

                ChatPanel(
                    controller = chatController,
                    session = session,
                    prefs = prefs,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    overlayMode = true,
                    showComposer = chromeVisible || keyboardDp > 0f || chatController.emotePickerOpen,
                    onOverlayTap = {
                        chromeVisible = !chromeVisible
                        chromeTick++
                    },
                    onPrefsChanged = onPrefsChanged,
                )
            }

            // Bottom-right corner resize handle (shown when tapped/active, drag to resize)
            if (chromeVisible || isDragging) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .size(28.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xCC0A0A0D))
                        .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(6.dp))
                        .onGloballyPositioned { resizeBrCoords = it }
                        .pointerInput(areaW, areaH) {
                            var lastRoot: Offset? = null
                            detectDragGestures(
                                onDragStart = { startOffset ->
                                    isDragging = true
                                    chromeTick++
                                    lastRoot = resizeBrCoords?.localToRoot(startOffset)
                                },
                                onDragEnd = {
                                    isDragging = false
                                    lastRoot = null
                                    saveGeometry()
                                },
                                onDragCancel = {
                                    isDragging = false
                                    lastRoot = null
                                    saveGeometry()
                                },
                            ) { change, _ ->
                                change.consume()
                                val coords = resizeBrCoords ?: return@detectDragGestures
                                val curRoot = coords.localToRoot(change.position)
                                val prev = lastRoot
                                lastRoot = curRoot
                                if (prev != null) {
                                    val dx = with(density) { (curRoot.x - prev.x).toDp().value }
                                    val dy = with(density) { (curRoot.y - prev.y).toDp().value }
                                    val maxAllowW = (areaW - leftDp - margin).coerceAtLeast(minW).coerceAtMost(maxW)
                                    val maxAllowH = (areaH - topDp - bottomMargin).coerceAtLeast(minH).coerceAtMost(maxH)
                                    widthDp = (widthDp + dx).coerceIn(minW, maxAllowW)
                                    heightDp = (heightDp + dy).coerceIn(minH, maxAllowH)
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.OpenInFull,
                        contentDescription = "Resize chat overlay",
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickSettingsDialog(
    prefs: AppPrefs,
    overlayChat: Boolean,
    onOverlayChatChanged: (Boolean) -> Unit,
    onPrefsChanged: (AppPrefs) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceVariant,
        title = { Text("Stream Settings", color = VwColors.Text, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Chat Overlay", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = VwColors.VioletHover)
                QuickToggleRow(
                    title = "Chat overlay over video",
                    checked = overlayChat,
                    onCheckedChange = onOverlayChatChanged,
                )
                Column {
                    Text(
                        "Overlay opacity (${prefs.chatOverlayOpacity}%)",
                        fontSize = 13.sp,
                        color = VwColors.Text,
                    )
                    Slider(
                        value = prefs.chatOverlayOpacity.toFloat(),
                        onValueChange = { onPrefsChanged(prefs.copy(chatOverlayOpacity = it.toInt().coerceIn(20, 100))) },
                        valueRange = 20f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = VwColors.Violet,
                            activeTrackColor = VwColors.Violet,
                        ),
                    )
                }
                if (prefs.chatOverlayLeftDp >= 0f || prefs.chatOverlayTopDp >= 0f) {
                    OutlinedButton(
                        onClick = {
                            onPrefsChanged(
                                prefs.copy(
                                    chatOverlayLeftDp = -1f,
                                    chatOverlayTopDp = -1f,
                                    chatOverlayWidthDp = 300f,
                                    chatOverlayHeightDp = 360f,
                                ),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Reset overlay position", fontSize = 12.sp)
                    }
                }

                HorizontalDivider(color = VwColors.Border)
                Text("Chat & Layout", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = VwColors.VioletHover)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (mode in ChatLayoutMode.entries) {
                        FilterChip(
                            selected = prefs.chatLayoutMode == mode,
                            onClick = { onPrefsChanged(prefs.copy(chatLayoutMode = mode)) },
                            label = {
                                Text(
                                    when (mode) {
                                        ChatLayoutMode.AUTO -> "Auto"
                                        ChatLayoutMode.SIDE -> "Side"
                                        ChatLayoutMode.BOTTOM -> "Bottom"
                                    },
                                    fontSize = 12.sp,
                                )
                            },
                        )
                    }
                }
                QuickToggleRow(
                    title = "Chat on left side",
                    checked = prefs.chatOnLeft,
                    onCheckedChange = { onPrefsChanged(prefs.copy(chatOnLeft = it)) },
                )
                Column {
                    Text(
                        "Chat font size (${prefs.chatFontSizeSp.toInt()} sp)",
                        fontSize = 13.sp,
                        color = VwColors.Text,
                    )
                    Slider(
                        value = prefs.chatFontSizeSp,
                        onValueChange = { onPrefsChanged(prefs.copy(chatFontSizeSp = it)) },
                        valueRange = 11f..20f,
                        colors = SliderDefaults.colors(
                            thumbColor = VwColors.Violet,
                            activeTrackColor = VwColors.Violet,
                        ),
                    )
                }
                QuickToggleRow(
                    title = "Chat timestamps",
                    checked = prefs.showTimestamps,
                    onCheckedChange = { onPrefsChanged(prefs.copy(showTimestamps = it)) },
                )
                QuickToggleRow(
                    title = "Chat badges",
                    checked = prefs.showBadges,
                    onCheckedChange = { onPrefsChanged(prefs.copy(showBadges = it)) },
                )
                QuickToggleRow(
                    title = "Third-party emotes (7TV/BTTV/FFZ)",
                    checked = prefs.thirdPartyEmotes,
                    onCheckedChange = { onPrefsChanged(prefs.copy(thirdPartyEmotes = it)) },
                )

                HorizontalDivider(color = VwColors.Border)
                Text("Playback & Display", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = VwColors.VioletHover)
                QuickToggleRow(
                    title = "Low-latency mode",
                    checked = prefs.lowLatency,
                    onCheckedChange = { onPrefsChanged(prefs.copy(lowLatency = it)) },
                )
                QuickToggleRow(
                    title = "Keep screen awake",
                    checked = prefs.keepScreenOn,
                    onCheckedChange = { onPrefsChanged(prefs.copy(keepScreenOn = it)) },
                )
                QuickToggleRow(
                    title = "Show stream stats",
                    checked = prefs.showStreamStats,
                    onCheckedChange = { onPrefsChanged(prefs.copy(showStreamStats = it)) },
                )
                QuickToggleRow(
                    title = "Auto Picture-in-Picture",
                    checked = prefs.autoPip,
                    onCheckedChange = { onPrefsChanged(prefs.copy(autoPip = it)) },
                )
                QuickToggleRow(
                    title = "OLED true-black mode",
                    checked = prefs.oledMode,
                    onCheckedChange = { onPrefsChanged(prefs.copy(oledMode = it)) },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
    )
}

@Composable
private fun QuickToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            color = VwColors.Text,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = VwColors.Primary,
            ),
        )
    }
}
