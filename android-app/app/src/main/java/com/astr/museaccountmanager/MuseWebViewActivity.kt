package com.astr.museaccountmanager

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
        val url = intent.getStringExtra(EXTRA_URL) ?: "https://muse.ai/"
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFFF7A18), background = Color(0xFF05060F), surface = Color(0xFF101827), onSurface = Color(0xFFF8FAFC))) {
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF05060F)) {
                    if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) || profileName.isBlank()) {
                        Column(modifier = Modifier.padding(24.dp)) {
                            Text("Profil WebView terpisah tidak tersedia", style = MaterialTheme.typography.titleLarge)
                            Text("Perangkat/WebView ini tidak mendukung MULTI_PROFILE, jadi jendela Muse tidak dibuka untuk mencegah sesi akun tercampur.")
                        }
                    } else {
                        var webView by remember { mutableStateOf<WebView?>(null) }
                        var progress by remember { mutableStateOf(0) }
                        var status by remember { mutableStateOf("Memuat muse.ai...") }
                        var errorText by remember { mutableStateOf<String?>(null) }
                        BackHandler {
                            val current = webView
                            if (current != null && current.canGoBack()) current.goBack() else finish()
                        }
                        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp).clip(RoundedCornerShape(22.dp)).background(Color.White.copy(alpha = 0.07f)).border(1.dp, Color(0xFFFF7A18).copy(alpha = 0.35f), RoundedCornerShape(22.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Brush.linearGradient(listOf(Color(0xFFFF7A18), Color(0xFFFFB020)))).padding(horizontal = 10.dp, vertical = 5.dp)) {
                                    Text("MUSE RESMI", color = Color(0xFF1B0E02), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(label, color = Color(0xFFF8FAFC), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(status, color = Color(0xFFA7B0C0), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Box(
                                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color.White.copy(alpha = 0.08f)).border(1.dp, Color(0xFFFF7A18).copy(alpha = 0.35f), RoundedCornerShape(999.dp)).clickable { errorText = null; webView?.reload() }.padding(horizontal = 12.dp, vertical = 7.dp),
                                ) { Text("RELOAD", color = Color(0xFFFFB020), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall) }
                            }
                            if (progress in 1..99) {
                                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp), color = Color(0xFFFF7A18))
                            }
                            Box(modifier = Modifier.fillMaxSize()) {
                                AndroidView(
                                    modifier = Modifier.fillMaxSize(),
                                    factory = { context ->
                                        ProfileStore.getInstance().getOrCreateProfile(profileName)
                                        WebView(context).also { view ->
                                            WebViewCompat.setProfile(view, profileName)
                                            view.layoutParams = ViewGroup.LayoutParams(
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                            )
                                            view.settings.javaScriptEnabled = true
                                            view.settings.domStorageEnabled = true
                                            view.settings.loadsImagesAutomatically = true
                                            view.settings.useWideViewPort = true
                                            view.settings.loadWithOverviewMode = true
                                            view.settings.setSupportZoom(true)
                                            view.settings.builtInZoomControls = true
                                            view.settings.displayZoomControls = false
                                            view.settings.textZoom = 100
                                            view.settings.cacheMode = WebSettings.LOAD_DEFAULT
                                            view.settings.javaScriptCanOpenWindowsAutomatically = true
                                            view.settings.setSupportMultipleWindows(true)
                                            view.settings.mediaPlaybackRequiresUserGesture = false
                                            view.settings.userAgentString = WebSettings.getDefaultUserAgent(context).replace("; wv", "")
                                            CookieManager.getInstance().setAcceptCookie(true)
                                            CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
                                            view.webViewClient = object : WebViewClient() {
                                                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                                    status = url?.let { Uri.parse(it).host ?: it } ?: "Memuat..."
                                                }
                                                override fun onPageFinished(view: WebView?, url: String?) {
                                                    status = url?.let { Uri.parse(it).host ?: it } ?: "Selesai"
                                                    CookieManager.getInstance().flush()
                                                    view?.evaluateJavascript("innerWidth+'x'+innerHeight+'|'+(document.body?document.body.innerText.length:0)+'|'+(document.body?document.body.scrollHeight:0)") { result ->
                                                        val parts = result?.trim('"')?.split('|').orEmpty()
                                                        val viewport = parts.getOrNull(0).orEmpty()
                                                        val length = parts.getOrNull(1)?.toIntOrNull() ?: 0
                                                        val scrollHeight = parts.getOrNull(2)?.toIntOrNull() ?: 0
                                                        val host = url?.let { Uri.parse(it).host ?: it } ?: "Selesai"
                                                        status = "$host • $viewport"
                                                        if (length < 5 || scrollHeight == 0 || viewport.endsWith("x0")) {
                                                            val webViewVersion = WebViewCompat.getCurrentWebViewPackage(context)?.versionName ?: "tidak diketahui"
                                                            errorText = "Halaman selesai dimuat tapi kosong (teks $length karakter, viewport $viewport, tinggi konten $scrollHeight). WebView versi $webViewVersion. Coba muat ulang; bila tetap kosong, WebView perangkat menolak merender muse.ai."
                                                        }
                                                    }
                                                }
                                                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                                    errorText = "Renderer WebView berhenti (crash=${detail?.didCrash()}). Muat ulang halaman."
                                                    return true
                                                }
                                                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                                                    if (request?.isForMainFrame == true) {
                                                        errorText = "Gagal memuat halaman: ${error?.description ?: "error tidak diketahui"}"
                                                    }
                                                }
                                            }
                                            view.webChromeClient = object : WebChromeClient() {
                                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                                    progress = newProgress
                                                }
                                                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                                    if (consoleMessage?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                                        status = "JS error: ${consoleMessage.message()}"
                                                    }
                                                    return true
                                                }
                                                override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
                                                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                                    transport.webView = view
                                                    resultMsg.sendToTarget()
                                                    return true
                                                }
                                            }
                                            view.loadUrl(url)
                                            webView = view
                                        }
                                    },
                                )
                                if (errorText != null) {
                                    Column(
                                        modifier = Modifier.fillMaxSize().background(Color(0xFF05060F)).padding(24.dp),
                                        verticalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        Text("Halaman tidak tampil", style = MaterialTheme.typography.titleLarge, color = Color(0xFFF8FAFC))
                                        Text(errorText.orEmpty(), color = Color(0xFFA7B0C0), style = MaterialTheme.typography.bodyLarge)
                                        Box(
                                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(listOf(Color(0xFFFF7A18), Color(0xFFFFB020)))).clickable { errorText = null; webView?.loadUrl(url) }.padding(vertical = 14.dp),
                                            contentAlignment = Alignment.Center,
                                        ) { Text("Muat ulang", color = Color(0xFF1B0E02), fontWeight = FontWeight.Bold) }
                                        Box(
                                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.07f)).border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(18.dp)).clickable { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.padding(vertical = 14.dp),
                                            contentAlignment = Alignment.Center,
                                        ) { Text("Buka di browser (sesi tidak terisolasi)", color = Color(0xFFF8FAFC), fontWeight = FontWeight.Bold) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
