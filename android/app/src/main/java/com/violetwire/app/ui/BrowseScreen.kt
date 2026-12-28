package com.violetwire.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.violetwire.app.R
import com.violetwire.app.core.CategoryItem
import com.violetwire.app.core.ChannelItem
import com.violetwire.app.core.FeedLayoutMode
import com.violetwire.app.core.SavedSession
import com.violetwire.app.core.VioletWireCore
import com.violetwire.app.ui.theme.VwColors

@Composable
fun BrowseScreen(
    session: SavedSession?,
    authReady: Boolean,
    feedLayout: FeedLayoutMode,
    onOpenChannel: (platform: String, login: String, displayName: String, roomId: String) -> Unit,
    onRefreshSession: suspend () -> SavedSession?,
) {
    val isWide = LocalConfiguration.current.screenWidthDp >= 560
    var platform by rememberSaveable { mutableStateOf("twitch") }
    var categories by remember { mutableStateOf<List<CategoryItem>>(emptyList()) }
    var selectedCategory by remember { mutableStateOf<CategoryItem?>(null) }
    var streams by remember { mutableStateOf<List<ChannelItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    var categoriesNext by remember { mutableStateOf<String?>(null) }
    var streamsNext by remember { mutableStateOf<String?>(null) }
    var page by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    val token = if (platform == "twitch") session?.token?.accessToken.orEmpty() else ""

    fun select(category: CategoryItem?) {
        selectedCategory = category
        streams = emptyList()
        streamsNext = null
        page = ""
        error = null
        loading = category != null
    }
    fun switch(target: String) {
        if (platform == target) return
        platform = target
        categories = emptyList()
        categoriesNext = null
        select(null)
    }
    BackHandler(enabled = selectedCategory != null) { select(null) }

    LaunchedEffect(platform, selectedCategory?.id, page, retry, token, platform == "twitch" && !authReady) {
        val cat = selectedCategory
        if (platform == "twitch" && session != null && !authReady) {
            loading = true
            return@LaunchedEffect
        }
        if (cat == null && categories.isNotEmpty() && page.isEmpty() && error == null) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        error = null
        suspend fun load(access: String): Throwable? {
            if (cat == null) {
                return VioletWireCore.topCategories(platform, access, page).onSuccess { result ->
                    categories = (if (page.isEmpty()) result.categories else categories + result.categories)
                        .distinctBy { it.id }
                    categoriesNext = result.cursor?.takeIf { it != page && result.categories.isNotEmpty() }
                }.exceptionOrNull()
            }
            return VioletWireCore.categoryStreams(platform, access, cat.id, page).onSuccess { result ->
                streams = (if (page.isEmpty()) result.streams else streams + result.streams)
                    .distinctBy { it.login }
                streamsNext = result.cursor?.takeIf { it != page && result.streams.isNotEmpty() }
            }.exceptionOrNull()
        }
        var failure = load(token)
        val msg = failure?.message.orEmpty()
        if (platform == "twitch" && token.isNotEmpty() &&
            (msg.contains("unauthorized", ignoreCase = true) || msg.contains("401"))) {
            val renewed = onRefreshSession()
            failure = load(renewed?.token?.accessToken?.takeIf { it != token }.orEmpty())
        }
        error = failure?.let { it.message ?: "Could not load the directory." }
        loading = false
    }

    val next = if (selectedCategory == null) categoriesNext else streamsNext
    fun androidx.compose.foundation.lazy.grid.LazyGridScope.more() {
        if (next != null && error == null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                TextButton(onClick = { page = next }, enabled = !loading) {
                    Text(if (loading) "Loading…" else "Load more")
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        if (selectedCategory != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { select(null) }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = VwColors.Text)
                }
                Text(
                    selectedCategory!!.name,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = VwColors.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                PlatformTab(
                    label = "Twitch",
                    selected = platform == "twitch",
                    accent = VwColors.TwitchPurple,
                    iconRes = R.drawable.ic_twitch,
                    onClick = { switch("twitch") },
                )
                PlatformTab(
                    label = "Kick",
                    selected = platform == "kick",
                    accent = VwColors.KickGreen,
                    iconRes = R.drawable.ic_kick,
                    onClick = { switch("kick") },
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        error?.let { message ->
            Text(message, color = Color(0xFFF87171), fontSize = 13.sp)
            TextButton(onClick = { retry++ }) { Text("Retry") }
        }
        if (loading && page.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = VwColors.Violet)
            }
        } else if (selectedCategory != null) {
            if (streams.isEmpty() && error == null) Text("No live channels in this category.", color = VwColors.TextDim)
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (isWide) 2 else 1),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(if (feedLayout == FeedLayoutMode.LARGE) 16.dp else 6.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(streams, key = { "${it.platform}:${it.login}" }) { ch ->
                    StreamCard(ch, large = feedLayout == FeedLayoutMode.LARGE) {
                        onOpenChannel(ch.platform, ch.login, ch.displayName, ch.id)
                    }
                }
                more()
            }
        } else if (feedLayout == FeedLayoutMode.LARGE) {
            // Large poster grid for categories (no boxes/borders)
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = if (isWide) 142.dp else 112.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(categories, key = { "${it.platform}:${it.id}" }) { cat ->
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { select(cat) },
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(3f / 4f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF141418)),
                        ) {
                            if (cat.boxArtUrl != null) {
                                AsyncImage(
                                    model = cat.boxArtUrl,
                                    contentDescription = cat.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                        Text(
                            text = cat.name,
                            fontSize = 13.sp,
                            lineHeight = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = VwColors.Text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        cat.viewers?.let { v ->
                            Text(
                                text = "${compactCount(v)} viewers",
                                fontSize = 11.sp,
                                color = VwColors.TextDim,
                                maxLines = 1,
                            )
                        }
                    }
                }
                more()
            }
        } else {
            // Borderless horizontal category rows (1 column folded, 2 columns unfolded)
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (isWide) 2 else 1),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(categories, key = { "${it.platform}:${it.id}" }) { cat ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { select(cat) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(64.dp)
                                .height(86.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF141418)),
                        ) {
                            if (cat.boxArtUrl != null) {
                                AsyncImage(
                                    model = cat.boxArtUrl,
                                    contentDescription = cat.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = cat.name,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = VwColors.Text,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            cat.viewers?.let { v ->
                                Text(
                                    text = "${compactCount(v)} viewers",
                                    fontSize = 12.sp,
                                    color = VwColors.TextDim,
                                )
                            }
                        }
                    }
                }
                more()
            }
        }
    }
}
