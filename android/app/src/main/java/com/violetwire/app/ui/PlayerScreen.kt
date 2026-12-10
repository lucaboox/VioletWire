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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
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

    // Live draggable chat sizes & per-session side/bottom override
    var sideChatWidthDp by remember(prefs.sideChatWidthDp) { mutableFloatStateOf(prefs.sideChatWidthDp) }
    var portraitVideoWeight by remember { mutableFloatStateOf(0.36f) }
    var sideOverride by remember { mutableStateOf<Boolean?>(null) }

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
        // Cover screen on Fold 8 is ~475 dp; unfolded inner screen is ~932 dp.
        val isWide = maxWidth >= 560.dp || maxWidth > maxHeight
        LaunchedEffect(isWide) {
            sideOverride = null
        }
        val sideBySide = sideOverride ?: when (prefs.chatLayoutMode) {
            ChatLayoutMode.AUTO -> isWide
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

            // Custom VioletWire Live Overlay Controls
            if (controlsVisible && !inPipMode && error == null && !isOffline) {
                // Top-right fullscreen controls (Quality + Chat + Exit Fullscreen)
                if (isFullscreen) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(10.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xAA000000))
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    controlsInteractionTick++
                                    qualitySheetOpen = true
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Default.Tune, contentDescription = "Quality", tint = Color.White, modifier = Modifier.size(16.dp))
                            Text(qualityLabel, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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
                                quickSettingsOpen = true
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                Icons.Default.Settings,
                                contentDescription = "Quick settings",
                                tint = Color.White,
                            )
                        }
                    }
                }

                // Center Play / Pause button
                IconButton(
                    onClick = { togglePlayPause() },
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(Color(0x99000000)),
                ) {
                    Icon(
                        imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        contentDescription = if (isPaused) "Play and return to live" else "Pause",
                        tint = Color.White,
                        modifier = Modifier.size(32.dp),
                    )
                }

                // Minimal bottom bar: Play/Pause, Mute, LIVE pill, Fullscreen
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
                    IconButton(onClick = { togglePlayPause() }, modifier = Modifier.size(36.dp)) {
                        Icon(
                            if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = if (isPaused) "Return to live" else "Pause",
                            tint = Color.White,
                        )
                    }
                    IconButton(onClick = { toggleMute() }, modifier = Modifier.size(36.dp)) {
                        Icon(
                            if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (isMuted) "Unmute" else "Mute",
                            tint = Color.White,
                        )
                    }

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                controlsInteractionTick++
                                isPaused = false
                                exoPlayer.seekToDefaultPosition()
                                exoPlayer.playWhenReady = true
                                exoPlayer.play()
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (isPaused) VwColors.TextDim else VwColors.LiveRed),
                        )
                        Text(
                            text = if (isPaused) "PAUSED · LIVE" else "LIVE",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    Spacer(Modifier.weight(1f))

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
    } else if (isFullscreen) {
        if (chatVisible && sideBySide && !overlayChat) {
            Row(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                val chatEl: @Composable () -> Unit = {
                    ChatPanel(
                        controller = chatController,
                        session = session,
                        prefs = prefs,
                        modifier = Modifier.width(sideChatWidthDp.dp).fillMaxHeight(),
                    )
                }
                if (prefs.chatOnLeft) {
                    chatEl()
                    sideDragHandle()
                    videoBox(Modifier.weight(1f).fillMaxHeight())
                } else {
                    videoBox(Modifier.weight(1f).fillMaxHeight())
                    sideDragHandle()
                    chatEl()
                }
            }
        } else {
            videoBox(Modifier.fillMaxSize())
        }
    } else {
        Column(modifier = Modifier.fillMaxSize()) {
            // Player header bar with Quality button at top right alongside other controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = VwColors.Text)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (isOffline) Color(0xFF71717A) else VwColors.LiveRed),
                        )
                        Text(
                            displayName,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = VwColors.Text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isOffline) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color(0xFF3F3F46))
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    "OFFLINE",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFD4D4D8),
                                )
                            }
                        }
                        Text(
                            if (platform == "kick") "KICK" else "TWITCH",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (platform == "kick") VwColors.KickGreen else VwColors.TwitchPurple,
                        )
                    }
                    val subParts = buildList {
                        if (!isOffline && viewerCount != null) {
                            add("${compactCount(viewerCount!!)} viewers")
                        }
                        if (prefs.showStreamStats && relayStatus.adsSkipped > 0) {
                            add("${relayStatus.adsSkipped} ads filtered")
                        }
                    }
                    if (subParts.isNotEmpty()) {
                        Text(
                            subParts.joinToString(" · "),
                            fontSize = 11.sp,
                            color = VwColors.TextDim,
                            maxLines = 1,
                        )
                    }
                }
                // Labeled Quality button right in the top-right controls
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { qualitySheetOpen = true }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Default.Tune, contentDescription = "Quality", tint = VwColors.Text, modifier = Modifier.size(15.dp))
                    Text(qualityLabel, color = VwColors.Text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
                IconButton(
                    onClick = {
                        overlayChat = false
                        sideOverride = !sideBySide
                    },
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ViewSidebar,
                        contentDescription = "Switch side/bottom chat",
                        tint = if (sideBySide && !overlayChat) VwColors.VioletHover else VwColors.TextSecondary,
                    )
                }
                IconButton(
                    onClick = {
                        overlayChat = !overlayChat
                        if (overlayChat) chatVisible = true
                    },
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        Icons.Default.Layers,
                        contentDescription = "Toggle chat overlay",
                        tint = if (overlayChat && chatVisible) VwColors.VioletHover else VwColors.TextSecondary,
                    )
                }
                IconButton(
                    onClick = { chatVisible = !chatVisible },
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Chat,
                        contentDescription = "Toggle chat",
                        tint = if (chatVisible) VwColors.VioletHover else VwColors.TextDim,
                    )
                }
                IconButton(
                    onClick = { quickSettingsOpen = true },
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(Icons.Default.Settings, contentDescription = "Stream settings", tint = VwColors.TextSecondary)
                }
                IconButton(
                    onClick = onEnterPip,
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(Icons.Default.PictureInPictureAlt, contentDescription = "Picture-in-Picture", tint = VwColors.TextSecondary)
                }
            }

            if (overlayChat) {
                videoBox(Modifier.weight(1f).fillMaxWidth())
            } else if (sideBySide) {
                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    val chatEl: @Composable () -> Unit = {
                        if (chatVisible) {
                            ChatPanel(
                                controller = chatController,
                                session = session,
                                prefs = prefs,
                                modifier = Modifier.width(sideChatWidthDp.dp).fillMaxHeight(),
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
            } else {
                if (chatVisible) {
                    BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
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
                            )
                        }
                    }
                } else {
                    videoBox(Modifier.weight(1f).fillMaxWidth())
                }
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
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val areaW = maxWidth.value
        val areaH = maxHeight.value
        val margin = 8f
        val minW = 200f.coerceAtMost((areaW - margin * 2f).coerceAtLeast(140f))
        val maxW = 520f.coerceAtMost((areaW - margin * 2f).coerceAtLeast(minW))
        val minH = 160f.coerceAtMost((areaH - margin * 2f).coerceAtLeast(120f))
        val maxH = 800f.coerceAtMost((areaH - margin * 2f).coerceAtLeast(minH))

        var widthDp by remember(prefs.chatOverlayWidthDp, areaW) {
            mutableFloatStateOf(prefs.chatOverlayWidthDp.coerceIn(minW, maxW))
        }
        var heightDp by remember(prefs.chatOverlayHeightDp, areaH) {
            val defaultH = if (prefs.chatOverlayTopDp < 0f) (areaH - 72f).coerceIn(minH, maxH) else prefs.chatOverlayHeightDp
            mutableFloatStateOf(defaultH.coerceIn(minH, maxH))
        }
        var leftDp by remember(prefs.chatOverlayLeftDp, areaW, widthDp) {
            val initial = if (prefs.chatOverlayLeftDp < 0f) areaW - widthDp - 10f else prefs.chatOverlayLeftDp
            mutableFloatStateOf(initial.coerceIn(margin, (areaW - widthDp - margin).coerceAtLeast(margin)))
        }
        var topDp by remember(prefs.chatOverlayTopDp, areaH, heightDp) {
            val initial = if (prefs.chatOverlayTopDp < 0f) 10f else prefs.chatOverlayTopDp
            mutableFloatStateOf(initial.coerceIn(margin, (areaH - heightDp - margin).coerceAtLeast(margin)))
        }

        val saveGeometry: () -> Unit = {
            onPrefsChanged(
                prefs.copy(
                    chatOverlayLeftDp = leftDp,
                    chatOverlayTopDp = topDp,
                    chatOverlayWidthDp = widthDp,
                    chatOverlayHeightDp = heightDp,
                ),
            )
        }

        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        x = with(density) { leftDp.dp.toPx() }.roundToInt(),
                        y = with(density) { topDp.dp.toPx() }.roundToInt(),
                    )
                }
                .width(widthDp.dp)
                .height(heightDp.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(10.dp)),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top move bar + top-left corner resize handle (double-tap resets position)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                        .background(Color(0xFF0A0A0D).copy(alpha = (prefs.chatOverlayOpacity / 100f).coerceIn(0.35f, 1f)))
                        .pointerInput(areaW, areaH) {
                            detectDragGestures(
                                onDragEnd = { saveGeometry() },
                                onDragCancel = { saveGeometry() },
                            ) { change, dragAmount ->
                                change.consume()
                                val dx = with(density) { dragAmount.x.toDp().value }
                                val dy = with(density) { dragAmount.y.toDp().value }
                                leftDp = (leftDp + dx).coerceIn(margin, (areaW - widthDp - margin).coerceAtLeast(margin))
                                topDp = (topDp + dy).coerceIn(margin, (areaH - heightDp - margin).coerceAtLeast(margin))
                            }
                        },
                ) {
                    // Centered move pill
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .width(44.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = 0.35f)),
                    )
                    // Top-left resize corner handle
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .size(26.dp, 22.dp)
                            .pointerInput(areaW, areaH) {
                                detectTapGestures(
                                    onDoubleTap = {
                                        onPrefsChanged(
                                            prefs.copy(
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
                                detectDragGestures(
                                    onDragEnd = { saveGeometry() },
                                    onDragCancel = { saveGeometry() },
                                ) { change, dragAmount ->
                                    change.consume()
                                    val dx = with(density) { dragAmount.x.toDp().value }
                                    val dy = with(density) { dragAmount.y.toDp().value }
                                    val rightEdge = leftDp + widthDp
                                    val bottomEdge = topDp + heightDp
                                    val newW = (widthDp - dx).coerceIn(minW, maxW)
                                    val newH = (heightDp - dy).coerceIn(minH, maxH)
                                    leftDp = (rightEdge - newW).coerceIn(margin, (areaW - newW - margin).coerceAtLeast(margin))
                                    topDp = (bottomEdge - newH).coerceIn(margin, (areaH - newH - margin).coerceAtLeast(margin))
                                    widthDp = newW
                                    heightDp = newH
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(VwColors.VioletHover.copy(alpha = 0.75f)),
                        )
                    }
                }

                ChatPanel(
                    controller = chatController,
                    session = session,
                    prefs = prefs,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    overlayMode = true,
                )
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
