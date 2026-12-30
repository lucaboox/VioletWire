package com.violetwire.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.violetwire.app.R
import com.violetwire.app.core.*
import com.violetwire.app.ui.theme.VwColors
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val QUALITY_OPTIONS = listOf(
    "best" to "Auto",
    "1080p60" to "1080p60",
    "1080p" to "1080p",
    "720p60" to "720p60",
    "720p" to "720p",
    "480p" to "480p",
    "360p" to "360p",
    "audio_only" to "Audio",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    session: SavedSession?,
    prefs: AppPrefs,
    updateState: UpdateState,
    onCheckUpdates: () -> Unit,
    onDownloadUpdate: (AppUpdate) -> Unit,
    onInstallUpdate: (AppUpdate, File) -> Unit,
    onSessionChanged: (SavedSession?) -> Unit,
    onPrefsChanged: (AppPrefs) -> Unit,
) {
    val context = LocalContext.current
    val kick = LocalKick.current
    var showKickLogin by remember { mutableStateOf(false) }
    if (showKickLogin) KickSignIn { showKickLogin = false }
    val website = LocalTwitchWebsite.current
    var showTwitchLink by remember { mutableStateOf(false) }
    if (showTwitchLink) TwitchWebsiteSignIn { showTwitchLink = false }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var deviceCode by remember { mutableStateOf<DeviceCode?>(null) }
    var authStatus by remember { mutableStateOf<String?>(null) }

    val appVersion = remember(context) {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty().ifEmpty { "0.3.4" }
    }

    val cardBg = if (prefs.oledMode) Color(0xFF0A0A0D) else Color(0xFF121216)
    val recessedBg = if (prefs.oledMode) Color(0xFF050507) else Color(0xFF0B0B0F)
    val borderCol = if (prefs.oledMode) Color(0xFF1D1D24) else Color(0xFF23232B)
    val pillBg = Color(0xFF1E1E26)

    LaunchedEffect(deviceCode?.deviceCode) {
        val dc = deviceCode ?: return@LaunchedEffect
        var intervalMs = (dc.interval.coerceAtLeast(3)) * 1000L
        val deadlineMs = System.currentTimeMillis() + dc.expiresIn.coerceAtLeast(60) * 1000L
        while (System.currentTimeMillis() < deadlineMs) {
            delay(intervalMs)
            val res = VioletWireCore.pollDeviceFlow(dc.deviceCode)
            res.onSuccess { poll ->
                when (poll.status) {
                    "approved" -> {
                        if (poll.token != null && poll.identity != null) {
                            onSessionChanged(SavedSession(poll.token, poll.identity))
                            deviceCode = null
                            authStatus = "Signed in as ${poll.identity.login}."
                            return@LaunchedEffect
                        }
                    }
                    "slow_down" -> intervalMs += 2000L
                }
            }.onFailure { err ->
                val msg = err.message.orEmpty()
                // Retry transient background network drops while the user is in the browser.
                if (msg.contains("reach Twitch", ignoreCase = true) ||
                    msg.contains("timeout", ignoreCase = true)
                ) {
                    intervalMs = (intervalMs + 1000L).coerceAtMost(10_000L)
                } else {
                    authStatus = msg
                    deviceCode = null
                    return@LaunchedEffect
                }
            }
        }
        authStatus = "Sign-in code expired. Try again."
        deviceCode = null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(
                "Settings",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = VwColors.Text,
            )

            // 1. Account
            SettingsSection(
                title = "Account",
                icon = Icons.Default.Person,
                cardBg = cardBg,
                borderCol = borderCol,
            ) {
                if (session != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(VwColors.Primary.copy(alpha = 0.18f))
                                .border(1.dp, VwColors.Primary.copy(alpha = 0.4f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_twitch),
                                contentDescription = null,
                                tint = Color.Unspecified,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                session.identity.login,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = VwColors.Text,
                            )
                            Text(
                                "Connected to Twitch",
                                fontSize = 12.sp,
                                color = VwColors.TextDim,
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                val tokenToRevoke = session.token.accessToken
                                onSessionChanged(null)
                                authStatus = "Signed out."
                                scope.launch {
                                    withContext(NonCancellable) {
                                        VioletWireCore.revokeToken(tokenToRevoke)
                                    }
                                }
                            },
                            border = BorderStroke(1.dp, borderCol),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text("Sign out", fontSize = 12.5.sp, color = VwColors.TextSecondary)
                        }
                    }
                } else if (deviceCode != null) {
                    val dc = deviceCode!!
                    Text(
                        "Enter this code on twitch.tv/activate:",
                        fontSize = 13.sp,
                        color = VwColors.TextSecondary,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(recessedBg)
                            .border(1.dp, borderCol, RoundedCornerShape(10.dp))
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            dc.userCode,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 3.sp,
                            color = VwColors.VioletHover,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                clipboard.setText(AnnotatedString(dc.userCode))
                                val uri = Uri.parse(dc.verificationUri)
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                                }.onFailure {
                                    authStatus = "Code copied. Open ${dc.verificationUri} in your browser."
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = VwColors.Primary),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Copy & Open Twitch", fontSize = 13.sp)
                        }
                        OutlinedButton(
                            onClick = { deviceCode = null },
                            border = BorderStroke(1.dp, borderCol),
                        ) {
                            Text("Cancel", fontSize = 13.sp, color = VwColors.TextSecondary)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(pillBg),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_twitch),
                                contentDescription = null,
                                tint = Color.Unspecified,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Twitch Account",
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = VwColors.Text,
                            )
                            Text(
                                "Sign in for followed channels, chat, and sub emotes.",
                                fontSize = 12.sp,
                                color = VwColors.TextDim,
                            )
                        }
                    }
                    Button(
                        onClick = {
                            scope.launch {
                                authStatus = null
                                VioletWireCore.startDeviceFlow()
                                    .onSuccess { deviceCode = it }
                                    .onFailure { authStatus = it.message }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = VwColors.Primary),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Sign in with Twitch", fontWeight = FontWeight.SemiBold)
                    }
                }
                authStatus?.let {
                    Text(it, fontSize = 12.sp, color = VwColors.TextDim)
                }
            }

            SettingsSection("Kick account", Icons.Default.Person, cardBg, borderCol) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painterResource(R.drawable.ic_kick), null, Modifier.size(24.dp), tint = Color.Unspecified)
                    Text(kick.name?.let { "Signed in as $it" } ?: "Sign in for followed channels and Kick chat.",
                        fontSize = 14.sp, color = VwColors.Text)
                }
                kick.notice?.let { Text(it, color = VwColors.TextDim, fontSize = 12.sp) }
                Button(
                    onClick = {
                        if (kick.name == null) showKickLogin = true
                        else scope.launch { kick.signOut() }
                    },
                    enabled = !kick.checking,
                    colors = ButtonDefaults.buttonColors(containerColor = VwColors.KickGreen, contentColor = Color.Black),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(when {
                        kick.checking -> "Checking Kick…"
                        kick.name != null -> "Sign out of Kick"
                        else -> "Sign in with Kick"
                    }, fontWeight = FontWeight.SemiBold)
                }
            }

            SettingsSection("Twitch channel points", Icons.Default.AutoAwesome, cardBg, borderCol) {
                SettingSwitch(
                    title = "Channel points",
                    subtitle = "See your balance and redeem rewards from chat. While a stream plays, VioletWire tells Twitch you are watching so you earn points.",
                    warning = "Twitch does not officially support this in other apps and could act against your account.",
                    checked = prefs.channelPoints,
                    onCheckedChange = { onPrefsChanged(prefs.copy(channelPoints = it)) },
                )
                if (prefs.channelPoints || website.session != null) {
                    HorizontalDivider(color = borderCol)
                    val linked = website.session
                    Text(
                        when {
                            linked != null -> linked.login?.let { "Website session linked as $it." } ?: "Website session linked."
                            website.expired -> "Twitch signed the website session out. Link it again."
                            else -> "Channel points need a second sign-in, on twitch.tv itself. VioletWire never sees your password."
                        },
                        fontSize = 12.sp,
                        color = VwColors.TextDim,
                    )
                    OutlinedButton(
                        onClick = { if (linked != null) website.unlink() else showTwitchLink = true },
                        border = BorderStroke(1.dp, borderCol),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (linked != null) "Unlink Twitch website" else "Link Twitch website", color = VwColors.TextSecondary)
                    }
                }
                if (prefs.channelPoints) {
                    HorizontalDivider(color = borderCol)
                    SettingSwitch(
                        title = "Claim bonus points automatically",
                        subtitle = "Claims the bonus while a stream plays.",
                        warning = "Twitch checks these claims for bots, and VioletWire gets past that by saying it is Twitch's Android app. This breaks Twitch's rules and could get your account banned.",
                        checked = prefs.channelPointsAutoClaim,
                        onCheckedChange = { onPrefsChanged(prefs.copy(channelPointsAutoClaim = it)) },
                    )
                }
            }

            // 2. Playback
            SettingsSection(
                title = "Playback",
                icon = Icons.Default.PlayCircle,
                cardBg = cardBg,
                borderCol = borderCol,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Default stream quality",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = VwColors.Text,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for ((value, label) in QUALITY_OPTIONS) {
                            val selected = prefs.defaultQuality == value
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) VwColors.Primary else recessedBg)
                                    .border(
                                        1.dp,
                                        if (selected) VwColors.VioletHover.copy(alpha = 0.5f) else borderCol,
                                        RoundedCornerShape(8.dp),
                                    )
                                    .clickable { onPrefsChanged(prefs.copy(defaultQuality = value)) }
                                    .padding(horizontal = 11.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    label,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) Color.White else VwColors.TextSecondary,
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = borderCol)
                SettingSwitch(
                    title = "Low-latency mode",
                    subtitle = "Stay closer to live using HLS prefetch segments.",
                    checked = prefs.lowLatency,
                    onCheckedChange = { onPrefsChanged(prefs.copy(lowLatency = it)) },
                )
                HorizontalDivider(color = borderCol)
                SettingSwitch(
                    title = "Auto Picture-in-Picture",
                    subtitle = "Shrink the stream into PiP when leaving the app.",
                    checked = prefs.autoPip,
                    onCheckedChange = { onPrefsChanged(prefs.copy(autoPip = it)) },
                )
                HorizontalDivider(color = borderCol)
                SettingSwitch(
                    title = "Keep screen awake",
                    subtitle = "Prevent the display from sleeping while watching.",
                    checked = prefs.keepScreenOn,
                    onCheckedChange = { onPrefsChanged(prefs.copy(keepScreenOn = it)) },
                )
            }

            // 3. Chat
            SettingsSection(
                title = "Chat",
                icon = Icons.AutoMirrored.Filled.Chat,
                cardBg = cardBg,
                borderCol = borderCol,
            ) {
                SettingSlider(
                    title = "Chat font size",
                    valueText = "${prefs.chatFontSizeSp.toInt()} sp",
                    value = prefs.chatFontSizeSp,
                    valueRange = 11f..20f,
                    pillBg = pillBg,
                    onValueChange = { onPrefsChanged(prefs.copy(chatFontSizeSp = it)) },
                )
                HorizontalDivider(color = borderCol)
                SettingSwitch(
                    title = "Chat timestamps",
                    subtitle = "Show the sent time beside each message.",
                    checked = prefs.showTimestamps,
                    onCheckedChange = { onPrefsChanged(prefs.copy(showTimestamps = it)) },
                )
                HorizontalDivider(color = borderCol)
                SettingSwitch(
                    title = "Chat badges",
                    subtitle = "Show subscriber, moderator, and VIP badges.",
                    checked = prefs.showBadges,
                    onCheckedChange = { onPrefsChanged(prefs.copy(showBadges = it)) },
                )
                HorizontalDivider(color = borderCol)
                SettingSwitch(
                    title = "Third-party emotes",
                    subtitle = "Load 7TV, BetterTTV, and FrankerFaceZ emotes.",
                    checked = prefs.thirdPartyEmotes,
                    onCheckedChange = { onPrefsChanged(prefs.copy(thirdPartyEmotes = it)) },
                )
            }

            // 4. Fold & Overlay Layout
            SettingsSection(
                title = "Fold & Overlay Layout",
                icon = Icons.Default.Layers,
                cardBg = cardBg,
                borderCol = borderCol,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Chat placement",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = VwColors.Text,
                    )
                    SegmentedSelector(
                        options = ChatLayoutMode.entries.map { mode ->
                            mode to when (mode) {
                                ChatLayoutMode.AUTO -> "Auto"
                                ChatLayoutMode.SIDE -> "Side"
                                ChatLayoutMode.BOTTOM -> "Bottom"
                            }
                        },
                        selected = prefs.chatLayoutMode,
                        trackBg = recessedBg,
                        borderCol = borderCol,
                        onSelect = { onPrefsChanged(prefs.copy(chatLayoutMode = it)) },
                    )
                    Text(
                        text = when (prefs.chatLayoutMode) {
                            ChatLayoutMode.AUTO -> "Bottom in portrait, beside the stream in landscape."
                            ChatLayoutMode.SIDE -> "Always keep chat beside the video."
                            ChatLayoutMode.BOTTOM -> "Always keep chat below the video."
                        },
                        fontSize = 12.sp,
                        color = VwColors.TextDim,
                    )
                }
                HorizontalDivider(color = borderCol)
                SettingSwitch(
                    title = "Chat on left side",
                    subtitle = "Place side-by-side chat on the left instead of the right.",
                    checked = prefs.chatOnLeft,
                    onCheckedChange = { onPrefsChanged(prefs.copy(chatOnLeft = it)) },
                )
                HorizontalDivider(color = borderCol)
                SettingSlider(
                    title = "Side chat width",
                    valueText = "${prefs.sideChatWidthDp.toInt()} dp",
                    value = prefs.sideChatWidthDp,
                    valueRange = 240f..440f,
                    pillBg = pillBg,
                    onValueChange = { onPrefsChanged(prefs.copy(sideChatWidthDp = it)) },
                )
                HorizontalDivider(color = borderCol)
                SettingSlider(
                    title = "Chat overlay opacity",
                    valueText = "${prefs.chatOverlayOpacity}%",
                    value = prefs.chatOverlayOpacity.toFloat(),
                    valueRange = 20f..100f,
                    pillBg = pillBg,
                    onValueChange = {
                        onPrefsChanged(prefs.copy(chatOverlayOpacity = it.toInt().coerceIn(20, 100)))
                    },
                )
                if (prefs.chatOverlayLeftDp >= 0f || prefs.chatOverlayTopDp >= 0f) {
                    HorizontalDivider(color = borderCol)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(pillBg)
                            .clickable {
                                onPrefsChanged(
                                    prefs.copy(
                                        chatOverlayLeftDp = -1f,
                                        chatOverlayTopDp = -1f,
                                        chatOverlayWidthDp = 300f,
                                        chatOverlayHeightDp = 360f,
                                    ),
                                )
                            }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Reset chat overlay position & size",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = VwColors.TextSecondary,
                        )
                    }
                }
            }

            // 5. Appearance
            SettingsSection(
                title = "Appearance",
                icon = Icons.Default.Palette,
                cardBg = cardBg,
                borderCol = borderCol,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Stream & category cards",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = VwColors.Text,
                    )
                    SegmentedSelector(
                        options = FeedLayoutMode.entries.map { it to it.label },
                        selected = prefs.feedLayoutMode,
                        trackBg = recessedBg,
                        borderCol = borderCol,
                        onSelect = { onPrefsChanged(prefs.copy(feedLayoutMode = it)) },
                    )
                    Text(
                        text = if (prefs.feedLayoutMode == FeedLayoutMode.LARGE) {
                            "Large thumbnails with desktop-style cards across Home, Browse, and Search."
                        } else {
                            "Compact horizontal rows across Home, Browse, and Search."
                        },
                        fontSize = 12.sp,
                        color = VwColors.TextDim,
                    )
                }
                HorizontalDivider(color = borderCol)
                SettingSwitch(
                    title = "OLED true-black mode",
                    subtitle = "Use pure #000000 backgrounds across VioletWire.",
                    checked = prefs.oledMode,
                    onCheckedChange = { onPrefsChanged(prefs.copy(oledMode = it)) },
                )
            }

            // 6. About
            SettingsSection(
                title = "About",
                icon = Icons.Default.Info,
                cardBg = cardBg,
                borderCol = borderCol,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "VioletWire Android",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.5.sp,
                        color = VwColors.Text,
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(pillBg)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            "v$appVersion",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = VwColors.TextSecondary,
                        )
                    }
                }
                Text(
                    "Shared Rust core for Twitch & Kick stream resolution, ad-filtering HLS relay, and live chat + Media3 ExoPlayer.",
                    fontSize = 12.sp,
                    color = VwColors.TextDim,
                )
                HorizontalDivider(color = borderCol)
                // GitHub Releases self-updater
                when (val st = updateState) {
                    UpdateState.Idle -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                Text("App updates", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = VwColors.Text)
                                Text("Checks GitHub Releases for newer APKs.", fontSize = 12.sp, color = VwColors.TextDim)
                            }
                            OutlinedButton(
                                onClick = onCheckUpdates,
                                border = BorderStroke(1.dp, borderCol),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Text("Check", fontSize = 12.5.sp, color = VwColors.TextSecondary)
                            }
                        }
                    }
                    UpdateState.Checking -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = VwColors.Violet,
                            )
                            Text("Checking GitHub Releases…", fontSize = 13.sp, color = VwColors.TextSecondary)
                        }
                    }
                    UpdateState.UpToDate -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                Text("Up to date", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = VwColors.Text)
                                Text("You're running the newest Android build.", fontSize = 12.sp, color = VwColors.TextDim)
                            }
                            OutlinedButton(
                                onClick = onCheckUpdates,
                                border = BorderStroke(1.dp, borderCol),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Text("Check again", fontSize = 12.5.sp, color = VwColors.TextSecondary)
                            }
                        }
                    }
                    is UpdateState.Available -> {
                        val sizeMb = if (st.update.sizeBytes > 0) {
                            String.format(" · %.1f MB", st.update.sizeBytes / (1024.0 * 1024.0))
                        } else {
                            ""
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Update available: v${st.update.version}$sizeMb",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = VwColors.VioletHover,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { onDownloadUpdate(st.update) },
                                    colors = ButtonDefaults.buttonColors(containerColor = VwColors.Primary),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("Download & Install", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(st.update.releaseUrl)))
                                        }
                                    },
                                    border = BorderStroke(1.dp, borderCol),
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text("Notes", fontSize = 13.sp, color = VwColors.TextSecondary)
                                }
                            }
                        }
                    }
                    is UpdateState.Downloading -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    "Downloading v${st.update.version}…",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = VwColors.Text,
                                )
                                Text(
                                    "${(st.progress * 100).toInt()}%",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = VwColors.VioletHover,
                                )
                            }
                            LinearProgressIndicator(
                                progress = { st.progress },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                color = VwColors.Primary,
                                trackColor = recessedBg,
                            )
                        }
                    }
                    is UpdateState.ReadyToInstall -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "v${st.update.version} downloaded and ready to install.",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = VwColors.Text,
                            )
                            Button(
                                onClick = { onInstallUpdate(st.update, st.apkFile) },
                                colors = ButtonDefaults.buttonColors(containerColor = VwColors.Primary),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Install v${st.update.version}", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    is UpdateState.NeedsInstallPermission -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Allow installs from VioletWire in Android settings, then tap Install.",
                                fontSize = 12.5.sp,
                                color = VwColors.TextSecondary,
                            )
                            Button(
                                onClick = { onInstallUpdate(st.update, st.apkFile) },
                                colors = ButtonDefaults.buttonColors(containerColor = VwColors.Primary),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Install v${st.update.version}", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    is UpdateState.Error -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                Text("Update check failed", fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = Color(0xFFF87171))
                                Text(st.message, fontSize = 12.sp, color = VwColors.TextDim)
                            }
                            OutlinedButton(
                                onClick = onCheckUpdates,
                                border = BorderStroke(1.dp, borderCol),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Text("Try again", fontSize = 12.5.sp, color = VwColors.TextSecondary)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    icon: ImageVector,
    cardBg: Color,
    borderCol: Color,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = VwColors.TextDim,
                modifier = Modifier.size(15.dp),
            )
            Text(
                title.uppercase(),
                fontWeight = FontWeight.Bold,
                fontSize = 11.5.sp,
                letterSpacing = 0.8.sp,
                color = VwColors.TextDim,
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = cardBg,
            tonalElevation = 0.dp,
            border = BorderStroke(1.dp, borderCol),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun <T> SegmentedSelector(
    options: List<Pair<T, String>>,
    selected: T,
    trackBg: Color,
    borderCol: Color,
    onSelect: (T) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(trackBg)
            .border(1.dp, borderCol, RoundedCornerShape(10.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for ((value, label) in options) {
            val active = value == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (active) VwColors.Primary else Color.Transparent)
                    .clickable { onSelect(value) }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontSize = 12.5.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active) Color.White else VwColors.TextDim,
                )
            }
        }
    }
}

@Composable
private fun SettingSlider(
    title: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    pillBg: Color,
    onValueChange: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = VwColors.Text)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(pillBg)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    valueText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = VwColors.TextSecondary,
                )
            }
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = VwColors.Primary,
                inactiveTrackColor = Color(0xFF2D2D36),
            ),
        )
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    warning: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = VwColors.Text)
            Text(subtitle, fontSize = 12.sp, color = VwColors.TextDim)
            warning?.let { Text(it, Modifier.padding(top = 4.dp), fontSize = 12.sp, color = VwColors.Danger) }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = VwColors.Primary,
                uncheckedThumbColor = Color(0xFFA1A1AA),
                uncheckedTrackColor = Color(0xFF27272E),
                uncheckedBorderColor = Color(0xFF3F3F46),
            ),
        )
    }
}
