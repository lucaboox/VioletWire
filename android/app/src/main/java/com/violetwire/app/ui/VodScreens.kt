package com.violetwire.app.ui

import android.Manifest
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.violetwire.app.core.VioletWireCore
import com.violetwire.app.core.VodDownload
import com.violetwire.app.core.VodDownloadState
import com.violetwire.app.core.VodDownloads
import com.violetwire.app.core.VodItem
import com.violetwire.app.core.VodQuality
import com.violetwire.app.ui.theme.VwColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val ErrorRed = Color(0xFFF87171)

/** A past broadcast to play, from the network or, when [saved], from this phone. */
data class VodPlayback(val vod: VodItem, val url: String, val saved: Boolean)

/** Refreshes once a second while shown, because progress is not pushed. Null until first read. */
@Composable
private fun rememberVodDownloads(downloads: VodDownloads): List<VodDownload>? {
    val items by produceState<List<VodDownload>?>(null, downloads) {
        while (true) {
            runCatching { downloads.list() }.onSuccess { value = it }
            delay(1_000)
        }
    }
    return items
}

/** Lists a channel's past broadcasts over the player, so the stream keeps running. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VodSheet(
    platform: String,
    channel: String,
    displayName: String,
    defaultQuality: String,
    onWatch: (VodPlayback) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        VodList(platform, channel, displayName, defaultQuality, onWatch)
    }
}

@Composable
private fun VodList(
    platform: String,
    channel: String,
    displayName: String,
    defaultQuality: String,
    onWatch: (VodPlayback) -> Unit,
) {
    val downloads = VodDownloads.get(LocalContext.current)
    val scope = rememberCoroutineScope()
    var vods by remember { mutableStateOf(emptyList<VodItem>()) }
    var loading by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var openingKey by remember { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf<VodItem?>(null) }
    val saved = rememberVodDownloads(downloads).orEmpty().associateBy { it.key }

    suspend fun load() {
        if (loading) return
        loading = true
        error = null
        VioletWireCore.channelVods(platform, channel)
            .onSuccess { found ->
                vods = found.distinctBy { it.key }
                loaded = true
            }
            .onFailure { error = it.message ?: "Could not load past broadcasts." }
        loading = false
    }

    fun watch(vod: VodItem) {
        val copy = saved[vod.key]?.takeIf { it.state == VodDownloadState.COMPLETED }
        if (copy != null) {
            onWatch(VodPlayback(copy.info.vod, copy.url, saved = true))
            return
        }
        if (openingKey != null) return
        openingKey = vod.key
        error = null
        scope.launch {
            VioletWireCore.resolveVod(vod)
                .onSuccess { qualities ->
                    val quality = qualities.firstOrNull { it.name.equals(defaultQuality, ignoreCase = true) }
                        ?: qualities.first()
                    onWatch(VodPlayback(vod, quality.url, saved = false))
                }
                .onFailure { error = it.message ?: "Could not open this video." }
            openingKey = null
        }
    }

    LaunchedEffect(platform, channel) { load() }

    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
        Text(
            "$displayName's past broadcasts",
            color = VwColors.Text,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(8.dp))
        error?.let { Text(it, color = ErrorRed, fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp)) }
        LazyColumn(
            modifier = Modifier.weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = PaddingValues(bottom = 20.dp),
        ) {
            items(vods, key = { it.key }) { vod ->
                VodRow(
                    vod = vod,
                    details = if (vod.recording) {
                        "Still live. Available once the stream ends."
                    } else {
                        listOfNotNull(vodDate(vod.createdAt), "${compactCount(vod.views)} views").joinToString(" · ")
                    },
                    onClick = if (vod.recording) null else ({ watch(vod) }),
                ) {
                    val download = saved[vod.key]
                    when {
                        openingKey == vod.key -> RowSpinner()
                        vod.recording -> Unit
                        download == null -> IconButton(onClick = { choosing = vod }) {
                            Icon(Icons.Default.Download, "Download", tint = VwColors.VioletHover)
                        }
                        download.state == VodDownloadState.COMPLETED -> Box(Modifier.size(48.dp), Alignment.Center) {
                            Icon(Icons.Default.DownloadDone, "Downloaded", tint = VwColors.VioletHover)
                        }
                        else -> Box(Modifier.size(48.dp), Alignment.Center) {
                            Text("${download.percent.toInt()}%", color = VwColors.TextDim, fontSize = 12.sp)
                        }
                    }
                }
            }
            item {
                Box(Modifier.fillMaxWidth().padding(8.dp), Alignment.Center) {
                    when {
                        loading -> CircularProgressIndicator(Modifier.size(28.dp), color = VwColors.Violet)
                        !loaded -> TextButton(onClick = { scope.launch { load() } }) { Text("Try again") }
                        vods.isEmpty() -> Text(
                            "No past broadcasts. The channel may not save its streams.",
                            color = VwColors.TextDim,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
    }

    choosing?.let { vod -> DownloadDialog(vod, downloads, onDismiss = { choosing = null }) }
}

@Composable
private fun DownloadDialog(vod: VodItem, downloads: VodDownloads, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var qualities by remember { mutableStateOf<List<VodQuality>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val free = remember { downloads.freeBytes }
    // The download runs either way; this only decides whether its progress shows as a notification.
    val askForNotifications = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { onDismiss() }

    LaunchedEffect(vod.key) {
        VioletWireCore.resolveVod(vod)
            .onSuccess { qualities = it }
            .onFailure { error = it.message ?: "Could not load this video." }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VwColors.SurfaceElevated,
        title = { Text("Download quality", fontSize = 17.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "${vodDuration(vod.durationSecs)} long · ${Formatter.formatShortFileSize(context, free)} free" +
                        if (downloads.wifiOnly) " · Wi-Fi only" else "",
                    color = VwColors.TextDim,
                    fontSize = 12.5.sp,
                )
                Spacer(Modifier.height(8.dp))
                when {
                    error != null -> Text(error!!, color = ErrorRed, fontSize = 13.sp)
                    qualities == null -> CircularProgressIndicator(Modifier.size(28.dp), color = VwColors.Violet)
                }
                for (quality in qualities.orEmpty()) {
                    val size = quality.estimatedBytes(vod.durationSecs)
                    val fits = size < free
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = fits) {
                                downloads.start(vod, quality)
                                if (Build.VERSION.SDK_INT >= 33) {
                                    askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    onDismiss()
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(quality.label, color = if (fits) VwColors.Text else VwColors.TextDim, fontSize = 14.sp)
                        Text(
                            when {
                                !fits -> "Not enough space"
                                size > 0 -> "about ${Formatter.formatShortFileSize(context, size)}"
                                else -> ""
                            },
                            color = VwColors.TextDim,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun DownloadsScreen(onWatch: (VodPlayback) -> Unit) {
    val context = LocalContext.current
    val downloads = VodDownloads.get(context)
    val scope = rememberCoroutineScope()
    val items = rememberVodDownloads(downloads)
    var wifiOnly by remember { mutableStateOf(downloads.wifiOnly) }
    var deleting by remember { mutableStateOf<VodDownload?>(null) }

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text("Downloads", color = VwColors.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        val used = items.orEmpty().sumOf { it.bytes }
        Text(
            "${Formatter.formatShortFileSize(context, used)} used · " +
                "${Formatter.formatShortFileSize(context, downloads.freeBytes)} free",
            color = VwColors.TextDim,
            fontSize = 12.5.sp,
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Download on Wi-Fi only", color = VwColors.TextSecondary, fontSize = 14.sp)
            Switch(
                checked = wifiOnly,
                onCheckedChange = {
                    wifiOnly = it
                    downloads.wifiOnly = it
                },
            )
        }
        if (items != null && items.isEmpty()) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text(
                    "Nothing downloaded yet.\nOpen a channel and tap the past broadcasts button to save one.",
                    color = VwColors.TextDim,
                    fontSize = 13.5.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            items(items.orEmpty(), key = { it.key }) { item ->
                val done = item.state == VodDownloadState.COMPLETED
                VodRow(
                    vod = item.info.vod,
                    details = downloadStatus(item, wifiOnly) { Formatter.formatShortFileSize(context, it) },
                    failed = item.state == VodDownloadState.FAILED,
                    progress = if (done) null else item.percent / 100f,
                    onClick = if (done) ({ onWatch(VodPlayback(item.info.vod, item.url, saved = true)) }) else null,
                ) {
                    when (item.state) {
                        VodDownloadState.COMPLETED, VodDownloadState.REMOVING -> Unit
                        VodDownloadState.PAUSED -> IconButton(onClick = { downloads.resume(item.key) }) {
                            Icon(Icons.Default.PlayArrow, "Resume download", tint = VwColors.TextSecondary)
                        }
                        VodDownloadState.FAILED -> IconButton(onClick = { scope.launch { downloads.retry(item.key) } }) {
                            Icon(Icons.Default.Refresh, "Retry download", tint = VwColors.TextSecondary)
                        }
                        else -> IconButton(onClick = { downloads.pause(item.key) }) {
                            Icon(Icons.Default.Pause, "Pause download", tint = VwColors.TextSecondary)
                        }
                    }
                    if (item.state == VodDownloadState.REMOVING) {
                        RowSpinner()
                    } else {
                        IconButton(onClick = { deleting = item }) {
                            Icon(Icons.Default.Delete, "Delete download", tint = VwColors.TextDim)
                        }
                    }
                }
            }
        }
    }

    deleting?.let { item ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = VwColors.SurfaceElevated,
            title = { Text("Delete this download?", fontSize = 17.sp, fontWeight = FontWeight.Bold) },
            text = { Text(item.info.vod.title.ifEmpty { "Past broadcast" }, maxLines = 3, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                TextButton(
                    onClick = {
                        downloads.delete(item.key)
                        deleting = null
                    },
                ) { Text("Delete", color = ErrorRed) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

internal fun downloadStatus(item: VodDownload, wifiOnly: Boolean, size: (Long) -> String): String {
    val percent = "${item.percent.toInt()}%"
    return when (item.state) {
        VodDownloadState.COMPLETED -> "${item.info.quality} · ${size(item.bytes)}"
        VodDownloadState.DOWNLOADING -> "$percent · ${size(item.bytes)} · ${item.info.quality}"
        VodDownloadState.PAUSED -> "Paused at $percent"
        VodDownloadState.QUEUED -> "Waiting to start"
        VodDownloadState.WAITING_FOR_NETWORK -> if (wifiOnly) "Waiting for Wi-Fi" else "Waiting for a connection"
        VodDownloadState.FAILED -> "Failed at $percent. Check your connection and free space."
        VodDownloadState.REMOVING -> "Deleting…"
    }
}

@Composable
private fun RowSpinner() {
    Box(Modifier.size(48.dp), Alignment.Center) {
        CircularProgressIndicator(Modifier.size(22.dp), color = VwColors.Violet, strokeWidth = 2.dp)
    }
}

@Composable
private fun VodRow(
    vod: VodItem,
    details: String,
    failed: Boolean = false,
    progress: Float? = null,
    onClick: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = onClick != null) { onClick?.invoke() }
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(116.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF141418)),
        ) {
            AsyncImage(
                model = vod.thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Text(
                if (vod.recording) "LIVE" else vodDuration(vod.durationSecs),
                color = Color.White,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (vod.recording) VwColors.LiveRed else Color(0xCC000000))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                vod.title.ifEmpty { "Past broadcast" },
                color = VwColors.Text,
                fontSize = 13.5.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOf(vod.displayName, vod.gameName).filter { it.isNotEmpty() }.joinToString(" · "),
                color = VwColors.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(details, color = if (failed) ErrorRed else VwColors.TextDim, fontSize = 11.5.sp, lineHeight = 14.sp)
            if (progress != null) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
                    color = VwColors.Violet,
                    trackColor = VwColors.Border,
                    drawStopIndicator = {},
                )
            }
        }
        actions()
    }
}

internal fun vodDuration(seconds: Long): String {
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    val s = seconds % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
}

/** Twitch sends RFC 3339 times; Kick leaves out the `T` and the UTC marker. */
internal fun vodDate(createdAt: String, zone: ZoneId = ZoneId.systemDefault()): String? {
    val text = createdAt.trim().replace(' ', 'T')
    val instant = runCatching { Instant.parse(if (text.endsWith("Z")) text else "${text}Z") }.getOrNull()
        ?: return null
    return DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(instant.atZone(zone))
}
