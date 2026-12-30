package com.violetwire.app.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.violetwire.app.core.LocalTwitchWebsite
import com.violetwire.app.core.VioletWireCore
import com.violetwire.app.core.forgetTwitchCookies
import com.violetwire.app.core.twitchLoginUrlAllowed
import com.violetwire.app.core.websiteToken
import kotlinx.coroutines.delay

// No JavaScript bridge or form interception. Only Twitch handles credentials.
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun TwitchWebsiteSignIn(close: () -> Unit) {
    val website = LocalTwitchWebsite.current
    if (WebView.getCurrentWebViewPackage() == null) {
        AlertDialog(onDismissRequest = close, confirmButton = { TextButton(onClick = close) { Text("Close") } },
            text = { Text("Enable or update Android System WebView to link Twitch.") })
        return
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Sign in on twitch.tv", Modifier.weight(1f))
                    TextButton(onClick = close) { Text("Cancel") }
                }
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { context ->
                        WebView(context).apply {
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                allowFileAccess = false
                                allowContentAccess = false
                                mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                                    request.isForMainFrame && !twitchLoginUrlAllowed(request.url.toString())
                            }
                            setDownloadListener { _, _, _, _, _ -> }
                            loadUrl("https://www.twitch.tv/login")
                        }
                    },
                    onRelease = { it.stopLoading(); it.destroy() },
                )
            }
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(800)
            val token = websiteToken(CookieManager.getInstance().getCookie("https://www.twitch.tv")) ?: continue
            // The name is only for show; without it the link still works.
            val login = VioletWireCore.validateToken(token).getOrNull()?.login
            website.link(token, login)
            forgetTwitchCookies()
            close()
            return@LaunchedEffect
        }
    }
}
