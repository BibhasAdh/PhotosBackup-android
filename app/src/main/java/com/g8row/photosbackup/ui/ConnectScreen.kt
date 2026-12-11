package com.g8row.photosbackup.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.g8row.photosbackup.ui.theme.StatusBarIcons
import com.g8row.photosbackup.ui.theme.heroBrush
import kotlinx.coroutines.delay

private const val SETUP_URL = "https://accounts.google.com/EmbeddedSetup"

// A WebView's default user agent carries a "wv" token that Google's "this
// browser may not be secure" check keys on. A plain Chrome Mobile UA behaves
// like the real browser, which is the configuration the iOS app relies on too.
private const val CHROME_UA =
    "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/124.0.0.0 Mobile Safari/537.36"

@Composable
private fun Feature(icon: ImageVector, title: String, detail: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.78f))
        }
    }
}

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

    StatusBarIcons(darkIcons = false)
    Box(Modifier.fillMaxSize().background(heroBrush())) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                .padding(horizontal = 28.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Spacer(Modifier.height(32.dp))
            Box(
                Modifier.size(104.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(76.dp).clip(CircleShape).background(Color.White),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.CloudUpload, null,
                        tint = Color(0xFF0B57D0), modifier = Modifier.size(42.dp),
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
            Text("PhotosBackup", style = MaterialTheme.typography.displayMedium, color = Color.White)
            Spacer(Modifier.height(8.dp))
            Text(
                "Your photos and videos, safely in Google Photos.",
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White.copy(alpha = 0.85f),
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(40.dp))
            Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
                Feature(Icons.Rounded.PhotoLibrary, "Original quality", "Full-resolution files, with location kept.")
                Feature(Icons.Rounded.Schedule, "Runs on its own", "Backs up in the background, on Wi-Fi or charging.")
                Feature(Icons.Rounded.Lock, "Stays on your device", "Your sign-in is encrypted with the Android Keystore.")
            }

          }
            Spacer(Modifier.height(24.dp))

            if (connecting) {
                CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp)
                Spacer(Modifier.height(14.dp))
                Text(message ?: "", color = Color.White, style = MaterialTheme.typography.bodyMedium)
            } else {
                message?.let {
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                            .background(Color.Black.copy(alpha = 0.25f)).padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.ErrorOutline, null, tint = Color.White)
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                    }
                    Spacer(Modifier.height(16.dp))
                }
                Button(
                    onClick = { vm.clearConnectMessage(); signingIn = true },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0B57D0)),
                ) {
                    Text("Connect Google account", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "Uses Google's private mobile API. Use it on your own account.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center,
                )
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
    var loading by remember { mutableStateOf(true) }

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

    StatusBarIcons(darkIcons = !androidx.compose.foundation.isSystemInDarkTheme())
    Scaffold(
        topBar = {
            Column {
                CenterAlignedTopAppBar(
                    title = { Text("Connect Google account", style = MaterialTheme.typography.titleMedium) },
                    navigationIcon = {
                        IconButton(onClick = onCancel) { Icon(Icons.Rounded.Close, contentDescription = "Cancel") }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                )
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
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
                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            loading = true
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            loading = false
                        }
                    }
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
