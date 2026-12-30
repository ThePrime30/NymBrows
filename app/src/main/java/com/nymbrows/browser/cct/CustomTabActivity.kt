package com.nymbrows.browser.cct

import com.nymbrows.browser.core.evalJs
import com.nymbrows.browser.ui.isRedirectCompat
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsCallback
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.customtabs.CustomTabsSessionToken
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import com.nymbrows.browser.MainActivity
import com.nymbrows.browser.NymApp
import com.nymbrows.browser.browser.ExternalLinks
import com.nymbrows.browser.browser.LegacyRequest
import com.nymbrows.browser.browser.NymWebView
import com.nymbrows.browser.core.AdBlocker
import com.nymbrows.browser.core.AuthHosts
import com.nymbrows.browser.core.DisplayRate
import com.nymbrows.browser.core.UrlUtil
import com.nymbrows.browser.core.UserAgents
import com.nymbrows.browser.ui.FpsOverlay
import com.nymbrows.browser.ui.GoogleBlockedBanner
import com.nymbrows.browser.ui.NymTheme

/**
 * Compact Custom Tab: a slim top bar (close, title, lock + domain, menu), no floating bottom bar, and the
 * page laid out below the bar inside the safe area, so nothing on the page (e.g. a login's Cancel button)
 * is ever covered, in portrait or landscape. Runs in the calling app's task: closing it, or the login
 * handing control back to the app (custom scheme / intent:// / app link), returns straight to that app.
 */
class CustomTabActivity : ComponentActivity() {
    private val app by lazy { NymApp.get(this) }
    /** WebViews: the page, plus pop-up windows (OAuth pop-ups) stacked on top. */
    val stack = mutableStateListOf<NymWebView>()
    var url by mutableStateOf("")
    var title by mutableStateOf("")
    var pageProgress by mutableIntStateOf(0)
    var loading by mutableStateOf(false)
    var googleBlocked by mutableStateOf(false)
    var barColor: Int? = null; private set
    private var lastGoogleUrl: String? = null
    private var session: CustomTabsSessionToken? = null
    private var fileCb: ValueCallback<Array<Uri>>? = null

