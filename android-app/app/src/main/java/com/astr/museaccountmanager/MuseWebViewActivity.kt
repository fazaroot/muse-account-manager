package com.astr.museaccountmanager

import android.Manifest
import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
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
        const val EXTRA_RELOAD = "reload"
        private const val NOTIFICATION_CHANNEL_ID = "muse_replies"
        private const val REPLY_OBSERVER_JS = """
            (function(){
              if(window.__museAccountManagerObserver) return;
              window.__museAccountManagerObserver = true;
              function isGenerating(){
                var buttons = document.querySelectorAll('button');
                for(var i=0;i<buttons.length;i++){
                  var b = buttons[i];
                  var label = ((b.getAttribute('aria-label') || '') + ' ' + (b.textContent || '')).toLowerCase();
                  var visible = !!(b.offsetWidth || b.offsetHeight || b.getClientRects().length);
                  if(visible && (label.indexOf('stop') >= 0 || label.indexOf('berhenti') >= 0 || label.indexOf('hentikan') >= 0)) return true;
                }
                return false;
              }
              var wasGenerating = false;
              function check(){
                var now = isGenerating();
                if(wasGenerating && !now){
                  try { MuseAccountManager.onReplyFinished(); } catch(e) {}
                }
                wasGenerating = now;
              }
              try { new MutationObserver(check).observe(document.documentElement, {subtree:true, childList:true, attributes:true}); } catch(e) {}
              setInterval(check, 700);
              check();
            })();
        """
    }

    private var activityResumed = true
    private var bridgeProfileName = ""
    private var currentWebView: WebView? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private val fileChooserLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        filePathCallback?.onReceiveValue(uris)
        filePathCallback = null
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
    }

    override fun onPause() {
        activityResumed = false
        super.onPause()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(NOTIFICATION_CHANNEL_ID, "Balasan Muse", NotificationManager.IMPORTANCE_DEFAULT)
        channel.description = "Notifikasi saat Muse selesai menjawab"
        manager.createNotificationChannel(channel)
    }

    private fun handleReplyFinished() {
        val host = currentWebView?.url?.let { Uri.parse(it).host }
        if (host != "muse.ai") return
        val db = AccountDb(this)
        val account = db.recordReplyFinished(bridgeProfileName, activityResumed) ?: return
        if (!activityResumed && !account.muted) {
            showReplyNotification(account, db.accounts().sumOf { it.unreadCount })
        }
    }

    private fun showReplyNotification(account: Account, totalUnread: Int) {
        val intent = Intent(this, MuseWebViewActivity::class.java).apply {
            putExtra(EXTRA_PROFILE, account.profileName)
            putExtra(EXTRA_LABEL, account.label)
            putExtra(EXTRA_URL, "https://muse.ai/")
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            account.profileName.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(account.label)
            .setContentText("Muse selesai menjawab")
            .setNumber(totalUnread)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        getSystemService(NotificationManager::class.java).notify(account.profileName.hashCode(), notification)
    }

    private fun handleDownload(url: String, contentDisposition: String?, mimeType: String?) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            Toast.makeText(this, "Download blob/data belum didukung", Toast.LENGTH_LONG).show()
            return
        }
        val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
        val request = DownloadManager.Request(Uri.parse(url))
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        if (!mimeType.isNullOrBlank()) request.setMimeType(mimeType)
        runCatching { (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request) }
            .onSuccess { Toast.makeText(this, "Download dimulai: $fileName", Toast.LENGTH_SHORT).show() }
            .onFailure { Toast.makeText(this, "Download gagal dimulai", Toast.LENGTH_LONG).show() }
    }

    inner class ReplyBridge {
        @JavascriptInterface
        fun onReplyFinished() {
            runOnUiThread { handleReplyFinished() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val profileName = intent.getStringExtra(EXTRA_PROFILE).orEmpty()
        val label = intent.getStringExtra(EXTRA_LABEL).orEmpty()
        val url = intent.getStringExtra(EXTRA_URL) ?: "https://muse.ai/"
        val reload = intent.getBooleanExtra(EXTRA_RELOAD, false)
        bridgeProfileName = profileName
        createNotificationChannel()
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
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
                        val dockDb = remember { AccountDb(this@MuseWebViewActivity) }
                        var dockAccounts by remember { mutableStateOf(dockDb.accounts()) }
                        var detectedTitle by remember { mutableStateOf<String?>(null) }
                        LaunchedEffect(detectedTitle) {
                            val title = detectedTitle ?: return@LaunchedEffect
                            dockDb.setDetectedName(profileName, title)
                            dockAccounts = dockDb.accounts()
                        }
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
                                            view.addJavascriptInterface(ReplyBridge(), "MuseAccountManager")
                                            view.setDownloadListener { downloadUrl, _, contentDisposition, mimeType, _ ->
                                                handleDownload(downloadUrl, contentDisposition, mimeType)
                                            }
                                            if (reload) view.clearCache(true)
                                            CookieManager.getInstance().setAcceptCookie(true)
                                            CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
                                            view.webViewClient = object : WebViewClient() {
                                                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                                    status = url?.let { Uri.parse(it).host ?: it } ?: "Memuat..."
                                                }
                                                override fun onPageFinished(view: WebView?, url: String?) {
                                                    status = url?.let { Uri.parse(it).host ?: it } ?: "Selesai"
                                                    CookieManager.getInstance().flush()
                                                    if (url?.let { Uri.parse(it).host } == "muse.ai") {
                                                        view?.evaluateJavascript(REPLY_OBSERVER_JS, null)
                                                    }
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
                                                override fun onReceivedTitle(view: WebView?, title: String?) {
                                                    if (view?.url?.let { Uri.parse(it).host } == "muse.ai") detectedTitle = title
                                                }
                                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                                    progress = newProgress
                                                }
                                                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                                    if (consoleMessage?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                                        status = "JS error: ${consoleMessage.message()}"
                                                    }
                                                    return true
                                                }
                                                override fun onShowFileChooser(webView: WebView?, filePathCallback: ValueCallback<Array<Uri>>?, fileChooserParams: FileChooserParams?): Boolean {
                                                    this@MuseWebViewActivity.filePathCallback?.onReceiveValue(null)
                                                    this@MuseWebViewActivity.filePathCallback = filePathCallback
                                                    val intent = fileChooserParams?.createIntent()
                                                    if (intent == null) {
                                                        this@MuseWebViewActivity.filePathCallback = null
                                                        return false
                                                    }
                                                    return try {
                                                        fileChooserLauncher.launch(intent)
                                                        true
                                                    } catch (_: Exception) {
                                                        this@MuseWebViewActivity.filePathCallback = null
                                                        false
                                                    }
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
                                            currentWebView = view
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
                                FloatingDock(
                                    accounts = dockAccounts,
                                    currentProfile = profileName,
                                    db = dockDb,
                                    onSwitch = { account ->
                                        dockDb.markOpened(account.id)
                                        dockDb.setActive(account.id)
                                        startActivity(Intent(this@MuseWebViewActivity, MuseWebViewActivity::class.java).apply {
                                            putExtra(EXTRA_PROFILE, account.profileName)
                                            putExtra(EXTRA_LABEL, account.label)
                                            putExtra(EXTRA_URL, "https://muse.ai/")
                                        })
                                        finish()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun accountInitials(label: String): String =
    label.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2)
        .joinToString("") { it.first().uppercase() }.ifEmpty { "M" }

@androidx.compose.runtime.Composable
fun FloatingDock(
    accounts: List<Account>,
    currentProfile: String,
    db: AccountDb,
    onSwitch: (Account) -> Unit,
) {
    val density = LocalDensity.current
    var container by remember { mutableStateOf(IntSize.Zero) }
    var hidden by remember { mutableStateOf(db.setting("dock_hidden") == "1") }
    var panelOpen by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    // Posisi sebagai fraksi 0..1 dari area bebas, tersimpan antar sesi.
    var fracX by remember { mutableStateOf(db.setting("dock_frac_x")?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f) }
    var fracY by remember { mutableStateOf(db.setting("dock_frac_y")?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 0.45f) }
    val dockSizePx = with(density) { 54.dp.roundToPx() }
    val marginPx = with(density) { 10.dp.roundToPx() }
    val freeX = (container.width - dockSizePx - marginPx * 2).coerceAtLeast(0)
    val freeY = (container.height - dockSizePx - marginPx * 2).coerceAtLeast(0)
    val current = accounts.firstOrNull { it.profileName == currentProfile }

    Box(modifier = Modifier.fillMaxSize().onSizeChanged { container = it }) {
        if (container.width == 0) return@Box
        if (hidden) {
            // Tab tepi kecil untuk menampilkan dock lagi.
            Box(
                modifier = Modifier
                    .offset { IntOffset(if (fracX > 0.5f) container.width - marginPx - with(density) { 18.dp.roundToPx() } else marginPx, marginPx + (fracY * freeY).toInt()) }
                    .size(width = 18.dp, height = 54.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFF101827).copy(alpha = 0.92f))
                    .border(1.dp, Color(0xFFFF7A18).copy(alpha = 0.55f), RoundedCornerShape(999.dp))
                    .clickable {
                        hidden = false
                        db.setSetting("dock_hidden", "0")
                    },
                contentAlignment = Alignment.Center,
            ) { Text(if (fracX > 0.5f) "‹" else "›", color = Color(0xFFFFB020), fontWeight = FontWeight.Bold) }
            return@Box
        }

        // Panel daftar akun.
        AnimatedVisibility(
            visible = panelOpen,
            enter = fadeIn() + scaleIn(initialScale = 0.92f),
            exit = fadeOut() + scaleOut(targetScale = 0.92f),
            modifier = Modifier
                .offset {
                    val panelW = with(density) { 248.dp.roundToPx() }
                    val x = if (fracX > 0.5f) container.width - marginPx - panelW else marginPx
                    val y = (marginPx + (fracY * freeY).toInt() - with(density) { 40.dp.roundToPx() })
                        .coerceIn(marginPx, (container.height - with(density) { 320.dp.roundToPx() }).coerceAtLeast(marginPx))
                    IntOffset(x, y)
                },
        ) {
            Column(
                modifier = Modifier
                    .width(248.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFF0B1220).copy(alpha = 0.97f))
                    .border(1.dp, Color(0xFFFF7A18).copy(alpha = 0.4f), RoundedCornerShape(22.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Ganti akun", color = Color(0xFFF8FAFC), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(
                        "Sembunyikan",
                        color = Color(0xFFA7B0C0),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable {
                            panelOpen = false
                            hidden = true
                            db.setSetting("dock_hidden", "1")
                        }.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Column(
                    modifier = Modifier.heightIn(max = 264.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    accounts.forEach { account ->
                        val active = account.profileName == currentProfile
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                .background(if (active) Color(0xFFFF7A18).copy(alpha = 0.16f) else Color.White.copy(alpha = 0.05f))
                                .border(1.dp, if (active) Color(0xFFFF7A18).copy(alpha = 0.6f) else Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                                .clickable {
                                    panelOpen = false
                                    if (!active) onSwitch(account)
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier.size(38.dp).clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(Color(0xFFFF7A18), Color(0xFFFFB020)))),
                                contentAlignment = Alignment.Center,
                            ) { Text(accountInitials(account.label), color = Color(0xFF1B0E02), fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.labelMedium) }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(account.label, color = Color(0xFFF8FAFC), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    account.detectedName ?: sessionLabel(account.sessionStatus),
                                    color = Color(0xFFA7B0C0),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (account.unreadCount > 0) {
                                Box(modifier = Modifier.clip(CircleShape).background(Color(0xFF22C55E)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                                    Text(account.unreadCount.coerceAtMost(99).toString(), color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                }
                            }
                            if (active) Text("●", color = Color(0xFFFFB020), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (accounts.isEmpty()) {
                        Text("Belum ada akun lain", color = Color(0xFFA7B0C0), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        // Tombol dock melayang: ketuk buka panel, geser untuk pindah, menempel tepi saat dilepas.
        Box(
            modifier = Modifier
                .offset { IntOffset(marginPx + (fracX * freeX).toInt(), marginPx + (fracY * freeY).toInt()) }
                .size(54.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Color(0xFFFF7A18), Color(0xFFFFB020))))
                .border(2.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                .pointerInput(freeX, freeY) {
                    detectDragGestures(
                        onDragStart = { dragging = true },
                        onDragEnd = {
                            dragging = false
                            fracX = if (fracX > 0.5f) 1f else 0f
                            db.setSetting("dock_frac_x", fracX.toString())
                            db.setSetting("dock_frac_y", fracY.toString())
                        },
                        onDragCancel = { dragging = false },
                    ) { change, dragAmount ->
                        change.consume()
                        if (freeX > 0) fracX = (fracX + dragAmount.x / freeX).coerceIn(0f, 1f)
                        if (freeY > 0) fracY = (fracY + dragAmount.y / freeY).coerceIn(0f, 1f)
                    }
                }
                .clickable { if (!dragging) panelOpen = !panelOpen },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(accountInitials(current?.label ?: "M"), color = Color(0xFF1B0E02), fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleSmall)
                Text("DOCK", color = Color(0xFF1B0E02).copy(alpha = 0.75f), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
