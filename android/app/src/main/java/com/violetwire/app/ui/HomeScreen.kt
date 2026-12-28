package com.violetwire.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.violetwire.app.R
import com.violetwire.app.core.ChannelItem
import com.violetwire.app.core.LocalKick
import com.violetwire.app.core.kickPreview
import androidx.compose.ui.platform.LocalContext
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import com.violetwire.app.core.FeedLayoutMode
import com.violetwire.app.core.SavedSession
import com.violetwire.app.core.VioletWireCore
import com.violetwire.app.ui.theme.VwColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

private enum class PlatformFilter { BOTH, TWITCH, KICK }

@Composable
fun HomeScreen(
    session: SavedSession?,
    authReady: Boolean,
    feedLayout: FeedLayoutMode,
    onOpenChannel: (platform: String, login: String, displayName: String, roomId: String) -> Unit,
    onGoToSettings: () -> Unit,
    onRefreshSession: suspend () -> SavedSession?,
) {
    val isWide = LocalConfiguration.current.screenWidthDp >= 560
    val kick = LocalKick.current
    var filter by remember { mutableStateOf(PlatformFilter.BOTH) }
    var channels by remember { mutableStateOf<List<ChannelItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var refreshJob by remember { mutableStateOf<Job?>(null) }

    fun refresh() {
        val s = session ?: return
        refreshJob?.cancel()
        refreshJob = scope.launch {
            loading = true
            error = null
            val first = VioletWireCore.followedLive(s.token.accessToken, s.identity.userId)
            first.onSuccess { channels = it }
                .onFailure { err ->
                    val msg = err.message.orEmpty()
                    if (msg.contains("unauthorized", ignoreCase = true) || msg.contains("401")) {
                        val renewed = onRefreshSession()
                        if (renewed != null && renewed.token.accessToken != s.token.accessToken) {
                            VioletWireCore.followedLive(renewed.token.accessToken, renewed.identity.userId)
                                .onSuccess { channels = it }
                                .onFailure { error = it.message }
                        } else if (renewed == null) {
                            error = "Session expired. Please sign in again in Settings."
                        } else {
                            error = msg.ifEmpty { "Could not reach Twitch." }
                        }
                    } else {
                        error = msg.ifEmpty { "Could not load followed channels." }
                    }
                }
            loading = false
        }
    }

    LaunchedEffect(kick.name) {
        while (kick.name != null) {
            kick.refresh()
            delay(120_000)
        }
    }

    LaunchedEffect(session?.identity?.userId) {
        refreshJob?.cancel()
        loading = false
        channels = emptyList()
        error = null
    }

    LaunchedEffect(authReady, session?.identity?.userId, session?.token?.accessToken) {
        if (authReady && session != null) refresh()
    }

    val showTwitch = filter != PlatformFilter.KICK
    val showKick = filter != PlatformFilter.TWITCH
    val signedIn = (showTwitch && session != null) || (showKick && kick.name != null)
    val filtered = remember(channels, filter, kick.channels) {
        when (filter) {
            PlatformFilter.BOTH -> (channels + kick.channels).sortedByDescending { it.viewerCount }
            PlatformFilter.TWITCH -> channels
            PlatformFilter.KICK -> kick.channels
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        // Desktop-style top bar: Both / Twitch / Kick with icons + Refresh
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                PlatformTab(
                    label = "Twitch",
                    selected = filter == PlatformFilter.TWITCH,
                    accent = VwColors.TwitchPurple,
                    iconRes = R.drawable.ic_twitch,
                    onClick = { filter = PlatformFilter.TWITCH },
                )
                PlatformTab(
                    label = "Kick",
                    selected = filter == PlatformFilter.KICK,
                    accent = VwColors.KickGreen,
                    iconRes = R.drawable.ic_kick,
                    onClick = { filter = PlatformFilter.KICK },
                )
                PlatformTab(
                    label = "Both",
                    selected = filter == PlatformFilter.BOTH,
                    accent = VwColors.VioletHover,
                    iconRes = null,
                    bothIcons = true,
                    onClick = { filter = PlatformFilter.BOTH },
                )
            }
            if (signedIn) {
                IconButton(onClick = {
                    if (showTwitch) refresh()
                    if (showKick) scope.launch { kick.refresh() }
                }, enabled = !(showTwitch && loading || showKick && kick.loading)) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = VwColors.TextSecondary)
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        if (showKick) kick.notice?.let { Text(it, color = Color(0xFFF87171), fontSize = 13.sp) }
        if (showTwitch) error?.let { Text(it, color = Color(0xFFF87171), fontSize = 13.sp) }
        if (!signedIn && showKick && kick.checking) {
            CircularProgressIndicator(color = VwColors.Violet)
        } else if (!signedIn) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        when (filter) {
                            PlatformFilter.KICK -> "Sign in to Kick"
                            PlatformFilter.TWITCH -> "Sign in to Twitch"
                            PlatformFilter.BOTH -> "Sign in to Twitch or Kick"
                        },
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = VwColors.Text,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "See your followed live channels here and send chat messages. Browse and Search work for Twitch and Kick without an account.",
                        fontSize = 13.sp,
                        color = VwColors.TextDim,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onGoToSettings,
                        colors = ButtonDefaults.buttonColors(containerColor = VwColors.Primary),
                    ) {
                        Text("Open Sign-In in Settings")
                    }
                }
            }
        } else {
            if (filtered.isEmpty() && ((showTwitch && (!authReady || loading)) ||
                (showKick && (kick.checking || kick.loading)))) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = VwColors.Violet)
                }
            } else if (filtered.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (filter == PlatformFilter.KICK) {
                            "None of your followed Kick channels are live."
                        } else {
                            "No followed channels are live right now."
                        },
                        color = VwColors.TextDim,
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(if (isWide) 2 else 1),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(if (feedLayout == FeedLayoutMode.LARGE) 16.dp else 6.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    items(filtered, key = { "${it.platform}:${it.login}" }) { ch ->
                        StreamCard(ch, large = feedLayout == FeedLayoutMode.LARGE) {
                            onOpenChannel(ch.platform, ch.login, ch.displayName, ch.id)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PlatformTab(
    label: String,
    selected: Boolean,
    accent: Color = VwColors.VioletHover,
    iconRes: Int? = null,
    bothIcons: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (bothIcons) {
                Icon(
                    painter = painterResource(R.drawable.ic_twitch),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(13.dp),
                )
                Icon(
                    painter = painterResource(R.drawable.ic_kick),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(12.dp),
                )
            } else if (iconRes != null) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = label,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) accent else VwColors.TextDim,
            )
        }
        Spacer(Modifier.height(5.dp))
        Box(
            modifier = Modifier
                .width(56.dp)
                .height(2.5.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (selected) accent else Color.Transparent),
        )
    }
}

