package com.violetwire.app

import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.violetwire.app.core.AndroidUpdater
import com.violetwire.app.core.AppPrefs
import com.violetwire.app.core.AppStore
import com.violetwire.app.core.AppUpdate
import com.violetwire.app.core.InstallOutcome
import com.violetwire.app.core.KickAccount
import com.violetwire.app.core.LocalKick
import com.violetwire.app.core.SavedSession
import com.violetwire.app.core.UpdateState
import com.violetwire.app.core.VioletWireCore
import com.violetwire.app.core.VodDownloads
import com.violetwire.app.ui.*
import com.violetwire.app.ui.theme.VioletWireTheme
import com.violetwire.app.ui.theme.VwColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

private data class ActiveStream(
    val platform: String,
    val login: String,
    val displayName: String,
    val roomId: String,
)

class MainActivity : ComponentActivity() {
    private var hasActiveStream = false
    private var autoPipEnabled = true
    private val inPipState = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val store = AppStore(applicationContext)

        setContent {
            var prefs by remember { mutableStateOf(store.loadPrefs()) }
            var session by remember { mutableStateOf(store.loadSession()) }
            var authReady by remember { mutableStateOf(session == null) }
            val kick = remember { KickAccount() }
            LaunchedEffect(kick) { kick.verify() }
            var tab by remember { mutableIntStateOf(0) }
            var activeStream by remember { mutableStateOf<ActiveStream?>(null) }
            var activeVod by remember { mutableStateOf<VodPlayback?>(null) }
            var isFullscreen by remember { mutableStateOf(false) }
            val inPip by inPipState
            val refreshMutex = remember { Mutex() }
            val appScope = rememberCoroutineScope()
            var updateState by remember { mutableStateOf<UpdateState>(UpdateState.Idle) }
            var updateJob by remember { mutableStateOf<Job?>(null) }

            fun checkForAppUpdates(quiet: Boolean) {
                if (updateState is UpdateState.Downloading || updateState is UpdateState.Checking) return
                updateJob?.cancel()
                if (!quiet) updateState = UpdateState.Checking
                updateJob = appScope.launch {
                    val current = AndroidUpdater.currentVersion(applicationContext)
                    val res = AndroidUpdater.checkForUpdate(current)
                    res.onSuccess { found ->
                        updateState = when {
                            found != null -> UpdateState.Available(found)
                            quiet -> updateState
                            else -> UpdateState.UpToDate
                        }
                    }.onFailure { err ->
                        if (!quiet) {
                            updateState = UpdateState.Error(err.message ?: "Could not check GitHub for updates.")
                        }
                    }
                }
            }

            fun installDownloadedApk(update: AppUpdate, file: File) {
                when (AndroidUpdater.installApk(applicationContext, file)) {
                    InstallOutcome.Launched -> updateState = UpdateState.ReadyToInstall(update, file)
                    InstallOutcome.NeedsPermission -> updateState = UpdateState.NeedsInstallPermission(update, file)
                    InstallOutcome.Failed -> updateState = UpdateState.Error("Could not launch Android installer.")
                }
            }

            fun downloadAndInstallUpdate(update: AppUpdate) {
                updateJob?.cancel()
                updateState = UpdateState.Downloading(update, 0f)
                updateJob = appScope.launch {
                    val res = AndroidUpdater.downloadApk(applicationContext, update) { progress ->
                        updateState = UpdateState.Downloading(update, progress)
                    }
                    res.onSuccess { file ->
                        installDownloadedApk(update, file)
                    }.onFailure { err ->
                        updateState = UpdateState.Error(err.message ?: "Download failed.")
                    }
                }
            }

            // Quietly check GitHub Releases once on launch
            LaunchedEffect(Unit) {
                checkForAppUpdates(quiet = true)
            }

            suspend fun refreshSessionNow(): SavedSession? = refreshMutex.withLock {
                val current = session ?: return@withLock null
                val rt = current.token.refreshToken
                if (rt.isNullOrBlank()) {
                    store.clearSession()
                    session = null
                    return@withLock null
                }
                val refreshRes = VioletWireCore.refreshToken(rt)
                // Keep saved session intact on transient network failures; only
                // sign out when Twitch explicitly rejected the refresh token.
                if (refreshRes.isFailure) {
                    return@withLock current
                }
                val refreshed = refreshRes.getOrNull()
                if (refreshed != null) {
                    val id = VioletWireCore.validateToken(refreshed.accessToken).getOrNull()
                        ?: current.identity
                    val updated = SavedSession(refreshed, id)
                    store.saveSession(updated)
                    session = updated
                    return@withLock updated
                }
                store.clearSession()
                session = null
                return@withLock null
            }

            // Toggle Android system bars for true fullscreen
            LaunchedEffect(isFullscreen, inPip) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (isFullscreen && !inPip) {
                    controller.hide(WindowInsetsCompat.Type.systemBars())
                } else {
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
            }

            // Validate or refresh saved Twitch session on launch before firing Helix calls
            LaunchedEffect(Unit) {
                val current = session
                if (current == null) {
                    authReady = true
                    return@LaunchedEffect
                }
                val nowSec = System.currentTimeMillis() / 1000L
                val needsRefresh = current.token.expiresAt > 0 && current.token.expiresAt <= nowSec + 120
                if (needsRefresh) {
                    refreshSessionNow()
                } else {
                    val validateRes = VioletWireCore.validateToken(current.token.accessToken)
                    // Only refresh if Twitch explicitly answered that the token is invalid
                    // (Result.success(null)), not on a transient network error.
                    if (validateRes.isSuccess && validateRes.getOrNull() == null) {
                        refreshSessionNow()
                    }
                }
                authReady = true
            }

            SideEffect {
                hasActiveStream = activeStream != null || activeVod != null
                autoPipEnabled = prefs.autoPip
                updatePipParams(enabled = hasActiveStream && autoPipEnabled)
            }

            BackHandler(enabled = activeStream != null && !isFullscreen) {
                activeStream = null
            }
            BackHandler(enabled = activeVod != null && !isFullscreen) {
                activeVod = null
            }

            VioletWireTheme(oledMode = prefs.oledMode) {
                val rootModifier = if (isFullscreen || inPip) {
                    Modifier.fillMaxSize()
                } else {
                    // Keeps status bar (time/battery) and nav bar clear of app content
                    Modifier.fillMaxSize().systemBarsPadding()
                }
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    CompositionLocalProvider(LocalKick provides kick) {
                    Box(modifier = rootModifier) {
                        val stream = activeStream
                        val vod = activeVod
                        if (vod != null) {
                            VodPlayerScreen(
                                playback = vod,
                                keepScreenOn = prefs.keepScreenOn,
                                inPipMode = inPip,
                                isFullscreen = isFullscreen,
                                onFullscreenChanged = { isFullscreen = it },
                                onEnterPip = { enterStreamPip() },
                                onBack = {
                                    isFullscreen = false
                                    activeVod = null
                                },
                            )
                        } else if (stream != null) {
                            PlayerScreen(
                                platform = stream.platform,
                                channel = stream.login,
                                displayName = stream.displayName,
                                roomId = stream.roomId,
                                session = session,
                                prefs = prefs,
                                inPipMode = inPip,
                                isFullscreen = isFullscreen,
                                onFullscreenChanged = { isFullscreen = it },
                                onPrefsChanged = { next ->
                                    prefs = next
                                    store.savePrefs(next)
                                },
                                onEnterPip = { enterStreamPip() },
                                onRefreshSession = { refreshSessionNow() },
                                onWatchVod = { next ->
                                    activeStream = null
                                    activeVod = next
                                },
                                onBack = {
                                    isFullscreen = false
                                    activeStream = null
                                },
                            )
                        } else {
                            val openChannel = { platform: String, login: String, name: String, roomId: String ->
                                isFullscreen = false
                                activeStream = ActiveStream(platform, login, name, roomId)
                            }
                            val tabContent: @Composable (Modifier) -> Unit = { mod ->
                                Box(mod) {
                                    when (tab) {
                                        0 -> HomeScreen(
                                            session = session,
                                            authReady = authReady,
                                            feedLayout = prefs.feedLayoutMode,
                                            onOpenChannel = openChannel,
                                            onGoToSettings = { tab = 3 },
                                            onRefreshSession = { refreshSessionNow() },
                                        )
                                        1 -> BrowseScreen(
                                            session = session,
                                            authReady = authReady,
                                            feedLayout = prefs.feedLayoutMode,
                                            onOpenChannel = openChannel,
                                            onRefreshSession = { refreshSessionNow() },
                                        )
                                        2 -> SearchScreen(
                                            session = session,
                                            feedLayout = prefs.feedLayoutMode,
                                            onOpenChannel = openChannel,
                                            onRefreshSession = { refreshSessionNow() },
                                        )
                                        4 -> DownloadsScreen(onWatch = { activeVod = it })
                                        3 -> SettingsScreen(
                                            session = session,
                                            prefs = prefs,
                                            updateState = updateState,
                                            onCheckUpdates = { checkForAppUpdates(quiet = false) },
                                            onDownloadUpdate = { downloadAndInstallUpdate(it) },
                                            onInstallUpdate = { update, file -> installDownloadedApk(update, file) },
                                            onSessionChanged = { next ->
                                                session = next
                                                if (next != null) store.saveSession(next) else store.clearSession()
                                            },
                                            onPrefsChanged = { next: AppPrefs ->
                                                prefs = next
                                                store.savePrefs(next)
                                            },
                                        )
                                    }
                                }
                            }

                            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                                val useSideRail = maxWidth >= 560.dp
                                if (useSideRail) {
                                    val rail: @Composable () -> Unit = {
                                        NavigationRail(
                                            containerColor = MaterialTheme.colorScheme.surface,
                                            modifier = Modifier.fillMaxHeight(),
                                        ) {
                                            Spacer(Modifier.weight(1f))
                                            NavigationRailItem(
                                                selected = tab == 0,
                                                onClick = { tab = 0 },
                                                icon = { Icon(Icons.Default.Home, contentDescription = "Home") },
                                                label = { Text("Home") },
                                                colors = railItemColors(),
                                            )
                                            NavigationRailItem(
                                                selected = tab == 1,
                                                onClick = { tab = 1 },
                                                icon = { Icon(Icons.Default.Explore, contentDescription = "Browse") },
                                                label = { Text("Browse") },
                                                colors = railItemColors(),
                                            )
                                            NavigationRailItem(
                                                selected = tab == 2,
                                                onClick = { tab = 2 },
                                                icon = { Icon(Icons.Default.Search, contentDescription = "Search") },
                                                label = { Text("Search") },
                                                colors = railItemColors(),
                                            )
                                            NavigationRailItem(
                                                selected = tab == 4,
                                                onClick = { tab = 4 },
                                                icon = { Icon(Icons.Default.Download, contentDescription = "Downloads") },
                                                label = { Text("Downloads", maxLines = 1) },
                                                colors = railItemColors(),
                                            )
                                            val hasUpdateBadge = updateState is UpdateState.Available ||
                                                updateState is UpdateState.ReadyToInstall ||
                                                updateState is UpdateState.NeedsInstallPermission
                                            NavigationRailItem(
                                                selected = tab == 3,
                                                onClick = { tab = 3 },
                                                icon = {
                                                    BadgedBox(
                                                        badge = {
                                                            if (hasUpdateBadge) {
                                                                Badge(containerColor = VwColors.Violet)
                                                            }
                                                        },
                                                    ) {
                                                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                                                    }
                                                },
                                                label = { Text("Settings") },
                                                colors = railItemColors(),
                                            )
                                            IconButton(
                                                onClick = {
                                                    val next = prefs.copy(navRailOnRight = !prefs.navRailOnRight)
                                                    prefs = next
                                                    store.savePrefs(next)
                                                },
                                                modifier = Modifier.padding(top = 8.dp),
                                            ) {
                                                Icon(
                                                    Icons.Default.SwapHoriz,
                                                    contentDescription = "Swap sidebar left/right",
                                                    tint = VwColors.TextSecondary,
                                                )
                                            }
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                    Row(modifier = Modifier.fillMaxSize()) {
                                        if (prefs.navRailOnRight) {
                                            tabContent(Modifier.weight(1f).fillMaxHeight())
                                            rail()
                                        } else {
                                            rail()
                                            tabContent(Modifier.weight(1f).fillMaxHeight())
                                        }
                                    }
                                } else {
                                    Scaffold(
                                        containerColor = MaterialTheme.colorScheme.background,
                                        bottomBar = {
                                            NavigationBar(
                                                containerColor = MaterialTheme.colorScheme.surface,
                                            ) {
                                                NavigationBarItem(
                                                    selected = tab == 0,
                                                    onClick = { tab = 0 },
                                                    icon = { Icon(Icons.Default.Home, contentDescription = "Home") },
                                                    label = { Text("Home") },
                                                    colors = navItemColors(),
                                                )
                                                NavigationBarItem(
                                                    selected = tab == 1,
                                                    onClick = { tab = 1 },
                                                    icon = { Icon(Icons.Default.Explore, contentDescription = "Browse") },
                                                    label = { Text("Browse") },
                                                    colors = navItemColors(),
                                                )
                                                NavigationBarItem(
                                                    selected = tab == 2,
                                                    onClick = { tab = 2 },
                                                    icon = { Icon(Icons.Default.Search, contentDescription = "Search") },
                                                    label = { Text("Search") },
                                                    colors = navItemColors(),
                                                )
                                                NavigationBarItem(
                                                    selected = tab == 4,
                                                    onClick = { tab = 4 },
                                                    icon = { Icon(Icons.Default.Download, contentDescription = "Downloads") },
                                                    label = { Text("Downloads", maxLines = 1) },
                                                    colors = navItemColors(),
                                                )
                                                val hasUpdateBadge = updateState is UpdateState.Available ||
                                                    updateState is UpdateState.ReadyToInstall ||
                                                    updateState is UpdateState.NeedsInstallPermission
                                                NavigationBarItem(
                                                    selected = tab == 3,
                                                    onClick = { tab = 3 },
                                                    icon = {
                                                        BadgedBox(
                                                            badge = {
                                                                if (hasUpdateBadge) {
                                                                    Badge(containerColor = VwColors.Violet)
                                                                }
                                                            },
                                                        ) {
                                                            Icon(Icons.Default.Settings, contentDescription = "Settings")
                                                        }
                                                    },
                                                    label = { Text("Settings") },
                                                    colors = navItemColors(),
                                                )
                                            }
                                        },
                                    ) { padding ->
                                        tabContent(Modifier.fillMaxSize().padding(padding))
                                    }
                                }
                            }
                        }
                    }
                    }
                }
            }
        }
    }

    private fun buildPipParams(autoEnter: Boolean): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun updatePipParams(enabled: Boolean) {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { setPictureInPictureParams(buildPipParams(autoEnter = enabled)) }
        }
    }

    private fun enterStreamPip() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        runCatching {
            enterPictureInPictureMode(buildPipParams(autoEnter = autoPipEnabled))
        }
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch { VodDownloads.get(this@MainActivity).resumeUnfinished() }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && hasActiveStream && autoPipEnabled) {
            enterStreamPip()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPipState.value = isInPictureInPictureMode
    }
}

@Composable
private fun navItemColors() = NavigationBarItemDefaults.colors(
    selectedIconColor = VwColors.VioletHover,
    selectedTextColor = VwColors.VioletHover,
    indicatorColor = VwColors.Primary.copy(alpha = 0.22f),
    unselectedIconColor = VwColors.TextDim,
    unselectedTextColor = VwColors.TextDim,
)

@Composable
private fun railItemColors() = NavigationRailItemDefaults.colors(
    selectedIconColor = VwColors.VioletHover,
    selectedTextColor = VwColors.VioletHover,
    indicatorColor = VwColors.Primary.copy(alpha = 0.22f),
    unselectedIconColor = VwColors.TextDim,
    unselectedTextColor = VwColors.TextDim,
)
