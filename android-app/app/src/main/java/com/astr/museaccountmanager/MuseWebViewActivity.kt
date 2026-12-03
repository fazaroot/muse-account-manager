package com.astr.museaccountmanager

import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

class MuseWebViewActivity : ComponentActivity() {
    companion object {
        const val EXTRA_PROFILE = "profile"
        const val EXTRA_LABEL = "label"
        const val EXTRA_URL = "url"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val profileName = intent.getStringExtra(EXTRA_PROFILE).orEmpty()
        val label = intent.getStringExtra(EXTRA_LABEL).orEmpty()
        val url = intent.getStringExtra(EXTRA_URL) ?: "https://muse.ai"
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) || profileName.isBlank()) {
                        Column(modifier = Modifier.padding(24.dp)) {
                            Text("Profil WebView terpisah tidak tersedia", style = MaterialTheme.typography.titleLarge)
                            Text("Perangkat/WebView ini tidak mendukung MULTI_PROFILE, jadi jendela Muse tidak dibuka untuk mencegah sesi akun tercampur.")
                        }
                    } else {
                        var webView by remember { mutableStateOf<WebView?>(null) }
                        BackHandler {
                            val current = webView
                            if (current != null && current.canGoBack()) current.goBack() else finish()
                        }
                        Column(modifier = Modifier.fillMaxSize()) {
                            Text("Muse resmi • $label", modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.titleMedium)
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { context ->
                                    ProfileStore.getInstance().getOrCreateProfile(profileName)
                                    WebView(context).also { view ->
                                        WebViewCompat.setProfile(view, profileName)
                                        view.settings.javaScriptEnabled = true
                                        view.settings.domStorageEnabled = true
                                        view.settings.loadsImagesAutomatically = true
                                        view.webViewClient = WebViewClient()
                                        view.webChromeClient = WebChromeClient()
                                        CookieManager.getInstance().setAcceptCookie(true)
                                        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
                                        view.loadUrl(url)
                                        webView = view
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
