package com.violetwire.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.violetwire.app.core.*
import com.violetwire.app.ui.theme.VwColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val QUALITY_OPTIONS = listOf(
    "best" to "Auto (Best)",
    "1080p60" to "1080p60",
    "1080p" to "1080p",
    "720p60" to "720p60",
    "720p" to "720p",
    "480p" to "480p",
    "360p" to "360p",
    "audio_only" to "Audio only",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    session: SavedSession?,
    prefs: AppPrefs,
    onSessionChanged: (SavedSession?) -> Unit,
    onPrefsChanged: (AppPrefs) -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var deviceCode by remember { mutableStateOf<DeviceCode?>(null) }
    var authStatus by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(deviceCode?.deviceCode) {
        val dc = deviceCode ?: return@LaunchedEffect
        var intervalMs = (dc.interval.coerceAtLeast(3)) * 1000L
        while (true) {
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
                authStatus = err.message
                deviceCode = null
                return@LaunchedEffect
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Settings", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = VwColors.Text)

        // 1. Account
        SettingsCard("Account") {
            if (session != null) {
                Text(
                    "Signed in to Twitch as ${session.identity.login}",
                    color = VwColors.TwitchPurple,
                    fontWeight = FontWeight.SemiBold,
                )
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            VioletWireCore.revokeToken(session.token.accessToken)
                            onSessionChanged(null)
                            authStatus = "Signed out."
                        }
                    },
                ) {
                    Text("Sign out")
                }
            } else if (deviceCode != null) {
                val dc = deviceCode!!
                Text("Enter this code on Twitch:", fontSize = 13.sp, color = VwColors.TextSecondary)
                Text(
                    dc.userCode,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = VwColors.VioletHover,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            clipboard.setText(AnnotatedString(dc.userCode))
                            val uri = Uri.parse(dc.verificationUri)
                            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = VwColors.Primary),
                    ) {
                        Text("Copy & Open Twitch")
                    }
                    OutlinedButton(onClick = { deviceCode = null }) {
                        Text("Cancel")
                    }
                }
            } else {
                Text(
                    "Official Twitch Device Code OAuth. No passwords or browser cookies.",
                    fontSize = 12.sp,
                    color = VwColors.TextDim,
                )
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
                ) {
                    Text("Sign in with Twitch")
                }
            }
            authStatus?.let {
                Text(it, fontSize = 12.sp, color = VwColors.TextDim)
            }
        }

        // 2. Playback
        SettingsCard("Playback") {
            Text("Default stream quality", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = VwColors.Text)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for ((value, label) in QUALITY_OPTIONS) {
                    FilterChip(
                        selected = prefs.defaultQuality == value,
                        onClick = { onPrefsChanged(prefs.copy(defaultQuality = value)) },
                        label = { Text(label, fontSize = 12.sp) },
                    )
                }
            }
            SettingSwitch(
                title = "Low latency mode",
                subtitle = "Stay closer to live with HLS prefetch segments.",
                checked = prefs.lowLatency,
                onCheckedChange = { onPrefsChanged(prefs.copy(lowLatency = it)) },
            )
            SettingSwitch(
                title = "Auto Picture-in-Picture",
                subtitle = "Shrink the stream into PiP when leaving the app.",
                checked = prefs.autoPip,
                onCheckedChange = { onPrefsChanged(prefs.copy(autoPip = it)) },
            )
            SettingSwitch(
                title = "Keep screen awake",
                subtitle = "Prevent the display from sleeping while watching.",
                checked = prefs.keepScreenOn,
                onCheckedChange = { onPrefsChanged(prefs.copy(keepScreenOn = it)) },
            )
            SettingSwitch(
                title = "Show stream stats badge",
                subtitle = "Show resolution and filtered ad count in the player header.",
                checked = prefs.showStreamStats,
                onCheckedChange = { onPrefsChanged(prefs.copy(showStreamStats = it)) },
            )
        }

        // 3. Chat & Foldable Layout
        SettingsCard("Chat & Fold Layout") {
            Text("Chat layout", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = VwColors.Text)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (mode in ChatLayoutMode.entries) {
                    FilterChip(
                        selected = prefs.chatLayoutMode == mode,
                        onClick = { onPrefsChanged(prefs.copy(chatLayoutMode = mode)) },
                        label = { Text(mode.label, fontSize = 12.sp) },
                    )
                }
            }
            SettingSwitch(
                title = "Chat on left side",
                subtitle = "When showing chat beside video (unfolded or landscape), place it on the left.",
                checked = prefs.chatOnLeft,
                onCheckedChange = { onPrefsChanged(prefs.copy(chatOnLeft = it)) },
            )
            Column {
                Text(
                    "Side chat width (${prefs.sideChatWidthDp.toInt()} dp)",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = VwColors.Text,
                )
                Slider(
                    value = prefs.sideChatWidthDp,
                    onValueChange = { onPrefsChanged(prefs.copy(sideChatWidthDp = it)) },
                    valueRange = 240f..440f,
                    colors = SliderDefaults.colors(
                        thumbColor = VwColors.Violet,
                        activeTrackColor = VwColors.Violet,
                    ),
                )
            }
            Column {
                Text(
                    "Chat font size (${prefs.chatFontSizeSp.toInt()} sp)",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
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
            SettingSwitch(
                title = "Chat timestamps",
                subtitle = "Show the sent time beside each message.",
                checked = prefs.showTimestamps,
                onCheckedChange = { onPrefsChanged(prefs.copy(showTimestamps = it)) },
            )
            SettingSwitch(
                title = "Chat badges",
                subtitle = "Show subscriber, moderator, and VIP badges.",
                checked = prefs.showBadges,
                onCheckedChange = { onPrefsChanged(prefs.copy(showBadges = it)) },
            )
            SettingSwitch(
                title = "Third-party emotes",
                subtitle = "Load 7TV, BetterTTV, and FrankerFaceZ emotes in chat.",
                checked = prefs.thirdPartyEmotes,
                onCheckedChange = { onPrefsChanged(prefs.copy(thirdPartyEmotes = it)) },
            )
            Column {
                Text(
                    "Chat overlay opacity (${prefs.chatOverlayOpacity}%)",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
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
                ) {
                    Text("Reset chat overlay position")
                }
            }
        }

        // 4. Appearance
        SettingsCard("Appearance") {
            Text("Stream & category layout", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = VwColors.Text)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (mode in FeedLayoutMode.entries) {
                    FilterChip(
                        selected = prefs.feedLayoutMode == mode,
                        onClick = { onPrefsChanged(prefs.copy(feedLayoutMode = mode)) },
                        label = { Text(mode.label, fontSize = 12.sp) },
                    )
                }
            }
            Text(
                text = if (prefs.feedLayoutMode == FeedLayoutMode.LARGE) {
                    "Large thumbnails with desktop-style cards across Home, Browse, and Search."
                } else {
                    "Compact horizontal rows across Home, Browse, and Search."
                },
                fontSize = 12.sp,
                color = VwColors.TextDim,
            )
            SettingSwitch(
                title = "OLED true-black mode",
                subtitle = "Use #000000 backgrounds across VioletWire.",
                checked = prefs.oledMode,
                onCheckedChange = { onPrefsChanged(prefs.copy(oledMode = it)) },
            )
        }

        // 5. About
        SettingsCard("About") {
            Text("VioletWire Android 0.3.4-alpha.29", fontWeight = FontWeight.SemiBold, color = VwColors.Text)
            Text(
                "Shared Rust core (violetwire-core) for Twitch/Kick resolution, ad-filtering HLS relay, and live IRC/Pusher chat + Media3 ExoPlayer.",
                fontSize = 12.sp,
                color = VwColors.TextDim,
            )
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = VwColors.Text)
            content()
        }
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = VwColors.Text)
            Text(subtitle, fontSize = 12.sp, color = VwColors.TextDim)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = VwColors.Violet),
        )
    }
}
