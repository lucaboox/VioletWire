package com.violetwire.app.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.violetwire.app.core.LocalKick
import com.violetwire.app.core.kickLoginUrlAllowed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val LOGIN = "https://id.kick.com/login?redirect=https%3A%2F%2Fkick.com%2F"

// No JavaScript bridge or form interception. Only Kick handles credentials.
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun KickSignIn(close: () -> Unit) {
    val kick = LocalKick.current
    if (WebView.getCurrentWebViewPackage() == null) {
        AlertDialog(onDismissRequest = close, confirmButton = { TextButton(onClick = close) { Text("Close") } },
            text = { Text("Enable or update Android System WebView to sign in to Kick.") })
        return
    }
    var view by remember { mutableStateOf<WebView?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Sign in to Kick", Modifier.weight(1f))
                    if (failed) TextButton(onClick = { failed = false; retry++ }) { Text("Retry") }
                    TextButton(onClick = close) { Text("Cancel") }
                }
                if (kick.checking) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (failed) Text("Could not verify this Kick session. Try again.", Modifier.padding(12.dp))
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
                                    request.isForMainFrame && !kickLoginUrlAllowed(request.url.toString())
                            }
                            setDownloadListener { _, _, _, _, _ -> }
                            view = this
                            loadUrl(LOGIN)
                        }
                    },
                    onRelease = { it.stopLoading(); it.destroy() },
                )
            }
        }
    }
    LaunchedEffect(view, retry) {
        val browser = view ?: return@LaunchedEffect
        var waitingForCookie = 0
        var attempts = 0
        while (attempts < 3) {
            delay(if (attempts == 0) 800L else 2500L)
            val url = browser.url.orEmpty()
            if (!url.startsWith("https://kick.com/")) {
                waitingForCookie = 0
                continue
            }
            val cookies = CookieManager.getInstance().getCookie("https://kick.com")
            if (cookies.isNullOrEmpty() || cookies.split(';').none { it.trim().startsWith("session_token=") }) {
                if (++waitingForCookie >= 20) break
                continue
            }
            if (kick.verify()) {
                withContext(Dispatchers.IO) { CookieManager.getInstance().flush() }
                close()
                return@LaunchedEffect
            }
            attempts++
        }
        failed = true
    }
}
