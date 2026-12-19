package com.grapedjuice.ytmrs

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.concurrent.atomic.AtomicBoolean

private const val GOOGLE_LOGIN_URL =
    "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F"
private const val YTM_HOME_URL = "https://music.youtube.com/"
private const val YT_HOME_URL = "https://www.youtube.com/"

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun GoogleLoginDialog(
    onDismiss: () -> Unit,
    onCookiesCaptured: (String) -> Unit,
) {
    val captured = remember { AtomicBoolean(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            topBar = {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Close")
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Sign in to YouTube Music",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        ) { padding ->
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                factory = { context ->
                    clearWebViewCookies()
                    WebView(context).apply {
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = settings.userAgentString.replace("; wv", "")
                        webViewClient = object : WebViewClient() {
                            private fun checkLanding(url: String?) {
                                if (url != null && url.startsWith(YTM_HOME_URL) && !captured.get()) {
                                    val merged = readMergedYouTubeCookies()
                                    if (hasAuthCookie(merged) && captured.compareAndSet(false, true)) {
                                        clearWebViewCookies()
                                        onCookiesCaptured(merged)
                                    }
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                checkLanding(url)
                            }

                            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                super.doUpdateVisitedHistory(view, url, isReload)
                                checkLanding(url)
                            }
                        }
                        loadUrl(GOOGLE_LOGIN_URL)
                    }
                },
                onRelease = { webView ->
                    webView.stopLoading()
                    webView.destroy()
                }
            )
        }
    }
}

private fun readMergedYouTubeCookies(): String {
    val cm = CookieManager.getInstance()
    cm.flush()
    val jar = linkedMapOf<String, String>()
    for (url in listOf(YT_HOME_URL, YTM_HOME_URL)) {
        val raw = cm.getCookie(url) ?: continue
        for (part in raw.split(';')) {
            val trimmed = part.trim()
            val eq = trimmed.indexOf('=')
            if (eq > 0) {
                val name = trimmed.substring(0, eq).trim()
                val value = trimmed.substring(eq + 1).trim()
                if (name.isNotEmpty()) {
                    jar[name] = value
                }
            }
        }
    }
    return jar.entries.joinToString("; ") { (k, v) -> "$k=$v" }
}

private fun hasAuthCookie(cookieHeader: String): Boolean {
    return cookieHeader.split(';').any { part ->
        val kv = part.trim()
        val eq = kv.indexOf('=')
        if (eq <= 0) return@any false
        val name = kv.substring(0, eq).trim()
        val value = kv.substring(eq + 1).trim()
        (name == "SAPISID" || name == "__Secure-1PAPISID") && value.isNotEmpty()
    }
}

internal fun clearWebViewCookies() {
    val cm = CookieManager.getInstance()
    cm.removeAllCookies(null)
    cm.flush()
}