// Give Coil a new cache key without changing Kick's validated HTTP query.
@Composable
private fun KickPreview(channel: ChannelItem) {
    val period = System.currentTimeMillis() / 300_000
    val context = LocalContext.current
    val url by produceState(channel.thumbnailUrl, channel.login, channel.thumbnailUrl, period) {
        value = channel.thumbnailUrl ?: kickPreview(channel.login)
    }
    val model = remember(url, period, context) {
        url?.let {
            ImageRequest.Builder(context).data(it).memoryCacheKey("$it#$period")
                .diskCacheKey("$it#$period").build()
        }
    }
    AsyncImage(model, channel.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
}

@Suppress("DEPRECATION")
@Composable
fun StreamCard(
    channel: ChannelItem,
    large: Boolean = false,
    onClick: () -> Unit,
) {
    if (large) {
        LargeStreamCard(channel, onClick)
        return
    }
    val noPad = remember { PlatformTextStyle(includeFontPadding = false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 5.dp, horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(136.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF141418)),
        ) {
            if (channel.platform == "kick" && channel.live) {
                KickPreview(channel)
            } else if (channel.thumbnailUrl != null) {
                AsyncImage(
                    model = channel.thumbnailUrl,
                    contentDescription = channel.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (!channel.live) {
                Text(
                    text = "Offline",
                    style = TextStyle(
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF71717A),
                        platformStyle = noPad,
                    ),
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            if (!channel.live) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xFF3F3F46))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text(
                        "OFFLINE",
                        style = TextStyle(
                            fontSize = 9.sp,
                            lineHeight = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFFE4E4E7),
                            platformStyle = noPad,
                        ),
                    )
                }
            }
            val uptime = remember(channel.startedAt) { formatUptime(channel.startedAt) }
            if (channel.live && uptime != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xCC000000))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text(
                        uptime,
                        style = TextStyle(
                            fontSize = 10.sp,
                            lineHeight = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            platformStyle = noPad,
                        ),
                    )
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (channel.profileImageUrl != null) {
                    AsyncImage(
                        model = channel.profileImageUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape),
                    )
                }
                Text(
                    text = channel.displayName,
                    style = TextStyle(
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        lineHeight = 17.sp,
                        color = VwColors.Text,
                        platformStyle = noPad,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(
                    painter = painterResource(
                        if (channel.platform == "kick") R.drawable.ic_kick else R.drawable.ic_twitch,
                    ),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(11.dp),
                )
            }
            val compactTitle = if (channel.live) channel.title.ifEmpty { "Live stream" } else channel.title
            if (compactTitle.isNotEmpty()) {
                Text(
                    text = compactTitle,
                    style = TextStyle(
                        fontSize = 12.5.sp,
                        lineHeight = 15.sp,
                        color = VwColors.TextSecondary,
                        platformStyle = noPad,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (channel.gameName.isNotEmpty()) {
                Text(
                    text = channel.gameName,
                    style = TextStyle(
                        fontSize = 11.5.sp,
                        lineHeight = 14.sp,
                        color = VwColors.TextDim,
                        platformStyle = noPad,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (channel.live) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(top = 1.dp),
                ) {
                    Box(
                        Modifier
                            .size(5.5.dp)
                            .clip(CircleShape)
                            .background(VwColors.LiveRed),
                    )
                    Text(
                        text = "${compactCount(channel.viewerCount)} viewers",
                        style = TextStyle(
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                            color = VwColors.TextDim,
                            platformStyle = noPad,
                        ),
                        maxLines = 1,
                    )
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(top = 1.dp),
                ) {
                    Box(
                        Modifier
                            .size(5.5.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF71717A)),
                    )
                    Text(
                        text = "Offline",
                        style = TextStyle(
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                            color = VwColors.TextDim,
                            platformStyle = noPad,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun LargeStreamCard(
    channel: ChannelItem,
    onClick: () -> Unit,
) {
    val noPad = remember { PlatformTextStyle(includeFontPadding = false) }
    val uptime = remember(channel.startedAt) { formatUptimeShort(channel.startedAt) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF141418)),
        ) {
            if (channel.platform == "kick" && channel.live) {
                KickPreview(channel)
            } else if (channel.thumbnailUrl != null) {
                AsyncImage(
                    model = channel.thumbnailUrl,
                    contentDescription = channel.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (!channel.live) {
                Text(
                    text = "Offline",
                    style = TextStyle(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF71717A),
                        platformStyle = noPad,
                    ),
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            if (channel.live) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(VwColors.LiveRed)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(
                        "LIVE",
                        style = TextStyle(
                            fontSize = 11.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            platformStyle = noPad,
                        ),
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color(0xCC000000))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(
                        "${compactCount(channel.viewerCount)} viewers",
                        style = TextStyle(
                            fontSize = 11.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            platformStyle = noPad,
                        ),
                    )
                }
                if (uptime != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(Color(0xCC000000))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    ) {
                        Text(
                            uptime,
                            style = TextStyle(
                                fontSize = 11.sp,
                                lineHeight = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                platformStyle = noPad,
                            ),
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color(0xFF3F3F46))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(
                        "OFFLINE",
                        style = TextStyle(
                            fontSize = 11.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFFE4E4E7),
                            platformStyle = noPad,
                        ),
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (channel.profileImageUrl != null) {
                AsyncImage(
                    model = channel.profileImageUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = channel.title.ifEmpty { channel.displayName },
                    style = TextStyle(
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.5.sp,
                        lineHeight = 18.sp,
                        color = VwColors.Text,
                        platformStyle = noPad,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = channel.displayName,
                        style = TextStyle(
                            fontSize = 12.5.sp,
                            lineHeight = 15.sp,
                            color = VwColors.TextSecondary,
                            platformStyle = noPad,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        painter = painterResource(
                            if (channel.platform == "kick") R.drawable.ic_kick else R.drawable.ic_twitch,
                        ),
                        contentDescription = null,
                        tint = Color.Unspecified,
                        modifier = Modifier.size(11.dp),
                    )
                }
                val largeCategory = if (channel.gameName.isNotEmpty()) {
                    channel.gameName
                } else if (!channel.live) {
                    "Offline"
                } else {
                    ""
                }
                if (largeCategory.isNotEmpty()) {
                    Text(
                        text = largeCategory,
                        style = TextStyle(
                            fontSize = 12.sp,
                            lineHeight = 14.sp,
                            color = VwColors.TextDim,
                            platformStyle = noPad,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

fun formatUptimeShort(startedAt: String): String? {
    if (startedAt.isBlank()) return null
    val normalized = startedAt.trim().replace(' ', 'T').let {
        if (it.endsWith("Z") || it.contains("+")) it else "${it}Z"
    }
    val start = runCatching { Instant.parse(normalized) }.getOrNull() ?: return null
    val seconds = Duration.between(start, Instant.now()).seconds
    if (seconds < 0) return null
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

fun compactCount(value: Long): String = when {
    value >= 1_000_000 -> String.format("%.1fM", value / 1_000_000.0)
    value >= 1_000 -> String.format("%.1fK", value / 1_000.0)
    else -> value.toString()
}

fun formatUptime(startedAt: String): String? {
    if (startedAt.isBlank()) return null
    val normalized = startedAt.trim().replace(' ', 'T').let {
        if (it.endsWith("Z") || it.contains("+")) it else "${it}Z"
    }
    val start = runCatching { Instant.parse(normalized) }.getOrNull() ?: return null
    val seconds = Duration.between(start, Instant.now()).seconds
    if (seconds < 0) return null
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
}
