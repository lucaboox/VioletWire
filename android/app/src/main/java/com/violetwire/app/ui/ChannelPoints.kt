package com.violetwire.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.violetwire.app.core.*
import com.violetwire.app.ui.theme.VwColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.UUID

private const val TICK_MS = 5_000L
private const val REFRESH_MS = 60_000L
private const val RETRY_MS = 180_000L

/** One channel's points, kept above the chat layouts like [ChatController]. */
internal class PointsController(val channel: String) {
    var points by mutableStateOf<Points?>(null)
    var error by mutableStateOf<String?>(null)
    var note by mutableStateOf<String?>(null)
    var open by mutableStateOf(false)
    var chosen by mutableStateOf<Reward?>(null)
    var message by mutableStateOf("")
    var redeeming by mutableStateOf(false)
    var refreshNow = false

    /** A redemption whose reply was lost, kept so a retry cannot charge twice. */
    var unanswered: Pair<String, String>? = null

    fun forget() {
        points = null
        error = null
        note = null
        chosen = null
        message = ""
        unanswered = null
    }

    fun close() {
        open = false
        chosen = null
        note = null
    }
}

/** Follows the viewer's points while the setting is on; null when it is off. */
@Composable
internal fun rememberPoints(
    platform: String,
    channel: String,
    prefs: AppPrefs,
    isPlaying: () -> Boolean,
): PointsController? {
    val website = LocalTwitchWebsite.current
    val enabled = prefs.channelPoints && platform == "twitch"
    val controller = remember(platform, channel, enabled) { if (enabled) PointsController(channel) else null }
    val token = website.session?.token
    val autoClaim by rememberUpdatedState(prefs.channelPointsAutoClaim)
    val playing by rememberUpdatedState(isPlaying)
    LaunchedEffect(controller, token) {
        controller ?: return@LaunchedEffect
        controller.forget()
        token ?: return@LaunchedEffect
        var viewer = 0L
        var watched = 0L
        var wait = 0L
        var refusedClaim = ""
        while (true) {
            if (wait <= 0 || controller.refreshNow) {
                controller.refreshNow = false
                val report = watched >= REFRESH_MS
                if (report) watched = 0
                val result = VioletWireCore.refreshPoints(
                    token, channel, viewer, report, autoClaim && playing(), refusedClaim,
                )
                val fresh = result.getOrElse {
                    controller.error = it.message ?: "Could not load channel points."
                    null
                }
                if (result.isSuccess && fresh == null) {
                    website.refused(token)
                    return@LaunchedEffect
                }
                if (fresh != null) {
                    controller.points = fresh.points
                    controller.error = null
                    viewer = fresh.viewer
                    fresh.refusedClaim?.let { refusedClaim = it }
                }
                wait = if (fresh == null) RETRY_MS else REFRESH_MS
            }
            delay(TICK_MS)
            wait -= TICK_MS
            // Never more than a minute owed, however long Twitch was away.
            if (playing()) watched = (watched + TICK_MS).coerceAtMost(REFRESH_MS)
        }
    }
    return controller
}

internal fun compactPoints(count: Long): String {
    fun scaled(value: Double, suffix: String) = String.format(java.util.Locale.US, "%.1f", value).removeSuffix(".0") + suffix
    return when {
        count < 1_000 -> count.toString()
        count < 999_950 -> scaled(count / 1_000.0, "K")
        else -> scaled(count / 1_000_000.0, "M")
    }
}

private fun grouped(count: Long): String = NumberFormat.getIntegerInstance().format(count)

@Composable
internal fun PointsButton(controller: PointsController, modifier: Modifier = Modifier) {
    val points = controller.points
    if (points?.enabled == false) return
    val bonus = points?.claimId != null
    val color = if (bonus) VwColors.VioletHover else VwColors.TextSecondary
    TextButton(
        onClick = {
            controller.refreshNow = true
            controller.open = true
        },
        modifier = modifier.height(36.dp),
        contentPadding = PaddingValues(horizontal = 8.dp),
    ) {
        val description = if (bonus) "Channel points, a bonus is ready" else "Channel points"
        val icon = points?.icon
        if (icon != null) {
            AsyncImage(model = icon, contentDescription = description, modifier = Modifier.size(16.dp))
        } else {
            Icon(Icons.Default.AutoAwesome, contentDescription = description, tint = color, modifier = Modifier.size(16.dp))
        }
        points?.balance?.let {
            Text(compactPoints(it), Modifier.padding(start = 4.dp), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = color)
        }
    }
}

