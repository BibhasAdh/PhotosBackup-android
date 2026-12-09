package com.g8row.photosbackup.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

private const val SETUP_URL = "https://accounts.google.com/EmbeddedSetup"

// A WebView's default user agent carries a "wv" token that Google's "this
// browser may not be secure" check keys on. A plain Chrome Mobile UA behaves
// like the real browser, which is the configuration the iOS app relies on too.
private const val CHROME_UA =
    "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/124.0.0.0 Mobile Safari/537.36"

@Composable
fun WelcomeScreen(vm: AppViewModel) {
    var signingIn by remember { mutableStateOf(false) }
    val connecting by vm.connecting.collectAsState()
    val message by vm.connectMessage.collectAsState()

    if (signingIn && !connecting) {
        BackHandler { signingIn = false }
        GoogleSignInScreen(
            onToken = { token ->
                signingIn = false
                vm.onTokenCaptured(token)
            },
            onCancel = { signingIn = false },
        )
        return
    }

    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("PhotosBackup", style = MaterialTheme.typography.headlineLarge)
            Text(
                "Back up your photos and videos to Google Photos. Sign in with your Google account to start.",
                style = MaterialTheme.typography.bodyLarge,
            )
            if (connecting) {
                CircularProgressIndicator()
                Text(message ?: "")
            } else {
                Button(onClick = { vm.clearConnectMessage(); signingIn = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Connect Google account")
                }
                message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

/**
 * Hosts Google's `EmbeddedSetup` flow in a WebView the app owns, then reads the
 * HttpOnly `oauth_token` cookie from that view's cookie jar. Android's
 * CookieManager returns HttpOnly cookies, so no extension or handoff is needed.
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GoogleSignInScreen(onToken: (String) -> Unit, onCancel: () -> Unit) {
    var captured by remember { mutableStateOf(false) }

    // The cookie is set by an HTTP header after "I agree", with no page event to
    // hook, so poll the jar the way the iOS build polls its cookie store.
    LaunchedEffect(Unit) {
        while (!captured) {
            delay(600)
            val raw = CookieManager.getInstance().getCookie("https://accounts.google.com") ?: continue
            val value = raw.split(";").map { it.trim() }
                .firstOrNull { it.startsWith("oauth_token=") }
                ?.substringAfter("=")
            if (!value.isNullOrEmpty()) {
                captured = true
                onToken(value)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Connect Google account") },
                actions = { TextButton(onClick = onCancel) { Text("Cancel") } },
            )
        },
    ) { padding ->
        AndroidView(
            modifier = Modifier.padding(padding).fillMaxSize(),
            factory = { context ->
                // Start from a clean jar so a stale session never leaks in, and
                // leave nothing behind when the view is destroyed.
                val cookies = CookieManager.getInstance()
                cookies.removeAllCookies(null)
                cookies.setAcceptCookie(true)
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.userAgentString = CHROME_UA
                    cookies.setAcceptThirdPartyCookies(this, true)
                    webViewClient = WebViewClient()
                    loadUrl(SETUP_URL)
                }
            },
            onRelease = { view ->
                view.destroy()
                CookieManager.getInstance().removeAllCookies(null)
                WebStorage.getInstance().deleteAllData()
            },
        )
    }
}