    private val fileChooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val cb = fileCb; fileCb = null
        cb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res.resultCode, res.data))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Follow the calling app: a landscape game keeps its login landscape.
        if (runCatching { intent.getBooleanExtra(EXTRA_LANDSCAPE, false) }.getOrDefault(false)) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val start = intent.dataString
        if (start == null) { finish(); return }
        readIntent(intent)
        val wv = createWebView()
        stack.add(wv)
        url = start; title = UrlUtil.display(start)
        UserAgents.applyFor(this, wv.settings, start, false)
        wv.loadUrl(start)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { back() }
        })
        setContent { NymTheme(app.settings) { CustomTabScreen(this) } }
    }

    private fun readIntent(i: Intent) {
        session = runCatching { CustomTabsSessionToken.getSessionTokenFromIntent(i) }.getOrNull()
        barColor = runCatching { if (i.hasExtra(CustomTabsIntent.EXTRA_TOOLBAR_COLOR)) i.getIntExtra(CustomTabsIntent.EXTRA_TOOLBAR_COLOR, 0) else null }.getOrNull()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val u = intent.dataString ?: return
        readIntent(intent)
        while (stack.size > 1) closeTop()
        stack.firstOrNull()?.let { w -> UserAgents.applyFor(this, w.settings, u, false); w.loadUrl(u) }
    }

    private fun notify(event: Int) {
        runCatching { session?.callback?.onNavigationEvent(event, null) }
    }

    override fun onResume() {
        super.onResume()
        stack.firstOrNull()?.resumeTimers() // timers are process-wide; the main window may have paused them
        stack.forEach { it.onResume() }
        DisplayRate.apply(this, app.settings.refreshRate)
        notify(CustomTabsCallback.TAB_SHOWN)
    }

    override fun onPause() {
        super.onPause()
        notify(CustomTabsCallback.TAB_HIDDEN)
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        stack.forEach { (it.parent as? ViewGroup)?.removeView(it); it.stopLoading(); it.destroy() }
        stack.clear()
        super.onDestroy()
    }

    fun back() {
        val top = stack.lastOrNull() ?: run { finish(); return }
        when {
            top.canGoBack() -> top.goBack()
            stack.size > 1 -> closeTop()
            else -> finish()
        }
    }

    private fun closeTop() {
        val w = stack.removeLastOrNull() ?: return
        (w.parent as? ViewGroup)?.removeView(w)
        w.destroy()
        stack.lastOrNull()?.let { url = it.url ?: url; title = it.title ?: title }
    }

    /** Another app took over (the login returned to its app): close this tab, back to the caller. */
    private fun handedOff() {
        notify(CustomTabsCallback.NAVIGATION_FINISHED)
        finish()
    }

    fun openInBrowser() {
        val u = stack.lastOrNull()?.url ?: url
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u), this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }

    fun copyLink() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("link", url))
        Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show()
    }

    fun share() {
        runCatching { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), "Share link")) }
    }

    fun reload() { stack.lastOrNull()?.reload() }

    fun signInViaSystem() {
        val target = lastGoogleUrl ?: url
        if (!ExternalLinks.openInSystemCustomTab(this, target))
            Toast.makeText(this, "No other browser with Custom Tabs is installed", Toast.LENGTH_LONG).show()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): NymWebView {
        val wv = NymWebView(this)
        wv.layoutParams = ViewGroup.LayoutParams(-1, -1)
        val s = wv.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.setSupportMultipleWindows(true)
        s.javaScriptCanOpenWindowsAutomatically = true
        s.mediaPlaybackRequiresUserGesture = true
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.setSupportZoom(true); s.builtInZoomControls = true; s.displayZoomControls = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.allowFileAccess = false
        s.textZoom = app.settings.textZoom
        if (!com.nymbrows.browser.core.SafeMode.session) runCatching {
            if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.SAFE_BROWSING_ENABLE))
                androidx.webkit.WebSettingsCompat.setSafeBrowsingEnabled(s, true)
        }
        UserAgents.applyFor(this, s, null, false)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        wv.webViewClient = Client()
        wv.webChromeClient = Chrome()
        wv.setDownloadListener { u, ua, cd, mime, _ -> download(u, ua, cd, mime) }
        return wv
    }

    private fun download(u: String, ua: String?, cd: String?, mime: String?) {
        if (!u.startsWith("http")) { Toast.makeText(this, "This file can't be downloaded directly", Toast.LENGTH_SHORT).show(); return }
        runCatching {
            val name = URLUtil.guessFileName(u, cd, mime)
            val req = DownloadManager.Request(Uri.parse(u)).setTitle(name)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            ua?.let { req.addRequestHeader("User-Agent", it) }
            CookieManager.getInstance().getCookie(u)?.let { req.addRequestHeader("Cookie", it) }
            (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
            Toast.makeText(this, "Downloading $name", Toast.LENGTH_SHORT).show()
        }
    }

    private fun siteOf(u: String?): String? {
        val h = UrlUtil.host(u)?.lowercase() ?: return null
        val p = h.split('.')
        return if (p.size > 2 && p[p.size - 2].length <= 3) p.takeLast(3).joinToString(".") else p.takeLast(2).joinToString(".")
    }

    @Volatile private var pageUrl: String? = null

    private inner class Client : WebViewClient() {
        @Deprecated("API 23 only")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
            if (android.os.Build.VERSION.SDK_INT < 24) shouldOverrideUrlLoading(view, LegacyRequest(url)) else false

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val u = request.url.toString()
            // Custom app schemes, intent://, market:, fb…://, twitterkit-…:// (also after a server 302).
            if (ExternalLinks.isExternalScheme(u)) {
                val automatic = request.isRedirectCompat() || !request.hasGesture() || AuthHosts.isSignIn(view.url)
                return ExternalLinks.open(this@CustomTabActivity, u, { view.loadUrl(it) }, { if (automatic) handedOff() })
            }
            // https app link of another app (e.g. the game's OAuth callback page) leaving the current site.
            if (request.isForMainFrame && view.url != null && siteOf(u) != siteOf(view.url) &&
                ExternalLinks.openAppLink(this@CustomTabActivity, u)) {
                if (request.isRedirectCompat() || !request.hasGesture()) handedOff()
                return true
            }
            // Native WebView UA everywhere, Chrome-like UA only on Google sign-in: switch before the request goes out.
            if (request.isForMainFrame && u.startsWith("http") && UserAgents.applyFor(this@CustomTabActivity, view.settings, u, false) &&
                (request.method ?: "GET").equals("GET", true)) {
                view.loadUrl(u); return true
            }
            return false
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val u = request.url.toString()
            if (request.isForMainFrame || !u.startsWith("http")) return null
            val page = pageUrl
            if (AuthHosts.isTrusted(page) || AuthHosts.isTrusted(u)) return null // never touch sign-in / trusted sites
            if (AuthHosts.isGoogle(page)) return null // Google: as a stock WebView (1.5.4)
            val s = app.settings
            val host = UrlUtil.host(page)
            if (!s.isShieldOn(host)) return null
            return if (AdBlocker.match(u, host, s.adBlock, s.trackerBlock) != null) AdBlocker.emptyResponse() else null
        }

        override fun onPageStarted(view: WebView, u: String, favicon: Bitmap?) {
            if (ExternalLinks.isExternalScheme(u)) {
                view.stopLoading()
                ExternalLinks.open(this@CustomTabActivity, u, { view.loadUrl(it) }, { handedOff() })
                return
            }
            pageUrl = u
            if (u.startsWith("http")) UserAgents.applyFor(this@CustomTabActivity, view.settings, u, false)
            if (view === stack.lastOrNull()) { url = u; loading = true }
            googleBlocked = AuthHosts.isGoogleRejected(u)
            if (AuthHosts.isGoogleSignIn(u) && !googleBlocked) lastGoogleUrl = u
            notify(CustomTabsCallback.NAVIGATION_STARTED)
        }

        override fun onPageFinished(view: WebView, u: String) {
            if (view === stack.lastOrNull()) { loading = false; pageProgress = 100; view.title?.takeIf { it.isNotBlank() }?.let { title = it } }
            notify(CustomTabsCallback.NAVIGATION_FINISHED)
            if (AuthHosts.isGoogleSignIn(u)) checkGoogleBlocked(view)
        }

        override fun doUpdateVisitedHistory(view: WebView, u: String, isReload: Boolean) {
            pageUrl = u
            if (view === stack.lastOrNull()) url = u
            if (AuthHosts.isGoogleSignIn(u)) { if (AuthHosts.isGoogleRejected(u)) googleBlocked = true; view.postDelayed({ checkGoogleBlocked(view) }, 1200) }
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            val u = request.url.toString()
            // A 302 to an app scheme some WebView versions turn into ERR_UNKNOWN_URL_SCHEME.
            if (ExternalLinks.isExternalScheme(u)) {
                if (view.canGoBack()) view.goBack() else view.stopLoading()
                ExternalLinks.open(this@CustomTabActivity, u, { view.loadUrl(it) }, { handedOff() })
            } else notify(CustomTabsCallback.NAVIGATION_FAILED)
        }

        override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) {
            handler.cancel()
            Toast.makeText(this@CustomTabActivity, "Blocked: this site's security certificate isn't valid", Toast.LENGTH_SHORT).show()
        }

        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
            Toast.makeText(this@CustomTabActivity, "Page crashed", Toast.LENGTH_SHORT).show()
            stack.remove(view); (view.parent as? ViewGroup)?.removeView(view); view.destroy()
            if (stack.isEmpty()) finish()
            return true
        }
    }

    private fun checkGoogleBlocked(view: WebView) {
        if (!AuthHosts.isGoogleSignIn(view.url)) return
        view.evalJs("(function(){var t=(document.body&&document.body.innerText)||'';return /may not be secure|disallowed_useragent|browser or app may not be secure/i.test(t);})()") { r ->
            if (r == "true") googleBlocked = true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            if (view === stack.lastOrNull()) { pageProgress = newProgress; loading = newProgress < 100 }
        }

        override fun onReceivedTitle(view: WebView, t: String?) {
            if (view === stack.lastOrNull() && !t.isNullOrBlank()) title = t
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            // Login pop-ups (window.open) must work; random pop-ups without a tap stay blocked.
            if (!isUserGesture && !AuthHosts.allowsPopups(UrlUtil.host(view.url)) && !AuthHosts.isSignIn(view.url)) return false
            val wv = createWebView()
            stack.add(wv)
            (resultMsg.obj as WebView.WebViewTransport).webView = wv
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView) {
            if (stack.size > 1 && stack.lastOrNull() === window) closeTop()
            else if (stack.size == 1 && stack[0] === window) finish()
            else { stack.remove(window); (window.parent as? ViewGroup)?.removeView(window); window.destroy() }
        }

        override fun onShowFileChooser(webView: WebView, filePathCallback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            fileCb?.onReceiveValue(null)
            fileCb = filePathCallback
            return runCatching { fileChooser.launch(Intent.createChooser(params.createIntent(), "Choose file")); true }
                .getOrElse { fileCb = null; false }
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
            callback.invoke(origin, false, false)
        }

        override fun onPermissionRequest(request: PermissionRequest) { request.deny() }
    }

    companion object {
        const val EXTRA_LANDSCAPE = "com.nymbrows.browser.cct.LANDSCAPE"
        const val EXTRA_CALLER = "com.nymbrows.browser.cct.CALLER"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomTabScreen(a: CustomTabActivity) {
    val cs = MaterialTheme.colorScheme
    val bar = a.barColor?.let { Color(it) } ?: cs.surfaceContainer
    val onBar = if (bar.luminance() > 0.5f) Color(0xFF16161A) else Color.White
    val light = bar.luminance() > 0.5f
    SideEffect {
        WindowCompat.getInsetsController(a.window, a.window.decorView).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(bar)) {
        Row(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .height(48.dp).padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { a.finish() }) { Icon(Icons.Rounded.Close, "Close", tint = onBar) }
            Column(Modifier.weight(1f).padding(horizontal = 2.dp)) {
                Text(a.title.ifBlank { UrlUtil.display(a.url) }, color = onBar, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val secure = a.url.startsWith("https://")
                    Icon(if (secure) Icons.Rounded.Lock else Icons.Rounded.LockOpen, if (secure) "Secure" else "Not secure",
                        tint = if (secure) onBar.copy(alpha = 0.7f) else Color(0xFFE5484D), modifier = Modifier.size(11.dp))
                    Spacer(Modifier.width(3.dp))
                    Text(UrlUtil.host(a.url) ?: a.url, color = onBar.copy(alpha = 0.7f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Menu", tint = onBar) }
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Open in NymBrows") }, onClick = { menu = false; a.openInBrowser() })
                    DropdownMenuItem(text = { Text("Reload") }, onClick = { menu = false; a.reload() })
                    DropdownMenuItem(text = { Text("Copy link") }, onClick = { menu = false; a.copyLink() })
                    DropdownMenuItem(text = { Text("Share") }, onClick = { menu = false; a.share() })
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(2.dp)) {
            if (a.loading) LinearProgressIndicator(progress = { a.pageProgress / 100f }, modifier = Modifier.fillMaxSize(), trackColor = Color.Transparent)
        }
        // The page sits below the bar and inside the safe area (notch, nav bar, keyboard): nothing covers it.
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .background(Color.White)
        ) {
            val top = a.stack.lastOrNull()
            AndroidView(
                factory = { ctx -> FrameLayout(ctx) },
                update = { fl ->
                    if (top != null && (fl.childCount != 1 || fl.getChildAt(0) !== top)) {
                        fl.removeAllViews()
                        (top.parent as? ViewGroup)?.removeView(top)
                        fl.addView(top, FrameLayout.LayoutParams(-1, -1))
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (a.googleBlocked) GoogleBlockedBanner(Modifier.align(Alignment.TopCenter).padding(10.dp)) { a.signInViaSystem() }
            if (NymApp.get(a).settings.showFps) FpsOverlay(Modifier.align(Alignment.TopStart).padding(6.dp))
        }
    }
}

