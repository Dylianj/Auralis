package com.example.ui.screens

import android.annotation.SuppressLint
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.remote.InnerTubeParser
import com.example.ui.components.AuralisPrimaryButton
import com.example.ui.components.AuralisSecondaryButton

private const val YTM_HOME_URL = "https://music.youtube.com"
private const val YTM_SIGN_IN_URL =
    "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F"

private fun isAllowedAuthHost(uri: Uri?): Boolean {
    if (uri == null || uri.scheme != "https") return false
    val host = uri.host?.lowercase() ?: return false
    return host == "music.youtube.com" ||
        host.endsWith(".youtube.com") ||
        host == "youtube.com" ||
        host.endsWith(".google.com") ||
        host == "google.com" ||
        host.endsWith(".gstatic.com") ||
        host.endsWith(".googleapis.com")
}

/**
 * In-app WebView sign-in dialog restricted to Google / YouTube HTTPS origins.
 * Handles renderer process termination gracefully and destroys the WebView cleanly on dismiss.
 * Never logs cookie or header values.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeLoginDialog(
    onDismiss: () -> Unit,
    onCookiesCaptured: (String) -> Unit,
) {
    var isLoading by remember { mutableStateOf(true) }
    var sessionReady by remember { mutableStateOf(false) }
    var renderError by remember { mutableStateOf<String?>(null) }
    var webViewVersion by remember { mutableIntStateOf(0) }
    var activeWebView by remember { mutableStateOf<WebView?>(null) }

    val crashedMessage = stringResource(R.string.ytm_login_renderer_crashed)
    val killedMessage = stringResource(R.string.ytm_login_renderer_killed)

    DisposableEffect(activeWebView) {
        val webView = activeWebView
        onDispose {
            if (webView != null) {
                destroyWebViewSafely(webView)
                if (activeWebView === webView) {
                    activeWebView = null
                }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("ytm_login_close_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cancel),
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Text(
                        text = stringResource(R.string.ytm_login_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                    AuralisPrimaryButton(
                        text = stringResource(R.string.ytm_login_save),
                        enabled = sessionReady && renderError == null,
                        onClick = {
                            val cookies = CookieManager.getInstance().getCookie(YTM_HOME_URL).orEmpty()
                            if (cookies.isNotBlank() && InnerTubeParser.extractSapisid(cookies) != null) {
                                onCookiesCaptured(cookies)
                            }
                        },
                        testTag = "ytm_login_save_btn",
                    )
                }

                if (isLoading && renderError == null) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                val currentError = renderError
                if (currentError != null) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(48.dp),
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.ytm_login_renderer_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = currentError,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(24.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            AuralisSecondaryButton(
                                text = stringResource(R.string.cancel),
                                onClick = onDismiss,
                                testTag = "ytm_login_error_close_btn",
                            )
                            AuralisPrimaryButton(
                                text = stringResource(R.string.retry),
                                icon = Icons.Rounded.Refresh,
                                onClick = {
                                    renderError = null
                                    isLoading = true
                                    sessionReady = false
                                    webViewVersion++
                                },
                                testTag = "ytm_login_retry_btn",
                            )
                        }
                    }
                } else {
                    key(webViewVersion) {
                        AndroidView(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            factory = { context ->
                                WebView(context).apply {
                                    settings.apply {
                                        javaScriptEnabled = true
                                        domStorageEnabled = true
                                        allowFileAccess = false
                                        allowContentAccess = false
                                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                        databaseEnabled = false
                                    }
                                    val cookieManager = CookieManager.getInstance()
                                    cookieManager.setAcceptCookie(true)
                                    cookieManager.setAcceptThirdPartyCookies(this, true)

                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                        ): Boolean {
                                            return !isAllowedAuthHost(request?.url)
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            if (renderError != null) return
                                            isLoading = false
                                            val cookies = cookieManager.getCookie(YTM_HOME_URL).orEmpty()
                                            val authenticated = cookies.isNotBlank() &&
                                                InnerTubeParser.extractSapisid(cookies) != null
                                            sessionReady = authenticated
                                            if (authenticated && url?.startsWith(YTM_HOME_URL) == true) {
                                                onCookiesCaptured(cookies)
                                            }
                                        }

                                        override fun onRenderProcessGone(
                                            view: WebView?,
                                            detail: RenderProcessGoneDetail?,
                                        ): Boolean {
                                            isLoading = false
                                            sessionReady = false
                                            renderError = if (detail?.didCrash() == true) {
                                                crashedMessage
                                            } else {
                                                killedMessage
                                            }
                                            if (view != null) {
                                                destroyWebViewSafely(view)
                                                if (activeWebView === view) {
                                                    activeWebView = null
                                                }
                                            }
                                            return true
                                        }
                                    }
                                    activeWebView = this
                                    loadUrl(YTM_SIGN_IN_URL)
                                }
                            },
                            onRelease = { view ->
                                destroyWebViewSafely(view)
                                if (activeWebView === view) {
                                    activeWebView = null
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun destroyWebViewSafely(webView: WebView) {
    try {
        webView.stopLoading()
    } catch (_: IllegalStateException) {
        // Renderer may already be torn down.
    }
    try {
        webView.webChromeClient = null
        webView.webViewClient = WebViewClient()
    } catch (_: IllegalStateException) {
        // Renderer may already be torn down.
    }
    (webView.parent as? ViewGroup)?.removeView(webView)
    try {
        webView.removeAllViews()
        webView.destroy()
    } catch (_: IllegalStateException) {
        // WebView already destroyed.
    }
}
