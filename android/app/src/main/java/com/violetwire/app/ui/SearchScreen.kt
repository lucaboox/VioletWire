package com.violetwire.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.violetwire.app.R
import com.violetwire.app.core.FeedLayoutMode
import com.violetwire.app.core.SavedSession
import com.violetwire.app.core.SearchResults
import com.violetwire.app.core.VioletWireCore
import com.violetwire.app.ui.theme.VwColors
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job

@Composable
fun SearchScreen(
    session: SavedSession?,
    feedLayout: FeedLayoutMode,
    onOpenChannel: (platform: String, login: String, displayName: String, roomId: String) -> Unit,
    onRefreshSession: suspend () -> SavedSession?,
) {
    val isWide = LocalConfiguration.current.screenWidthDp >= 600
    var platform by remember { mutableStateOf("twitch") }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<SearchResults?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    var searchJob by remember { mutableStateOf<Job?>(null) }

    fun switch(target: String) {
        if (platform == target) return
        searchJob?.cancel()
        platform = target
        results = null
        error = null
        loading = false
    }

    fun runSearch() {
        val q = query.trim()
        if (q.isEmpty()) return
        searchJob?.cancel()
        searchJob = scope.launch {
            loading = true
            error = null
            val token = if (platform == "twitch") session?.token?.accessToken.orEmpty() else ""
            VioletWireCore.search(platform, token, q)
                .onSuccess { results = it }
                .onFailure { err ->
                    val msg = err.message.orEmpty()
                    if (platform == "twitch" && token.isNotEmpty() &&
                        (msg.contains("unauthorized", ignoreCase = true) || msg.contains("401"))
                    ) {
                        val renewed = onRefreshSession()
                        val retryToken = renewed?.token?.accessToken?.takeIf { it != token }.orEmpty()
                        VioletWireCore.search(platform, retryToken, q)
                            .onSuccess { results = it }
                            .onFailure { error = it.message }
                    } else {
                        error = msg.ifEmpty { "Search failed." }
                    }
                }
            loading = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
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

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Search channels…", color = VwColors.TextDim) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { runSearch() }),
            )
            FilledIconButton(
                onClick = { runSearch() },
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = VwColors.Primary),
            ) {
                Icon(Icons.Default.Search, contentDescription = "Search")
            }
        }

        Spacer(Modifier.height(12.dp))

        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = VwColors.Violet)
            }
        } else if (error != null) {
            Text(error!!, color = Color(0xFFF87171), fontSize = 13.sp)
        } else if (results != null) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (isWide) 2 else 1),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(if (feedLayout == FeedLayoutMode.LARGE) 16.dp else 6.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(results!!.channels.distinctBy { it.login }, key = { "${it.platform}:${it.login}" }) { ch ->
                    StreamCard(ch, large = feedLayout == FeedLayoutMode.LARGE) {
                        onOpenChannel(ch.platform, ch.login, ch.displayName, ch.id)
                    }
                }
            }
        }
    }
}