@Composable
internal fun PointsDialog(controller: PointsController, prefs: AppPrefs) {
    if (!controller.open) return
    val website = LocalTwitchWebsite.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val points = controller.points
    val chosen = controller.chosen

    fun redeem(reward: Reward) {
        val token = website.session?.token ?: return
        if (controller.redeeming) return
        val text = controller.message.trim()
        val wanted = "${reward.id}\n${reward.cost}\n$text"
        val transaction = controller.unanswered?.takeIf { it.first == wanted }?.second
            ?: UUID.randomUUID().toString().replace("-", "")
        // Kept until Twitch answers, so closing this cannot lose it.
        controller.unanswered = wanted to transaction
        controller.redeeming = true
        controller.note = null
        scope.launch {
            try {
                val result = VioletWireCore.redeemReward(token, controller.channel, reward, text, transaction).getOrNull()
                when (result?.status) {
                    "redeemed" -> {
                        controller.unanswered = null
                        controller.chosen = null
                        controller.note = "Redeemed ${reward.title}."
                    }
                    "refused" -> {
                        controller.unanswered = null
                        controller.note = result.message
                    }
                    else -> controller.note = "Twitch did not answer. Trying again is safe: it will not charge you twice."
                }
            } finally {
                controller.redeeming = false
                controller.refreshNow = true
            }
        }
    }

    // Leaving mid-redemption would drop its answer.
    Dialog(onDismissRequest = { if (!controller.redeeming) controller.close() }) {
        Surface(
            modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp).heightIn(max = 520.dp),
            shape = RoundedCornerShape(14.dp),
            color = if (prefs.oledMode) Color.Black else Color(0xFF121216),
            border = BorderStroke(1.dp, VwColors.Border),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val name = points?.name ?: "Channel points"
                    Text(
                        points?.balance?.let { "$name · ${grouped(it)}" } ?: name,
                        Modifier.weight(1f),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = VwColors.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(onClick = { controller.close() }, enabled = !controller.redeeming, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = VwColors.TextDim)
                    }
                }
                if (points?.claimId != null && website.session != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("A bonus is ready to claim", Modifier.weight(1f), fontSize = 13.sp, color = VwColors.Text)
                        Button(
                            onClick = {
                                val page = Uri.parse("https://www.twitch.tv/popout/${controller.channel}/chat")
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, page)) }
                                    .onFailure { controller.note = "No app here can open twitch.tv." }
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = VwColors.Primary),
                        ) { Text("Claim on Twitch", fontSize = 12.5.sp) }
                    }
                }
                (controller.note ?: controller.error)?.let { Text(it, fontSize = 12.5.sp, color = VwColors.VioletHover) }
                when {
                    website.session == null -> Text(
                        "Link your Twitch website session in Settings to use channel points.",
                        fontSize = 13.sp,
                        color = VwColors.TextDim,
                    )
                    chosen != null -> Confirmation(controller, chosen, points?.icon, ::redeem)
                    points == null -> if (controller.error == null) {
                        Text("Loading channel points…", fontSize = 13.sp, color = VwColors.TextDim)
                    }
                    points.rewards.isEmpty() -> Text(
                        "This channel has no rewards to redeem here.",
                        fontSize = 13.sp,
                        color = VwColors.TextDim,
                    )
                    else -> LazyVerticalGrid(
                        columns = GridCells.Adaptive(92.dp),
                        modifier = Modifier.weight(1f, fill = false),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(points.rewards, key = { it.id }) { reward ->
                            RewardCell(reward, points.icon) {
                                controller.note = null
                                controller.message = ""
                                controller.chosen = reward
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One reward in Twitch's grid: its tile, with the name underneath. */
@Composable
private fun RewardCell(reward: Reward, coin: String?, onClick: () -> Unit) {
    val available = reward.reason == null
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = available, onClick = onClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RewardTile(reward, coin, Modifier.fillMaxWidth().alpha(if (available) 1f else 0.45f))
        Text(
            reward.title,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            color = if (available) VwColors.Text else VwColors.TextDim,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        (reward.reason ?: "Subscribers only".takeIf { reward.subscribersOnly })?.let {
            Text(it, fontSize = 10.5.sp, lineHeight = 13.sp, color = VwColors.TextDim, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun RewardTile(reward: Reward, coin: String?, modifier: Modifier = Modifier) {
    Column(
        modifier
            .height(96.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(reward.color?.let { Color(0xFF000000L or it.toLong()) } ?: VwColors.Primary)
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        AsyncImage(model = reward.image, contentDescription = null, modifier = Modifier.size(52.dp))
        // Dark enough to read on any color a streamer picks.
        Row(
            Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(Color(0xB3000000))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            coin?.let { AsyncImage(model = it, contentDescription = null, modifier = Modifier.size(12.dp)) }
            Text(compactPoints(reward.cost), fontSize = 11.5.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
        }
    }
}

@Composable
private fun Confirmation(controller: PointsController, reward: Reward, coin: String?, redeem: (Reward) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RewardTile(reward, coin, Modifier.width(96.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(reward.title, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = VwColors.Text)
            reward.prompt?.let { Text(it, fontSize = 13.sp, color = VwColors.TextSecondary, maxLines = 8, overflow = TextOverflow.Ellipsis) }
        }
    }
    if (reward.needsText) {
        OutlinedTextField(
            value = controller.message,
            onValueChange = { controller.message = it },
            enabled = !controller.redeeming,
            placeholder = { Text("Message for the streamer", fontSize = 13.sp) },
            maxLines = 4,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        TextButton(
            onClick = {
                controller.chosen = null
                controller.note = null
            },
            enabled = !controller.redeeming,
        ) { Text("Back", color = VwColors.TextSecondary) }
        Button(
            onClick = { redeem(reward) },
            enabled = !controller.redeeming && (!reward.needsText || controller.message.isNotBlank()),
            colors = ButtonDefaults.buttonColors(containerColor = VwColors.Primary),
        ) { Text(if (controller.redeeming) "Redeeming…" else "Redeem for ${grouped(reward.cost)}") }
    }
}
