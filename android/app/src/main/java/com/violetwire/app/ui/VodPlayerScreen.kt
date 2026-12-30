package com.violetwire.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.ui.PlayerView
import com.violetwire.app.core.VodDownloads
import com.violetwire.app.ui.theme.VwColors
import kotlinx.coroutines.delay

/** Plays a past broadcast with a seek bar, continuing where it was left. */
@OptIn(UnstableApi::class)
@Composable
fun VodPlayerScreen(
    playback: VodPlayback,
    keepScreenOn: Boolean,
    inPipMode: Boolean,
    isFullscreen: Boolean,
    onFullscreenChanged: (Boolean) -> Unit,
    onEnterPip: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val downloads = VodDownloads.get(context)
    val vod = playback.vod
    var error by remember(playback) { mutableStateOf<String?>(null) }
    var controlsVisible by remember { mutableStateOf(false) }
    val fullscreen by rememberUpdatedState(isFullscreen)
    val changeFullscreen by rememberUpdatedState(onFullscreenChanged)

    BackHandler(enabled = isFullscreen) { onFullscreenChanged(false) }

    val player = remember(playback) {
        val item = MediaItem.Builder()
            .setUri(playback.url)
            .setMimeType(MimeTypes.APPLICATION_M3U8)
            .build()
        val source = HlsMediaSource.Factory(
            if (playback.saved) downloads.offlineFactory else downloads.networkFactory,
        ).createMediaSource(item)
        ExoPlayer.Builder(context)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(30_000)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    true,
                )
                setMediaSource(source, downloads.savedPosition(vod.key))
                playWhenReady = true
                prepare()
            }
    }

    fun savePosition() {
        // Before the playlist loads there is no real position yet to remember.
        if (player.duration != C.TIME_UNSET) {
            downloads.savePosition(vod.key, player.currentPosition, player.duration)
        }
    }

    DisposableEffect(player, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onPlayerError(playbackError: PlaybackException) {
                error = if (playback.saved) {
                    "This download could not be played. Delete it and download it again."
                } else {
                    "Playback was interrupted. Check your connection."
                }
            }
        }
        var resumeOnStart = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    savePosition()
                    resumeOnStart = player.playWhenReady
                    player.pause()
                }
                Lifecycle.Event.ON_START -> if (resumeOnStart) {
                    resumeOnStart = false
                    player.play()
                }
                else -> {}
            }
        }
        player.addListener(listener)
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            savePosition()
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(player) {
        while (true) {
            delay(10_000)
            savePosition()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    setShowPreviousButton(false)
                    setShowNextButton(false)
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    setFullscreenButtonClickListener { changeFullscreen(!fullscreen) }
                    setControllerVisibilityListener(
                        PlayerView.ControllerVisibilityListener { visibility ->
                            controlsVisible = visibility == android.view.View.VISIBLE
                        },
                    )
                }
            },
            update = { view ->
                view.useController = !inPipMode
                if (view.player !== player) {
                    view.player = player
                    view.showController()
                }
                view.keepScreenOn = keepScreenOn
            },
            onRelease = { view -> view.player = null },
            modifier = Modifier.fillMaxSize(),
        )

        error?.let { message ->
            Column(
                modifier = Modifier.align(Alignment.Center).background(Color(0xCC000000)).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(message, color = VwColors.Text, fontSize = 14.sp)
                if (!playback.saved) {
                    Button(
                        onClick = {
                            error = null
                            player.prepare()
                            player.play()
                        },
                    ) { Text("Try again") }
                }
            }
        }

        if ((controlsVisible || error != null) && !inPipMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xE0000000), Color.Transparent)))
                    .padding(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { if (isFullscreen) onFullscreenChanged(false) else onBack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
                }
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(
                        vod.displayName,
                        color = Color.White,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        vod.title,
                        color = Color(0xFFE4E4E7),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onEnterPip) {
                    Icon(Icons.Default.PictureInPictureAlt, "Picture-in-Picture", tint = Color.White)
                }
            }
        }
    }
}
