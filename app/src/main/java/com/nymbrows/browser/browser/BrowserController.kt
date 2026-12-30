package com.nymbrows.browser.browser

import com.nymbrows.browser.ui.isRedirectCompat
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.Message
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.View
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewDatabase
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.webkit.ProfileStore
import com.nymbrows.browser.core.WebCompat
import com.nymbrows.browser.core.OriginRules
import com.nymbrows.browser.core.evalJs
import com.nymbrows.browser.core.isDestroyedSafe
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.nymbrows.browser.MainActivity
import com.nymbrows.browser.NymApp
import com.nymbrows.browser.R
import com.nymbrows.browser.core.AdBlocker
import com.nymbrows.browser.core.AuthHosts
import com.nymbrows.browser.core.MediaProbe
import com.nymbrows.browser.player.PlayerActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import com.nymbrows.browser.core.DownloadRecord
import com.nymbrows.browser.core.Favicons
import com.nymbrows.browser.core.Scripts
import com.nymbrows.browser.core.UrlUtil
import com.nymbrows.browser.core.Scripts14
import com.nymbrows.browser.core.Translator
import com.nymbrows.browser.core.Langs
import com.nymbrows.browser.download.DlTask
import com.nymbrows.browser.download.DownloadEngine
import com.nymbrows.browser.download.Hls
import org.json.JSONArray
import org.json.JSONObject
import com.nymbrows.browser.core.DlOption
import com.nymbrows.browser.core.MediaPairing
import com.nymbrows.browser.core.MediaReps
import com.nymbrows.browser.core.OfferBuilder
import com.nymbrows.browser.core.ResolvedStream
import com.nymbrows.browser.core.Scripts153
import com.nymbrows.browser.core.YouTubeAds
import com.nymbrows.browser.core.CrashLog
import com.nymbrows.browser.core.Breadcrumbs as Crumb
import com.nymbrows.browser.core.SafeMode
import com.nymbrows.browser.core.StreamResolver
import com.nymbrows.browser.core.VideoCandidate
import com.nymbrows.browser.core.VideoPick
import com.nymbrows.browser.download.DlOffer
import com.nymbrows.browser.download.MediaSave
import java.net.URLEncoder
import java.util.Locale

data class LinkMenu(val linkUrl: String?, val imageUrl: String?, val linkText: String? = null, val video: VideoInfo? = null)

/** Text picked in the selection menu and its translation (null while loading). */
data class SelectionTranslation(val text: String, val result: String? = null, val error: String? = null, val provider: String? = null, val detected: String? = null)

sealed class SitePermission(val origin: String) {
    class Geo(origin: String, val callback: GeolocationPermissions.Callback) : SitePermission(origin)
    class Media(origin: String, val request: PermissionRequest) : SitePermission(origin)
}

data class ReaderContent(val title: String, val site: String, val html: String, val baseUrl: String)

/** Owns all tabs and their WebViews. Lives as long as the activity (config changes are handled in-place). */
@android.annotation.SuppressLint("RequiresFeature") // every webkit feature call is behind multiProfile / docStartSupported checks
class BrowserController(val activity: MainActivity) {
    private val app = NymApp.get(activity)
    val settings = app.settings
    /**
     * Main-thread handler for everything this controller posts (page-load follow-ups, renderer recovery, bridge
     * results). Every runnable is guarded: a quirk of an old WebView or an OEM build in a delayed step is logged
     * and skipped instead of ending the app.
     */
    private val main = object : Handler(Looper.getMainLooper()) {
        override fun dispatchMessage(msg: android.os.Message) { CrashLog.guard("main.post") { super.dispatchMessage(msg) } }
    }

    val tabs = mutableStateListOf<BrowserTab>()
    var currentId by mutableStateOf(-1L)
    val current: BrowserTab? get() = tabs.firstOrNull { it.id == currentId }

    var barsVisible by mutableStateOf(true)
    var customView by mutableStateOf<View?>(null)
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    var pendingPip = false
    var linkMenu by mutableStateOf<LinkMenu?>(null)
    var permissionPrompt by mutableStateOf<SitePermission?>(null)
    var reader by mutableStateOf<ReaderContent?>(null)
    var findActive by mutableStateOf(false)
    var findMatches by mutableIntStateOf(0)
    var findOrdinal by mutableIntStateOf(0)
    var toast by mutableStateOf<String?>(null)
    var selectionTr by mutableStateOf<SelectionTranslation?>(null)
    /** Quality sheet: null = closed, otherwise true when the choice saves to the Playlist. */
    var qualitySheetPlaylist by mutableStateOf<Boolean?>(null)
    /** v1.5.3 download sheet for the video on screen (null = closed). */
    var downloadOffer by mutableStateOf<com.nymbrows.browser.download.DlOffer?>(null)
    var pickerActive by mutableStateOf(false)
    /** Screen the UI should open (e.g. "DOWNLOADS" from the download notification). */
    var pendingScreen by mutableStateOf<String?>(null)

    var fileCallback: ValueCallback<Array<Uri>>? = null

    private var nextId = 1L
    private val failedHttpsHosts = HashSet<String>()

    /** The default page user agent (clean Chrome Mobile, v1.5.3), also used for downloads / probes / the player. */
    private val defaultUa: String by lazy { com.nymbrows.browser.core.UserAgents.mobile(activity) }

    /**
     * Sets the user agent that [url] needs on this tab's WebView (native for every site, Chrome-like on
     * Google sign-in, desktop for "Desktop site" or YouTube's embed-error fallback). True when it changed.
     */
    private fun applyUaFor(tab: BrowserTab, url: String?): Boolean {
        val wv = tab.webView ?: return false
        val desktop = tab.desktopMode || (tab.ytDesktopFallback && UrlUtil.host(url)?.let { isYouTube(it) } == true)
        val changed = runCatching { com.nymbrows.browser.core.UserAgents.applyFor(activity, wv.settings, url, desktop) }.getOrDefault(false)
        // Trusted sites (sign-in, GitHub, captcha providers) always get JavaScript.
        runCatching { wv.settings.javaScriptEnabled = settings.javaScript || AuthHosts.isTrusted(url) }
        return changed
    }

    // ---------------------------------------------------------------- v1.5 state
    /** True while a page scrolls and "Pause blur while scrolling" is on (bars draw a tint instead of blur). */
    val scrolling = mutableStateOf(false)
    private val scrollIdle = Runnable { scrolling.value = false }
    private val markScrolling: () -> Unit = {
        if (!scrolling.value) scrolling.value = true
        main.removeCallbacks(scrollIdle); main.postDelayed(scrollIdle, 180)
    }

    /** ⋯ › Hide bars: hides the whole floating bottom bar (persists across tabs until restored). */
    fun hideBars() { settings.barsHidden = true; if (findActive) closeFind() }
    fun restoreBars() { settings.barsHidden = false; barsVisible = true }

    /** Opens the Google sign-in in the device's own browser (Custom Tab) after Google refused this one. */
    fun signInViaSystem(tab: BrowserTab? = current) {
        val t = tab ?: return
        val target = t.lastGoogleUrl ?: t.url ?: return
        if (!ExternalLinks.openInSystemCustomTab(activity, target)) show("No other browser with Custom Tabs is installed")
    }

    /** Pauses background tabs' WebViews (unless they play media) and keeps only the visible tab pre-rastered. */
    private fun activateTab(active: BrowserTab?) {
        tabs.forEach { t ->
            val wv = t.webView ?: return@forEach
            if (wv.destroyed) return@forEach
            if (t === active) {
                wv.onResume()
                if (!WebCompat.enabled) runCatching { wv.settings.offscreenPreRaster = true }
                // The visible tab's renderer gets top priority (smoother YouTube / Instagram / Facebook).
                setRendererPriority(t, wv, visible = true)
            } else {
                if (!WebCompat.enabled) runCatching { wv.settings.offscreenPreRaster = false }
                setRendererPriority(t, wv, visible = false)
                // Pause only tabs that are not playing any audio/video (checked on the page itself).
                if (t.playingVideo == null && !t.showHome) wv.evalJs(MEDIA_PLAYING_JS) { r ->
                    if (r != "true" && t.id != currentId && t.webView === wv) wv.onPause()
                }
            }
        }
    }

    /**
     * v1.5.3: renderer priority only on API 26+, never in compatibility mode, only when it changes, and
     * never waived when not visible (all WebViews share one renderer process; a waived priority lets
     * Android kill it while the app is in the background, which every WebView then has to survive).
     */
    private fun setRendererPriority(t: BrowserTab, wv: NymWebView, visible: Boolean) {
        if (WebCompat.enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.O || wv.destroyed) return
        val priority = if (visible) WebView.RENDERER_PRIORITY_IMPORTANT else WebView.RENDERER_PRIORITY_BOUND
        if (t.rendererPriority == priority) return
        runCatching { wv.setRendererPriorityPolicy(priority, false) }
            .onSuccess { t.rendererPriority = priority }.onFailure { CrashLog.caught("setRendererPriorityPolicy", it) }
    }

    /**
     * App left the screen. JS timers are deliberately NOT paused globally (WebView.pauseTimers is process-wide:
     * it would stall web music players in the background and the login Custom Tab).
     */
    fun onStopApp() {}
    fun onStartApp() {
        tabs.firstNotNullOfOrNull { it.webView }?.resumeTimers()
        activateTab(current)
    }

    /** Separate incognito profile (androidx.webkit MULTI_PROFILE); off in WebView compatibility mode. */
    private val multiProfile: Boolean by lazy { !SafeMode.session && WebCompat.feature(WebViewFeature.MULTI_PROFILE) }
    val incognitoIsolated: Boolean get() = multiProfile

    // ---------------------------------------------------------------- tabs

    fun newTab(url: String? = null, incognito: Boolean = false, foreground: Boolean = true, parent: Long? = null): BrowserTab {
        val tab = BrowserTab(nextId++, incognito, parent)
        tab.desktopMode = settings.desktopByDefault
        val idx = if (parent != null) (tabs.indexOfFirst { it.id == parent } + 1).coerceIn(0, tabs.size) else tabs.size
        tabs.add(idx, tab)
        if (url != null) {
            tab.showHome = false
            tab.url = url
            tab.title = UrlUtil.display(url)
            if (foreground) { ensureWebView(tab); load(tab, url) } else tab.pendingUrl = url
        }
        if (foreground) select(tab.id)
        saveSession()
        return tab
    }

    fun select(id: Long) {
        Crumb.add("select tab $id")
        current?.captureThumbnail()
        currentId = id
        val t = current ?: return
        if (t.pendingUrl != null) {
            ensureWebView(t)
            val u = t.pendingUrl!!; t.pendingUrl = null
            load(t, u)
        }
        barsVisible = true
        if (findActive) closeFind()
        activateTab(t)
    }

    fun closeTab(id: Long) {
        val idx = tabs.indexOfFirst { it.id == id }
        if (idx < 0) return
        val tab = tabs[idx]
        tabs.removeAt(idx)
        destroy(tab)
        if (currentId == id) {
            val parent = tab.parentId?.let { p -> tabs.firstOrNull { it.id == p } }
            when {
                parent != null -> select(parent.id)
                tabs.isNotEmpty() -> select(tabs[(idx - 1).coerceAtLeast(0)].id)
                else -> newTab()
            }
        }
        if (tab.incognito && tabs.none { it.incognito }) clearIncognito()
        saveSession()
    }

    fun closeAll(incognitoOnly: Boolean = false) {
        val victims = tabs.filter { !incognitoOnly || it.incognito }
        victims.forEach { tabs.remove(it); destroy(it) }
        if (victims.any { it.incognito }) clearIncognito()
        if (tabs.isEmpty()) newTab() else if (current == null) select(tabs.last().id)
        saveSession()
    }

    private fun destroy(tab: BrowserTab) {
        // v1.5.3: the tab's document-start script handlers belong to this WebView and die with it. They are
        // dropped without remove(): calling into a handler of a destroyed WebView is not allowed.
        tab.scriptHandlers.clear()
        tab.rendererPriority = -1
        tab.webView?.let { wv ->
            Crumb.add("WebView destroy tab ${tab.id}")
            runCatching { (wv.parent as? android.view.ViewGroup)?.removeView(wv) }
            if (!wv.destroyed) { runCatching { wv.stopLoading() }; wv.onScroll = null }
            runCatching { wv.destroy() }.onFailure { CrashLog.caught("WebView.destroy", it) }
        }
        tab.webView = null
    }

    private fun clearIncognito() {
        if (multiProfile) {
            // Only once no incognito WebView is left (a profile in use can't be deleted).
            main.postDelayed({
                if (tabs.none { it.incognito && it.webView != null })
                    runCatching { ProfileStore.getInstance().deleteProfile(INCOGNITO_PROFILE) }.onFailure { CrashLog.caught("deleteProfile", it) }
            }, 500)
        }
    }

    fun saveSession() {
        if (!settings.restoreTabs) { settings.savedSession = ""; return }
        val arr = JSONArray()
        var cur = 0
        tabs.filter { !it.incognito }.forEachIndexed { i, t ->
            if (t.id == currentId) cur = i
            val u = if (t.showHome) null else (t.url ?: t.pendingUrl)
            arr.put(JSONObject().put("url", u ?: "").put("title", t.title))
        }
        // Crash-safe session: the tabs kept from the crashing session stay saved (first, unloaded at the next start).
        val kept = if (SafeMode.session) SafeMode.backupTabs() else null
        settings.savedSession = (if (kept != null) SafeMode.mergeSession(kept, arr, cur) else JSONObject().put("tabs", arr).put("current", cur)).toString()
    }

    /**
     * Safe start's "Restore tabs": brings back the tabs of the session that crashed, unloaded (each loads
     * when it is opened), after the current tab. The current tab stays selected.
     */
    fun restoreKeptTabs() {
        val kept = SafeMode.backupTabs() ?: return
        var n = 0
        for (i in 0 until kept.length()) {
            val t = kept.optJSONObject(i) ?: continue
            val u = t.optString("url")
            val tab = BrowserTab(nextId++, false)
            tab.desktopMode = settings.desktopByDefault
            if (u.isNotBlank()) {
                tab.showHome = false; tab.url = u; tab.pendingUrl = u
                tab.title = t.optString("title").ifBlank { UrlUtil.display(u) }
            }
            tabs.add(tab); n++
        }
        SafeMode.clearBackup()
        Crumb.add("restoreKeptTabs n=$n")
        saveSession()
        show(if (n == 1) "1 tab restored" else "$n tabs restored")
    }

    fun restoreSession(select: Boolean = true): Boolean {
        if (!settings.restoreTabs) return false
        val raw = settings.savedSession
        if (raw.isBlank()) return false
        return runCatching {
            val o = JSONObject(raw)
            val arr = o.getJSONArray("tabs")
            if (arr.length() == 0) return false
            val created = ArrayList<BrowserTab>()
            for (i in 0 until arr.length()) {
                val t = arr.getJSONObject(i)
                val u = t.optString("url")
                val tab = BrowserTab(nextId++, false)
                tab.desktopMode = settings.desktopByDefault
                if (u.isNotBlank()) {
                    tab.showHome = false; tab.url = u; tab.pendingUrl = u
                    tab.title = t.optString("title").ifBlank { UrlUtil.display(u) }
                }
                tabs.add(tab); created.add(tab)
            }
            Crumb.add("restoreSession tabs=${created.size} select=$select")
            if (select) select(created[o.optInt("current", 0).coerceIn(0, created.lastIndex)].id)
            true
        }.getOrDefault(false)
    }

    // ---------------------------------------------------------------- navigation

    fun submit(input: String) {
        val tab = current ?: newTab()
        val url = UrlUtil.toUrl(input, settings)
        if (url.isBlank()) return
        ensureWebView(tab)
        load(tab, url)
    }

    fun load(tab: BrowserTab, url: String) {
        val wv = ensureWebView(tab)
        tab.showHome = false
        tab.url = url
        barsVisible = true
        applyUaFor(tab, url)
        Crumb.add("loadUrl tab ${tab.id} ${UrlUtil.host(url) ?: url.take(40)}")
        wv.loadUrl(url, extraHeaders())
    }

    /**
     * Back / forward (1.5.4, versionCode 15): the history entry's UA profile is applied before the WebView
     * navigates, so its document request already carries the UA its later requests will carry (Google's
     * sites and other sites use different profiles; a mismatch between them looks like automation).
     */
    private fun preApplyUa(tab: BrowserTab, wv: WebView, step: Int) {
        runCatching {
            val l = wv.copyBackForwardList()
            l.getItemAtIndex(l.currentIndex + step)?.url?.takeIf { it.startsWith("http") }?.let { applyUaFor(tab, it) }
        }.onFailure { CrashLog.caught("preApplyUa", it) }
    }

    private fun extraHeaders(): Map<String, String> =
        if (settings.doNotTrack) mapOf("DNT" to "1", "Sec-GPC" to "1") else emptyMap()

    fun goBack(): Boolean {
        val t = current ?: return false
        val wv = t.webView
        if (!t.showHome && wv != null && wv.canGoBack()) { preApplyUa(t, wv, -1); wv.goBack(); return true }
        if (!t.showHome && t.parentId == null) { t.showHome = true; t.homeViaBack = true; t.title = "New tab"; return true }
        // Home opened with the Home button: Back returns to the page.
        if (t.showHome && !t.homeViaBack && wv != null && t.url != null) { t.showHome = false; t.title = wv.title ?: t.title; return true }
        if (t.parentId != null && tabs.any { it.id == t.parentId }) { closeTab(t.id); return true }
        return false
    }

    fun goForward() {
        val t = current ?: return
        if (t.showHome && t.webView != null && t.url != null) { t.showHome = false; return }
        t.webView?.takeIf { it.canGoForward() }?.let { preApplyUa(t, it, 1); it.goForward() }
    }

    fun reload() {
        val t = current ?: return
        val wv = t.webView
        if (wv != null) { wv.reload(); return }
        // v1.5.5: a tab whose page crashed (WebView released) reloads its page from scratch.
        val u = t.pendingUrl ?: t.url ?: return
        if (t.showHome) return
        t.pendingUrl = null; ensureWebView(t); load(t, u)
    }
    fun stop() { current?.webView?.stopLoading() }
    fun goHome() { current?.let { it.showHome = true; it.homeViaBack = false; it.title = "New tab" } }

    // ---------------------------------------------------------------- WebView setup

    @SuppressLint("SetJavaScriptEnabled")
    fun ensureWebView(tab: BrowserTab): NymWebView {
        tab.webView?.let { return it }
        Crumb.add("WebView create tab ${tab.id} incognito=${tab.incognito} compat=${WebCompat.enabled} safe=${SafeMode.session}")
        val wv = NymWebView(webContext())
        // v1.5.3: setProfile must be the first call on a new WebView (before setBackgroundColor, settings,
        // clients…); any earlier call makes recent WebViews refuse it.
        if (tab.incognito && multiProfile) {
            runCatching {
                ProfileStore.getInstance().getOrCreateProfile(INCOGNITO_PROFILE)
                WebViewCompat.setProfile(wv, INCOGNITO_PROFILE)
                Crumb.add("setProfile $INCOGNITO_PROFILE tab ${tab.id}")
            }.onFailure { CrashLog.caught("setProfile", it) }
        }
        if (settings.pureBlackWeb) wv.setBackgroundColor(android.graphics.Color.BLACK)
        wv.layoutParams = android.view.ViewGroup.LayoutParams(-1, -1)
        wv.isFocusable = true; wv.isFocusableInTouchMode = true
        tab.webView = wv
        applySettings(tab)
        // Safe Browsing once per WebView, before its first load (never re-sent on settings changes, and
        // not at all in a crash-safe session), through androidx.webkit behind its feature check.
        if (!SafeMode.session) runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE))
                androidx.webkit.WebSettingsCompat.setSafeBrowsingEnabled(wv.settings, true)
        }.onFailure { CrashLog.caught("setSafeBrowsingEnabled", it) }
        wv.webViewClient = Client(tab)
        wv.webChromeClient = Chrome(tab)
        wv.addJavascriptInterface(JsBridge(tab, this), "NymBridge")
        wv.setDownloadListener { url, ua, cd, mime, _ -> startDownload(url, ua, cd, mime, tab) }
        tab.onMediaAdded = { probeMedia(tab, it) }
        wv.setFindListener { ordinal, matches, _ -> findOrdinal = ordinal; findMatches = matches }
        applyScrollSettings(tab)
        if (!WebCompat.enabled) runCatching { wv.settings.offscreenPreRaster = tab.id == currentId }
        wv.setOnLongClickListener { handleLongPress(wv) }
        wv.onTranslateSelection = { mode ->
            wv.evalJs(Scripts14.SELECTION) { r ->
                val text = runCatching { JSONArray("[$r]").getString(0) }.getOrDefault("").trim()
                runCatching { mode.finish() }
                if (text.isNotBlank()) translateSelection(text)
            }
        }
        installScripts(tab)
        return wv
    }

    /**
     * Context the WebViews are created with. With "Pure black websites" and "Use the site's own dark mode
     * first" on, it carries a dark theme (isLightTheme = false), so pages see prefers-color-scheme: dark.
     */
    private fun webContext(): Context =
        if (settings.pureBlackWeb && settings.pureBlackPreferSiteDark) android.view.ContextThemeWrapper(activity, R.style.Theme_NymBrows_WebDark) else activity

    /** Recreates every tab's WebView (needed when the web theme changes); open pages reload. */
    fun rebuildWebViews() {
        tabs.forEach { t ->
            val url = if (t.showHome) null else (t.webView?.url ?: t.url)
            if (t.webView != null) {
                destroy(t)
                if (url != null) { if (t.id == currentId) { ensureWebView(t); load(t, url) } else t.pendingUrl = url }
            }
        }
        activateTab(current)
    }

    /** Settings › Customization › Pure black websites (and its sub-options). */
    fun applyPureBlackAll(rebuild: Boolean) {
        if (rebuild) { rebuildWebViews(); return }
        tabs.forEach { t -> t.webView?.let { wv ->
            installScripts(t)
            wv.setBackgroundColor(if (settings.pureBlackWeb) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
            if (!t.showHome) applyPureBlack(wv, t)
        } }
    }

    private fun pureBlackFor(tab: BrowserTab, url: String?): Boolean {
        if (!settings.pureBlackWeb) return false
        if (AuthHosts.isTrusted(url)) return false
        val h = UrlUtil.host(url)?.lowercase()?.removePrefix("www.") ?: return false
        return settings.pureBlackExceptions.none { h == it || h.endsWith(".$it") }
    }

    private fun applyPureBlack(view: WebView, tab: BrowserTab) {
        if (!settings.javaScript) return
        view.evalJs(if (pureBlackFor(tab, view.url)) Scripts14.PURE_BLACK_ON else Scripts14.PURE_BLACK_OFF, null)
    }

    /** Page menu: turn pure black off / on for the current site. */
    fun togglePureBlackSite() {
        val t = current ?: return
        val h = t.pageHost?.lowercase()?.removePrefix("www.") ?: return
        val ex = settings.pureBlackExceptions.toMutableSet()
        if (!ex.remove(h)) ex.add(h)
        settings.pureBlackExceptions = ex
        tabs.forEach { installScripts(it) }
        t.webView?.let { applyPureBlack(it, t) }
        show(if (h in ex) "Pure black off on $h" else "Pure black on for $h")
    }

    /** YouTube's shield (ads) is on unless youtube.com is in the shield panel's off list. */
    private fun ytShieldOn() = settings.shieldDisabledHosts.none { it == "youtube.com" || it.endsWith(".youtube.com") || it == "youtube-nocookie.com" || it.endsWith(".youtube-nocookie.com") }

    /** Document-start scripts (androidx.webkit); off in WebView compatibility mode (evaluateJavascript fallback). */
    private val docStartSupported: Boolean by lazy { WebCompat.feature(WebViewFeature.DOCUMENT_START_SCRIPT) }


    /**
     * (Re)registers the document-start scripts for a tab: DNT, the YouTube support scripts and the
     * pop-up / click-jacking guard. Called on WebView creation and whenever settings or shields change.
     */
    fun installScripts(tab: BrowserTab) {
        val wv = tab.webView ?: run { tab.scriptHandlers.clear(); return }
        if (wv.destroyed) { tab.scriptHandlers.clear(); return }
        tab.scriptHandlers.forEach { runCatching { it.remove() }.onFailure { e -> CrashLog.caught("ScriptHandler.remove", e) } }
        tab.scriptHandlers.clear()
        if (!docStartSupported) return
        val added = HashSet<String>()
        // Each script is registered on its own: one refused by an older WebView never drops the others.
        // Rules are checked before use (valid scheme://host patterns or "*", no duplicates).
        fun add(script: String, rules: Set<String>) {
            if (wv.destroyed || !OriginRules.valid(rules) || !added.add(rules.sorted().joinToString(",") + "\u0000" + script)) return
            runCatching { WebViewCompat.addDocumentStartJavaScript(wv, script, rules) }
                .onSuccess { tab.scriptHandlers.add(it) }.onFailure { CrashLog.caught("addDocumentStartJavaScript", it) }
        }
        Crumb.add("installScripts tab ${tab.id} (document start)")
        runCatching {
            // Every injected script is wrapped in a guard so it never runs on sign-in pages (Google, X, Facebook, Apple…).
            val g = AuthHosts::guard
            // Scripts that patch browser APIs (navigator, fetch / XHR, history, window.open, canvas / WebGL /
            // audio) never run on Google's sites (1.5.4, versionCode 15): Google Search's bot check reads
            // patched APIs as automation and answers with its "unusual traffic" reCAPTCHA.
            val gp = AuthHosts::guardNoGoogle
            if (settings.doNotTrack) add(gp(Scripts.DNT), setOf("*"))
            add(gp(Scripts153.VIDEO_WATCH), setOf("*"))
            // Pure black websites: blacken pass at document end (top frame; per-site exceptions skipped).
            if (settings.pureBlackWeb && settings.javaScript) add(g(Scripts14.pureBlackAtDocEnd(settings.pureBlackExceptions)), setOf("*"))
            // Never on YouTube: a spoofed GPU / CPU / plugin list there disagrees with the real browser and
            // YouTube's player checks can then stop playback.
            if (settings.fingerprintProtection)
                add(gp(Scripts14.fingerprint(fingerprintOffHosts())), setOf("*"))
            add(Scripts.YOUTUBE_SUPPORT,
                setOf("https://youtube.com", "https://*.youtube.com"))
            // Never resume a YouTube video the user paused (v1.5.3).
            add(Scripts153.YT_PAUSE_GUARD,
                setOf("https://youtube.com", "https://*.youtube.com"))
            // Hide YouTube's "Open app" prompts (v1.5.3).
            add(Scripts153.YT_OPEN_APP_HIDE,
                setOf("https://youtube.com", "https://*.youtube.com"))
            // YouTube ads (1.5.3, versionCode 14): uBlock-style json-prune of YouTube's own data plus ad-slot CSS
            // (YouTubeAds). Nothing on the network is blocked there and the player is never sped up or seeked.
            if (settings.adBlock && settings.aggressiveBlocking && ytShieldOn())
                add(YouTubeAds.SCRIPTLET, YT_AD_ORIGINS)
            if (settings.adBlock && settings.aggressiveBlocking) add(gp(Scripts.antiPopup(settings.shieldDisabledHosts)), setOf("*"))
            // Pre-roll video-ad skipping runs with plain ad blocking (v1.5.3 fixes); per-site off list inside.
            if (settings.adBlock) add(gp(videoAdSkipScript()), setOf("*"))
        }
    }

    /**
     * Fallback for WebViews without document-start scripts (old WebViews, compatibility mode): the same
     * scripts run with evaluateJavascript once the page has finished loading (v1.5.3: no longer in
     * onPageStarted, where the script could land in the outgoing document).
     */
    private fun injectEarlyFallback(view: WebView, tab: BrowserTab) {
        if (docStartSupported) return
        if (!settings.javaScript || AuthHosts.isTrusted(tab.pageUrl)) return
        // Google's sites: no API-patching scripts (1.5.4, versionCode 15), see installScripts.
        if (AuthHosts.isGoogle(tab.pageUrl ?: view.url)) return
        if (settings.doNotTrack) view.evalJs(Scripts.DNT, null)
        view.evalJs(Scripts153.VIDEO_WATCH, null)
        tab.pageHost?.let { h -> if (isYouTube(h)) { view.evalJs(Scripts.YOUTUBE_SUPPORT, null); view.evalJs(Scripts153.YT_PAUSE_GUARD, null); view.evalJs(Scripts153.YT_OPEN_APP_HIDE, null) } }
        tab.pageHost?.let { h -> if ((isYouTube(h) || h.endsWith("youtube-nocookie.com")) && tab.shieldOn && settings.adBlock && settings.aggressiveBlocking && ytShieldOn()) view.evalJs(YouTubeAds.SCRIPTLET, null) }
        Crumb.add("inject fallback scripts on ${tab.pageHost}")
        if (settings.fingerprintProtection && tab.pageHost?.let { isYouTube(it) } != true) view.evalJs(Scripts14.fingerprint(fingerprintOffHosts()), null)
        if (!tab.shieldOn || !settings.adBlock) return
        val host = tab.pageHost ?: return
        if (!isYouTube(host)) view.evalJs(videoAdSkipScript(), null)
        if (!settings.aggressiveBlocking) return
        view.evalJs(Scripts.antiPopup(settings.shieldDisabledHosts), null)
    }

    /** Hosts the fingerprint shield skips: the shield panel's list plus YouTube. */
    private fun fingerprintOffHosts(): Collection<String> = settings.shieldDisabledHosts + YT_HOSTS

    /** Pre-roll ad skipper, switched off on sites in the shield panel's list (and where the shield is off), never on YouTube. */
    private fun videoAdSkipScript(): String {
        val off = org.json.JSONArray((settings.videoAdSkipOffHosts + settings.shieldDisabledHosts + YT_HOSTS).toList())
        return "(function(OFF){var h=location.hostname,b=h.replace(/^www\\./,'');for(var i=0;i<OFF.length;i++){var o=OFF[i].replace(/^www\\./,'');" +
            "if(b===o||b.endsWith('.'+o))return;}" + Scripts153.VIDEO_AD_SKIP + "})(" + off + ");"
    }

    fun toggleVideoAdSkip() {
        val t = current ?: return
        val host = t.pageHost ?: return
        val on = !settings.isVideoAdSkipOn(host)
        settings.setVideoAdSkip(host, on)
        tabs.forEach { installScripts(it) }
        t.webView?.reload()
    }

    /** Same-site check used by the pop-up guard ("example.co.uk" style suffixes roughly handled). */
    private fun siteOf(url: String?): String? {
        val h = UrlUtil.host(url)?.lowercase() ?: return null
        val p = h.split('.')
        return if (p.size > 2 && p[p.size - 2].length <= 3) p.takeLast(3).joinToString(".") else p.takeLast(2).joinToString(".")
    }

    private var lastPopupToast = 0L
    fun notifyPopupBlocked() {
        val now = SystemClock.uptimeMillis()
        if (now - lastPopupToast > 4000) { lastPopupToast = now; show("Pop-up blocked") }
        current?.let { it.blockedAds++ }
        settings.totalBlocked = settings.totalBlocked + 1
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun applySettings(tab: BrowserTab) {
        val wv = tab.webView ?: return
        val s = wv.settings
        s.javaScriptEnabled = settings.javaScript
        s.domStorageEnabled = true
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.mediaPlaybackRequiresUserGesture = true
        s.setSupportMultipleWindows(true)
        s.javaScriptCanOpenWindowsAutomatically = false
        s.allowFileAccess = false
        s.allowContentAccess = true
        s.setGeolocationEnabled(true)
        s.textZoom = settings.textZoom
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        applyUaFor(tab, tab.pageUrl ?: tab.url ?: tab.pendingUrl)
        if (tab.incognito) {
            s.cacheMode = WebSettings.LOAD_NO_CACHE
            @Suppress("DEPRECATION") s.saveFormData = false
        } else s.cacheMode = WebSettings.LOAD_DEFAULT
        applyCookies(tab)
    }

    fun applyCookies(tab: BrowserTab) {
        val wv = tab.webView ?: return
        val cm = cookieManagerFor(tab)
        cm.setAcceptCookie(!settings.blockAllCookies)
        // Sign-in pages (Google, X, Facebook, Apple…) need third-party cookies for their OAuth hops.
        val auth = AuthHosts.isTrusted(tab.pageUrl) || AuthHosts.allowsPopups(tab.pageHost)
        cm.setAcceptThirdPartyCookies(wv, !settings.blockAllCookies && (auth || (!settings.blockThirdPartyCookies && !tab.incognito)))
    }

    private fun cookieManagerFor(tab: BrowserTab): CookieManager =
        if (tab.incognito && multiProfile) runCatching { ProfileStore.getInstance().getOrCreateProfile(INCOGNITO_PROFILE).cookieManager }
            .getOrDefault(CookieManager.getInstance())
        else CookieManager.getInstance()

    fun applySettingsAll() {
        tabs.forEach { applySettings(it); installScripts(it) }
    }

    fun applyScrollSettingsAll() { tabs.forEach { applyScrollSettings(it) } }

    /**
     * Wires the scroll-driven features of a tab's WebView. With "Hide toolbar on scroll" off (default)
     * no scroll listener exists at all, so scrolling never touches app state. When on, the listener only
     * flips [barsVisible] (rarely, with hysteresis); the bars animate themselves, the WebView never moves.
     */
    fun applyScrollSettings(tab: BrowserTab) {
        val wv = tab.webView ?: return
        wv.onScrollActivity = if (settings.pauseBlurOnScroll) markScrolling else null
        wv.onPullRefresh = if (settings.pullToRefresh) ({ if (tab.id == currentId && !tab.showHome) wv.reload() }) else null
        val density = activity.resources.displayMetrics.density
        val threshold = (28 * density).toInt()
        val topZone = (56 * density).toInt()
        var acc = 0
        var lastFlip = 0L
        wv.onScroll = scroll@{ dy, y ->
            if (!(settings.hideBarsOnScroll || tab.fixedBottom) || tab.id != currentId || customView != null) return@scroll
            if (y <= topZone) { acc = 0; if (!barsVisible) { barsVisible = true; lastFlip = SystemClock.uptimeMillis() }; return@scroll }
            if (dy == 0) return@scroll
            if ((dy > 0) != (acc > 0)) acc = 0
            acc += dy
            val now = SystemClock.uptimeMillis()
            if (now - lastFlip < 280) return@scroll
            if (acc > threshold && barsVisible) { barsVisible = false; acc = 0; lastFlip = now }
            else if (acc < -threshold && !barsVisible) { barsVisible = true; acc = 0; lastFlip = now }
        }
    }

    fun toggleDesktop() {
        val t = current ?: return
        t.desktopMode = !t.desktopMode
        t.ytDesktopFallback = false
        applySettings(t)
        t.webView?.reload()
    }

    fun toggleNight() {
        settings.webNightMode = !settings.webNightMode
        tabs.forEach { t ->
            applySettings(t)
            t.webView?.evalJs(if (settings.webNightMode && !settings.pureBlackWeb) Scripts.NIGHT_ON else Scripts.NIGHT_OFF, null)
        }
    }

    fun toggleShield() {
        val t = current ?: return
        val host = t.pageHost ?: return
        val on = !settings.isShieldOn(host)
        settings.setShield(host, on)
        t.shieldOn = on
        tabs.forEach { installScripts(it) }
        t.webView?.reload()
    }

    // ---------------------------------------------------------------- features

    fun startFind() { findActive = true; findMatches = 0; findOrdinal = 0 }
    fun find(q: String) { current?.webView?.findAllAsync(q) }
    fun findNext(forward: Boolean) { current?.webView?.findNext(forward) }
    fun closeFind() { findActive = false; current?.webView?.clearMatches() }

    // ---------------------------------------------------------------- translation

    /** Translates the page in place (or bilingual) into [target]. */
    fun translatePage(tab: BrowserTab? = current, target: String = settings.translateTarget, bilingual: Boolean = settings.translateBilingual) {
        val t = tab ?: return
        val wv = t.webView ?: return
        if (t.showHome) return
        if (AuthHosts.isSignIn(t.url)) { show("Sign-in pages aren't translated"); return }
        if (!settings.javaScript) { show("Turn on JavaScript to translate pages"); return }
        t.trTarget = target; t.trPhase = TrPhase.TRANSLATING; t.trDone = 0; t.trTotal = 0
        t.trShowingOriginal = false; t.trError = null; t.trBarHidden = false; t.trOfferDismissed = true
        wv.evalJs(Scripts14.translator(target, bilingual), null)
    }

    fun showOriginal(tab: BrowserTab? = current, original: Boolean) {
        val t = tab ?: return
        t.webView?.evalJs("window.__nymTr&&window.__nymTr.show(${!original})", null)
        t.trShowingOriginal = original
    }

    fun stopTranslate(tab: BrowserTab? = current) {
        val t = tab ?: return
        t.webView?.evalJs("window.__nymTr&&window.__nymTr.stop()", null)
        t.trPhase = TrPhase.NONE; t.trShowingOriginal = false
    }

    internal fun translateBatch(tab: BrowserTab, id: Int, texts: List<String>, src: String?) {
        val target = tab.trTarget.ifBlank { settings.translateTarget }
        val wv = tab.webView ?: return
        uiScope.launch {
            try {
                val r = Translator.translate(activity, texts, src, target)
                wv.evalJs("window.__nymTr&&window.__nymTr.done($id,${JSONArray(r.texts)})", null)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                wv.evalJs("window.__nymTr&&window.__nymTr.fail($id,${JSONObject.quote(e.message ?: "error")})", null)
            }
        }
    }

    internal fun translateState(tab: BrowserTab, done: Int, total: Int, errors: Int, msg: String) {
        if (tab.trPhase == TrPhase.NONE) return
        tab.trDone = done; tab.trTotal = total
        tab.trPhase = when {
            total > 0 && errors >= total -> TrPhase.ERROR
            total == 0 && errors > 0 -> TrPhase.ERROR
            done >= total -> TrPhase.DONE
            else -> TrPhase.TRANSLATING
        }
        tab.trError = if (tab.trPhase == TrPhase.ERROR) msg.ifBlank { "No translation service answered" } else null
    }

    fun translateSelection(text: String) {
        val t = text.take(5000)
        selectionTr = SelectionTranslation(t)
        uiScope.launch {
            selectionTr = try {
                val r = Translator.translate(activity, listOf(t), null, settings.translateTarget)
                SelectionTranslation(t, r.texts.firstOrNull() ?: "", null, r.provider.label, r.detected)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                SelectionTranslation(t, null, e.message ?: "Translation failed")
            }
        }
    }

    private fun sameLang(a: String?, b: String?) = a != null && b != null && a.substringBefore('-').equals(b.substringBefore('-'), true)

    /** After load: learn the page language, auto-translate if the user asked for it on this site / language. */
    private fun afterLoadTranslate(tab: BrowserTab, view: WebView) {
        if (!settings.javaScript) return
        if (AuthHosts.isTrusted(view.url)) return
        view.evalJs("(document.documentElement.lang||'')") { r -> CrashLog.guard("afterLoadTranslate") {
            val lang = runCatching { JSONArray("[$r]").getString(0) }.getOrDefault("").trim().lowercase().substringBefore('_').ifBlank { null }
            tab.pageLang = lang?.let { if (it.startsWith("zh")) (if (it.contains("tw") || it.contains("hant") || it.contains("hk")) "zh-TW" else "zh") else it.substringBefore('-') }
            if (tab.trPhase != TrPhase.NONE) return@evalJs
            val host = tab.pageHost ?: return@evalJs
            if (host in settings.translateNeverSites) return@evalJs
            val target = settings.translateTarget
            val auto = settings.translateAutoSites.any { host == it || host.endsWith(".$it") } ||
                (tab.pageLang != null && !sameLang(tab.pageLang, target) && tab.pageLang in settings.translateAutoLangs)
            if (auto && !sameLang(tab.pageLang, target)) translatePage(tab, target) }
        }
    }

    fun setAutoTranslateSite(host: String, on: Boolean) {
        val s = settings.translateAutoSites.toMutableSet(); if (on) s.add(host) else s.remove(host); settings.translateAutoSites = s
    }
    fun setAutoTranslateLang(lang: String, on: Boolean) {
        val s = settings.translateAutoLangs.toMutableSet(); if (on) s.add(lang) else s.remove(lang); settings.translateAutoLangs = s
    }
    fun neverTranslateSite(host: String) {
        settings.translateNeverSites = settings.translateNeverSites + host
        current?.trOfferDismissed = true
    }

    // ---------------------------------------------------------------- element picker / user rules

    fun startPicker() {
        val wv = current?.webView ?: return
        pickerActive = true
        val bottom = ((PIECE_BOTTOM_DP + 30))
        wv.evalJs("window.__nymPickBottom=$bottom;" + Scripts14.PICKER, null)
        show("Tap the element to hide")
    }

    internal fun blockElement(tab: BrowserTab, selector: String) {
        pickerActive = false
        val host = tab.pageHost ?: return
        settings.addCustomFilter("$host##$selector")
        AdBlocker.setUserRules(settings.customFilters)
        show("Element hidden on $host · edit in Settings › Custom filters")
    }

    fun reloadUserRules() {
        AdBlocker.setUserRules(settings.customFilters)
        tabs.forEach { t -> t.webView?.let { wv -> if (!t.showHome) wv.evalJs(Scripts14.userCss(AdBlocker.userCssFor(t.pageHost)), null) } }
    }

    fun share() {
        val t = current ?: return
        val u = t.url ?: return
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, u).putExtra(Intent.EXTRA_SUBJECT, t.title)
        activity.startActivity(Intent.createChooser(i, "Share link"))
    }

    fun print() {
        val t = current ?: return
        val wv = t.webView ?: return
        val pm = activity.getSystemService(Context.PRINT_SERVICE) as PrintManager
        val name = t.title.ifBlank { "NymBrows page" }
        pm.print(name, wv.createPrintDocumentAdapter(name), PrintAttributes.Builder().build())
    }

    fun addToHomeScreen() {
        val t = current ?: return
        val u = t.url ?: return
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(activity)) { show("Launcher doesn't support shortcuts"); return }
        val icon = t.faviconBitmap?.let { IconCompat.createWithBitmap(scaleIcon(it)) } ?: IconCompat.createWithResource(activity, R.mipmap.ic_launcher_obsidian)
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(u), activity, MainActivity::class.java)
        val info = ShortcutInfoCompat.Builder(activity, "nb_" + u.hashCode())
            .setShortLabel(t.title.ifBlank { UrlUtil.display(u) }.take(24))
            .setIcon(icon).setIntent(intent).build()
        ShortcutManagerCompat.requestPinShortcut(activity, info, null)
    }

    private fun scaleIcon(b: Bitmap): Bitmap {
        val size = 192
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        c.drawColor(android.graphics.Color.WHITE)
        val inner = (size * 0.62f).toInt()
        val off = (size - inner) / 2f
        c.drawBitmap(Bitmap.createScaledBitmap(b, inner, inner, true), off, off, null)
        return out
    }

    fun openReader() {
        val t = current ?: return
        val wv = t.webView ?: return
        wv.evalJs(Scripts.READER_EXTRACT) { res ->
            runCatching {
                val jsonStr = JSONArray("[$res]").getString(0)
                val o = JSONObject(jsonStr)
                val html = o.optString("html")
                if (html.length < 200) show("Reader view isn't available for this page")
                else reader = ReaderContent(o.optString("title"), o.optString("site"), html, t.url ?: "")
            }.onFailure { show("Reader view isn't available for this page") }
        }
    }

    /** Floats the page's own player (picture-in-picture of its fullscreen view). [index] = target <video>, -1 = most visible. */
    fun floatVideo(index: Int = -1) {
        val tab = current ?: return
        tab.webView ?: return
        if (customView != null) { activity.enterPip(); return }
        pendingPip = true
        pageFullscreen(tab, index, onNone = { pendingPip = false; show("No video found on this page") })
        main.postDelayed({ if (pendingPip && customView == null) { pendingPip = false; activity.enterPip() } }, 1800)
    }

    /**
     * Page fullscreen from a native tap (the video pill, the overlay, the long-press menu). A tap on our
     * own UI gives the page no user activation, so a plain requestFullscreen() from evaluateJavascript is
     * refused; that is why the pill used to need several taps (it only worked once a recent touch on the
     * page itself still counted). Here a real touch is injected into the WebView first, on the player's
     * own fullscreen button when it is visible (the site enters fullscreen itself, which ends in
     * onShowCustomView) or on a side-effect-free spot, and then the player's own fullscreen control is
     * pressed inside that activation; requestFullscreen on the player box is only the last fallback.
     */
    fun pageFullscreen(tab: BrowserTab, index: Int = -1, onNone: (() -> Unit)? = null) {
        val wv = tab.webView ?: return
        if (customView != null) return
        fun raw(delayMs: Long) = main.postDelayed({
            if (customView == null && tab.webView === wv) wv.evalJs(Scripts153.pageFullscreenRaw(index), null)
        }, delayMs)
        wv.evalJs(Scripts153.gesturePoint(index)) { r -> CrashLog.guard("pageFullscreen") {
            val str = jsString(r)
            if (str == "none") { if (onNone != null) onNone() else show("No video found on this page"); return@guard }
            if (str == "already") return@guard
            val o = runCatching { JSONObject(str) }.getOrNull()
            if (o != null && tab.webView === wv) injectTap(wv, o.optDouble("x", -1.0).toFloat(), o.optDouble("y", -1.0).toFloat())
            if (o?.optString("m") == "btn") { raw(900); return@guard } // the tap itself pressed the site's fullscreen button
            main.postDelayed({
                if (customView != null || tab.webView !== wv) return@postDelayed
                wv.evalJs(Scripts153.pageFullscreen(index)) { r2 ->
                    when {
                        r2?.contains("nobtn") == true -> raw(0)
                        r2?.contains("button") == true -> raw(800)
                    }
                }
            }, if (o != null) 160L else 0L)
        } }
    }

    /** A JS result string without its JSON quoting. */
    private fun jsString(r: String?): String =
        if (r != null && r.startsWith("\"")) runCatching { JSONArray("[$r]").getString(0) }.getOrDefault(r) else r ?: ""

    /** One real finger tap at view pixel ([x], [y]) on [v] (gives the page a user activation). */
    private fun injectTap(v: View, x: Float, y: Float) {
        if (x < 0f || y < 0f || x > v.width || y > v.height) return
        val props = arrayOf(android.view.MotionEvent.PointerProperties().apply { id = 0; toolType = android.view.MotionEvent.TOOL_TYPE_FINGER })
        fun ev(down: Long, t: Long, action: Int): android.view.MotionEvent {
            val pc = android.view.MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 0.05f }
            return android.view.MotionEvent.obtain(down, t, action, 1, props, arrayOf(pc), 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
        }
        val t0 = SystemClock.uptimeMillis()
        ev(t0, t0, android.view.MotionEvent.ACTION_DOWN).let { e -> runCatching { v.dispatchTouchEvent(e) }; e.recycle() }
        main.postDelayed({
            val e = ev(t0, SystemClock.uptimeMillis(), android.view.MotionEvent.ACTION_UP)
            runCatching { v.dispatchTouchEvent(e) }; e.recycle()
        }, 45)
    }

    fun scanMedia() { current?.webView?.evalJs(Scripts.MEDIA_SCAN, null) }

    fun copy(text: String) {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("link", text))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) show("Copied")
    }

    fun show(msg: String) { main.post { Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show() } }

    fun clearData(history: Boolean, cookies: Boolean, cache: Boolean) {
        if (history) {
            app.history.clear()
            tabs.forEach { it.webView?.clearHistory() }
            WebViewDatabase.getInstance(activity).clearHttpAuthUsernamePassword()
            @Suppress("DEPRECATION") WebViewDatabase.getInstance(activity).clearFormData()
        }
        if (cookies) {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
            GeolocationPermissions.getInstance().clearAll()
        }
        if (cache) {
            (tabs.firstNotNullOfOrNull { it.webView } ?: WebView(activity).also { w -> w.webViewClient = RendererSafeClient(); main.post { w.destroy() } }).clearCache(true)
            activity.cacheDir.deleteRecursively()
        }
        show("Browsing data cleared")
    }

    // ---------------------------------------------------------------- downloads

    fun startDownload(url: String, userAgent: String?, contentDisposition: String?, mime: String?, tab: BrowserTab? = current): Long? {
        if (url.startsWith("blob:") || url.startsWith("data:")) { show("This file is generated by the page and can't be downloaded directly"); return null }
        if (!activity.ensureStoragePermission { startDownload(url, userAgent, contentDisposition, mime, tab) }) return null
        return runCatching {
            val guessedMime = mime?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(MimeTypeMap.getFileExtensionFromUrl(url)) ?: mime
            val name = URLUtil.guessFileName(url, contentDisposition, guessedMime)
            val req = DownloadManager.Request(Uri.parse(url))
                .setTitle(name)
                .setDescription(UrlUtil.host(url) ?: "")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            if (!guessedMime.isNullOrBlank()) req.setMimeType(guessedMime)
            req.addRequestHeader("User-Agent", userAgent ?: defaultUa)
            if (tab?.incognito != true) CookieManager.getInstance().getCookie(url)?.let { req.addRequestHeader("Cookie", it) }
            tab?.url?.let { req.addRequestHeader("Referer", it) }
            val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val dmId = dm.enqueue(req)
            if (tab?.incognito != true) app.downloads.add(DownloadRecord(System.nanoTime(), dmId, name, url, guessedMime ?: "", System.currentTimeMillis()))
            show("Downloading $name")
            dmId
        }.onFailure { show("Download failed: ${it.message}") }.getOrNull()
    }

    // ---------------------------------------------------------------- media bar / player

    /** Download shown in the floating media bar (one at a time; the newest wins). */
    var barDownload by mutableStateOf<BarDownload?>(null)
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate +
        kotlinx.coroutines.CoroutineExceptionHandler { _, e -> CrashLog.caught("uiScope", e) })
    private val probeLimit = Semaphore(2)
    private var barJob: Job? = null

    /** Downloads a detected media file and follows its progress in the media bar. */
    fun downloadMedia(item: MediaItem, tab: BrowserTab? = current) {
        val mime = tab?.mediaMeta?.get(item.url)?.mime
        val id = startDownload(item.url, null, null, mime, tab) ?: return
        val name = URLUtil.guessFileName(item.url, null, mime)
        barJob?.cancel()
        barDownload = BarDownload(id, name, 0, tab?.mediaMeta?.get(item.url)?.size ?: -1, DownloadManager.STATUS_PENDING, item.kind)
        barJob = uiScope.launch {
            val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            while (isActive) {
                val st = withContext(Dispatchers.IO) {
                    runCatching {
                        dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                            if (!c.moveToFirst()) null
                            else Triple(c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                                c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                                c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)))
                        }
                    }.getOrNull()
                }
                if (st == null) { barDownload = null; break }
                val cur = barDownload ?: break
                barDownload = cur.copy(done = st.second, total = if (st.third > 0) st.third else cur.total, status = st.first)
                if (st.first == DownloadManager.STATUS_SUCCESSFUL) { delay(6000); if (barDownload?.dmId == id) barDownload = null; break }
                if (st.first == DownloadManager.STATUS_FAILED) { delay(4000); if (barDownload?.dmId == id) barDownload = null; break }
                delay(500)
            }
        }
    }

    fun dismissBarDownload() { barJob?.cancel(); barDownload = null }

    /** Learns size / type of a detected media file once, with a HEAD (or 1-byte range GET) request. */
    private fun probeMedia(tab: BrowserTab, item: MediaItem) {
        if (tab.mediaMeta.containsKey(item.url)) return
        if (item.kind == "hls") { tab.mediaMeta[item.url] = MediaMeta(); probeHls(tab, item); return }
        tab.mediaMeta[item.url] = MediaMeta()
        val ua = defaultUa
        val cookie = if (tab.incognito) null else runCatching { CookieManager.getInstance().getCookie(item.url) }.getOrNull()
        val referer = tab.url
        uiScope.launch {
            val meta = withContext(Dispatchers.IO) { probeLimit.withPermit { MediaProbe.probe(item.url, ua, cookie, referer) } }
            if (tab.media.any { it.url == item.url }) tab.mediaMeta[item.url] = meta
        }
    }

    /** Opens the built-in player. [sources] = other qualities of the same media (label to url). */
    fun openPlayer(url: String, title: String?, sources: List<Pair<String, String>> = emptyList(), tab: BrowserTab? = current, positionMs: Long = 0, pip: Boolean = false, audioUrl: String? = null,
                   offer: DlOffer? = null) {
        val i = Intent(activity, PlayerActivity::class.java)
            .putExtra(PlayerActivity.EXTRA_POSITION, positionMs)
            .putExtra(PlayerActivity.EXTRA_START_PIP, pip)
            .putExtra(PlayerActivity.EXTRA_URL, url)
            .putExtra(PlayerActivity.EXTRA_TITLE, title ?: URLUtil.guessFileName(url, null, null))
            .putExtra(PlayerActivity.EXTRA_UA, defaultUa)
        if (url.startsWith("http")) {
            audioUrl?.takeIf { it.startsWith("http") && it != url }?.let { i.putExtra(PlayerActivity.EXTRA_AUDIO_URL, it) }
            // The player may offer Download in its menu (never for YouTube / DRM / generated URLs).
            i.putExtra(PlayerActivity.EXTRA_CAN_DOWNLOAD, !com.nymbrows.browser.core.MediaPairing.isExcluded(url) && tab?.let { isYouTubeTab(it) } != true)
            tab?.url?.let { i.putExtra(PlayerActivity.EXTRA_REFERER, it) }
            offer?.let { i.putExtra(PlayerActivity.EXTRA_OFFER, it.toJson()) }
            if (tab?.incognito != true) runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()?.let { i.putExtra(PlayerActivity.EXTRA_COOKIE, it) }
        } else i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (sources.size > 1) {
            i.putExtra(PlayerActivity.EXTRA_SOURCE_LABELS, sources.map { it.first }.toTypedArray())
            i.putExtra(PlayerActivity.EXTRA_SOURCE_URLS, sources.map { it.second }.toTypedArray())
        }
        runCatching { activity.startActivity(i) }.onFailure { show("Couldn't open the player") }
    }

    /** Plays a finished download from DownloadManager in the built-in player. */
    fun playDownload(dmId: Long, title: String) {
        val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val uri = runCatching { dm.getUriForDownloadedFile(dmId) }.getOrNull()
        if (uri == null) { show("The file isn't ready yet"); return }
        openPlayer(uri.toString(), title, tab = null)
    }

    // ---------------------------------------------------------------- media detection / video toolbar / downloads

    private fun normalizeMediaUrl(u: String): String {
        if (!u.contains("bytestart=") && !u.contains("byteend=")) return u
        var r = u.replace(Regex("[&?](bytestart|byteend)=\\d+"), "")
        if (!r.contains('?') && r.contains('&')) r = r.replaceFirst('&', '?')
        return r
    }

    private fun knownVariant(tab: BrowserTab, url: String) =
        tab.hlsVariants.values.any { l -> l.any { it.url == url || it.audioUrl == url } }

    /** Adds a detected media file (dedupes HLS variant / audio playlists that belong to a master already listed). */
    fun addDetected(tab: BrowserTab, item: MediaItem) {
        if (item.url.startsWith("blob:") || item.url.startsWith("data:")) return
        if (item.kind == "hls" && knownVariant(tab, item.url)) return
        // Segments of an HLS / DASH stream are not separate videos.
        if (item.kind != "hls" && tab.media.any { it.kind == "hls" } && SEGMENT_RE.containsMatchIn(item.url.substringBefore('?'))) return
        tab.addMedia(item)
    }

    private fun mediaHeaders(tab: BrowserTab?, url: String): Triple<String, String?, String?> {
        val cookie = if (tab?.incognito == true) null else runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        return Triple(defaultUa, tab?.url, cookie)
    }

    /** Reads an HLS playlist once: a master lists its qualities, a media playlist its duration. */
    private fun probeHls(tab: BrowserTab, item: MediaItem) {
        val (ua, ref, cookie) = mediaHeaders(tab, item.url)
        uiScope.launch {
            val res = withContext(Dispatchers.IO) {
                probeLimit.withPermit {
                    runCatching {
                        val http = com.nymbrows.browser.core.Net.get(activity)
                        fun get(u: String): String {
                            val b = okhttp3.Request.Builder().url(u).header("User-Agent", ua)
                            ref?.let { b.header("Referer", it) }; cookie?.let { b.header("Cookie", it) }
                            return http.newCall(b.build()).execute().use { r -> if (!r.isSuccessful) error("HTTP ${r.code}"); r.body?.string() ?: "" }
                        }
                        val text = get(item.url)
                        if (Hls.isMaster(text)) {
                            val vs = Hls.parseMaster(text, item.url)
                            val dur = vs.lastOrNull()?.let { v -> runCatching { Hls.parseMedia(get(v.url), v.url) }.getOrNull() }
                            Triple(vs, dur?.duration ?: 0.0, dur?.drm == true)
                        } else {
                            val m = Hls.parseMedia(text, item.url)
                            Triple(emptyList(), m.duration, m.drm || m.live)
                        }
                    }.getOrNull()
                }
            }
            if (res == null) { tab.mediaMeta[item.url] = MediaMeta(done = true); return@launch }
            val (vs, dur, bad) = res
            if (bad) { tab.media.removeAll { it.url == item.url }; return@launch }
            if (vs.isNotEmpty()) {
                tab.hlsVariants[item.url] = vs
                tab.media.removeAll { m -> m.url != item.url && vs.any { it.url == m.url || it.audioUrl == m.url } }
            } else if (knownVariant(tab, item.url)) { tab.media.removeAll { it.url == item.url }; return@launch }
            tab.hlsDuration[item.url] = dur
            tab.mediaMeta[item.url] = MediaMeta(size = -1, mime = "application/x-mpegURL", done = true)
        }
    }

    /** Shown when the video on screen can't be mapped to its file with certainty (v1.5.3). */
    private val notDetected = "Couldn't detect this video, play it for a second and try again"

    /**
     * Measures every <video> on the page right now and picks the one on screen (largest visible area,
     * at least 50 % visible, preferring one that plays and advances): never a cached element.
     */
    fun pickVideo(tab: BrowserTab, target: VideoInfo? = null, cb: (VideoCandidate?, List<VideoCandidate>) -> Unit) {
        val wv = tab.webView ?: run { cb(null, emptyList()); return }
        wv.evalJs("window.__nymVideoList?window.__nymVideoList():'null'") { r ->
            val list = VideoPick.parseList(r)
            // A video the user long-pressed: exactly that element (same index and source) or nothing.
            val c = if (target != null) VideoPick.byTarget(list, target.index, target.src) else VideoPick.choose(list)
            cb(c, list)
        }
    }

    /** <video> elements on the page that have a source (an unmapped HLS master is only trusted when there is one). */
    private fun videosOnPage(all: List<VideoCandidate>) = all.count { it.src.isNotEmpty() }

    private fun sniffed(tab: BrowserTab) = tab.media.filter { it.kind == "video" || it.kind == "audio" || it.kind == "hls" }.map { it.url }

    fun isYouTubeTab(tab: BrowserTab?) = tab?.pageHost?.let { isYouTube(it) } == true

    /** Video toolbar: open the video on screen in the NymBrows player (fullscreen or picture-in-picture). */
    fun videoToPlayer(pip: Boolean, target: VideoInfo? = null) {
        val tab = current ?: return
        val wv = tab.webView ?: return
        if (isYouTubeTab(tab)) {
            // YouTube is never played natively (no stream is read): the page's own player goes fullscreen / floats.
            pickVideo(tab, target) { c, _ ->
                if (target != null && c == null) { show(notDetected); return@pickVideo }
                val ix = c?.index ?: -1
                if (pip) floatVideo(ix) else pageFullscreen(tab, ix)
            }
            return
        }
        pickVideo(tab, target) { c, all ->
            val st = c?.let { StreamResolver.resolve(it, sniffed(tab), videosOnPage(all)) }
            if (c == null || st == null) {
                // A video we can't map (DRM, worker-fed MSE): Float still works with the page's own player,
                // for that same element only.
                if (pip && c != null) floatVideo(c.index) else show(notDetected)
                return@pickVideo
            }
            val pos = (c.time * 1000).toLong()
            val offer = buildOfferNow(tab, c, st)
            wv.evalJs("window.__nymVideoPause&&window.__nymVideoPause()", null)
            openPlayer(st.url, captionOr(tab, c), emptyList(), tab, pos, pip, st.audioUrl, offer)
        }
    }

    private fun captionOr(tab: BrowserTab, c: VideoCandidate): String = tab.title.ifBlank { c.title }

    private fun offerOptions(tab: BrowserTab, c: VideoCandidate, st: ResolvedStream): List<DlOption> {
        if (st.kind == "hls") {
            val vs = tab.hlsVariants[st.url]
            if (!vs.isNullOrEmpty()) return vs.map { v -> DlOption(v.url, v.height, v.width, v.bandwidth, MediaReps.codecName(v.codecs ?: ""), v.audioUrl, hls = true) }
        }
        return OfferBuilder.options(st, tab.reps.toList(), c.width, c.height)
    }

    private fun offerDuration(c: VideoCandidate, st: ResolvedStream): Double =
        c.duration.takeIf { it > 0 } ?: MediaPairing.durationOf(st.url) ?: 0.0

    /** Offer without a thumbnail (for the player's ⋮ › Download). */
    private fun buildOfferNow(tab: BrowserTab, c: VideoCandidate, st: ResolvedStream): DlOffer {
        val (ua, ref, cookie) = mediaHeaders(tab, st.url)
        return DlOffer(captionOr(tab, c), null, offerDuration(c, st), offerOptions(tab, c, st), tab.url, ua, ref, cookie, tab.pageHost?.removePrefix("www.") ?: "")
    }

    /** Download sheet for the video on screen (the pill's Download / Save to Playlist, the toolbar's media button). */
    fun openQualitySheet(playlist: Boolean, target: VideoInfo? = null) {
        val tab = current ?: return
        if (isYouTubeTab(tab)) { show("YouTube videos can't be downloaded"); return }
        scanMedia()
        pickVideo(tab, target) { c, all ->
            if (c == null) {
                // No video on screen: pages that only link to media files keep the plain list. Never when the
                // user pointed at a video, or a video plays / streams (MSE) on the page: the list would then
                // hold other videos' files.
                if (target == null && all.none { it.playing || it.src.startsWith("blob:") } && tab.media.isNotEmpty()) qualitySheetPlaylist = playlist
                else show(notDetected)
                return@pickVideo
            }
            val st = StreamResolver.resolve(c, sniffed(tab), videosOnPage(all)) ?: run { show(notDetected); return@pickVideo }
            uiScope.launch {
                if (st.kind == "hls" && !tab.hlsVariants.containsKey(st.url)) {
                    loadHlsVariants(tab, MediaItem(st.url, "hls", tab.title))
                    repeat(15) { if (!tab.hlsVariants.containsKey(st.url) && tab.mediaMeta[st.url]?.done != true) kotlinx.coroutines.delay(200) }
                }
                val base = buildOfferNow(tab, c, st).copy(preferPrivate = playlist)
                val wv = tab.webView ?: return@launch
                wv.evalJs("(function(){try{var i=${c.index};return JSON.stringify({cap:window.__nymCaption?__nymCaption(i):'',frame:window.__nymFrame?__nymFrame(i,360):'',poster:window.__nymPosterOf?__nymPosterOf(i):''});}catch(e){return '{}';}})()") { r ->
                    val o = runCatching { JSONObject(if (r != null && r.startsWith("\"")) JSONArray("[$r]").getString(0) else r ?: "{}") }.getOrNull() ?: JSONObject()
                    val cap = o.optString("cap").trim().ifBlank { base.title }
                    val frame = o.optString("frame"); val poster = o.optString("poster")
                    uiScope.launch {
                        val thumb = withContext(Dispatchers.IO) { if (frame.startsWith("data:image")) MediaSave.saveThumb(activity, frame) else null }
                        val offer = base.copy(title = cap, thumb = thumb)
                        downloadOffer = offer
                        if (thumb == null && poster.startsWith("http")) {
                            val p = withContext(Dispatchers.IO) { MediaSave.fetchThumb(activity, poster, base.ua, tab.url) }
                            if (p != null && downloadOffer === offer) downloadOffer = offer.copy(thumb = p)
                        }
                    }
                }
            }
        }
    }

    fun loadHlsVariants(tab: BrowserTab, item: MediaItem) {
        if (!tab.hlsVariants.containsKey(item.url) && tab.mediaMeta[item.url]?.done != true) probeHls(tab, item)
    }

    private fun cleanTitle(tab: BrowserTab?): String =
        (tab?.title ?: "video").replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), " ").replace(Regex("\\s+"), " ").trim().take(60).ifBlank { "video" }

    /** Starts a media download (direct file or HLS stream) in NymBrows' own download manager. */
    fun enqueueMedia(tab: BrowserTab?, url: String, hls: Boolean, quality: String, audioUrl: String?, toPlaylist: Boolean, folder: String = "Saved") {
        if (!toPlaylist && !activity.ensureStoragePermission { enqueueMedia(tab, url, hls, quality, audioUrl, toPlaylist, folder) }) return
        val (ua, ref, cookie) = mediaHeaders(tab, url)
        val ext = if (hls) "mp4" else url.substringBefore('?').substringAfterLast('.', "mp4").lowercase().takeIf { it.length in 2..4 } ?: "mp4"
        val base = cleanTitle(tab) + if (quality.isNotBlank()) " ($quality)" else ""
        val task = DlTask(System.nanoTime(), url, tab?.title ?: base, "$base.$ext", hls, quality, audioUrl, toPlaylist, folder,
            ua, ref, cookie, tab?.url, mime = if (ext == "webm") "video/webm" else if (ext in listOf("mp3", "m4a", "aac", "opus", "ogg", "flac", "wav")) "audio/$ext" else "video/mp4")
        DownloadEngine.enqueue(activity, task)
        show(if (toPlaylist) "Saving to Playlist…" else "Downloading ${task.fileName}")
    }

    fun openMediaTask(t: DlTask) {
        val uri = DownloadEngine.uriFor(activity, t) ?: run { show("File not found"); return }
        if (t.mime.startsWith("video") || t.mime.startsWith("audio") || t.fileName.endsWith(".ts")) openPlayer(uri.toString(), t.title, tab = null)
        else runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, t.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
            .onFailure { show("No app can open this file") }
    }

    fun shareMediaTask(t: DlTask) {
        val uri = DownloadEngine.uriFor(activity, t) ?: run { show("File not found"); return }
        runCatching {
            activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(t.mime).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share"))
        }
    }

    // ---------------------------------------------------------------- long press

    private fun handleLongPress(wv: WebView): Boolean {
        val r = wv.hitTestResult
        return when (r.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> { linkMenu = LinkMenu(r.extra, null); true }
            WebView.HitTestResult.IMAGE_TYPE -> { linkMenu = LinkMenu(null, r.extra); true }
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                val img = r.extra
                val h = Handler(Looper.getMainLooper()) { m: Message ->
                    linkMenu = LinkMenu(m.data.getString("url"), img, m.data.getString("title")); true
                }
                wv.requestFocusNodeHref(h.obtainMessage())
                true
            }
            else -> {
                val tab = tabs.firstOrNull { it.webView === wv }
                // On YouTube a long press belongs to the site (hold for 2x speed).
                if (tab != null && tab.touchOnVideo && !isYouTubeTab(tab)) {
                    wv.evalJs("window.__nymLongVideo?window.__nymLongVideo():'null'") { r -> parseVideo(r)?.let { linkMenu = LinkMenu(null, null, null, it) } }
                    true
                } else false
            }
        }
    }

    private fun parseVideo(r: String?): VideoInfo? = runCatching {
        val str = if (r != null && r.startsWith("\"")) JSONArray("[$r]").getString(0) else r
        if (str == null || str == "null") return null
        val o = JSONObject(str)
        VideoInfo(o.optString("src"), o.optDouble("time", 0.0), o.optDouble("dur", 0.0), o.optInt("w"), o.optInt("h"), o.optString("title"), o.optString("page"),
            o.optString("vurl"), o.optString("aurl"), o.optInt("i", -1))
    }.getOrNull()

    // ---------------------------------------------------------------- clients

    private inner class Client(private val tab: BrowserTab) : WebViewClient() {

        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? { if (view == null || request == null) return null; return CrashLog.guard("shouldInterceptRequest", null) { shouldInterceptRequest0(view, request) } }
        private fun shouldInterceptRequest0(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            if (request.isForMainFrame || !url.startsWith("http")) return null
            // YouTube's own page player: nothing on a YouTube page is intercepted or blocked (its player needs
            // its ad, stats and tracking requests; blocking them ended playback mid-video with "Something went
            // wrong"), and requests to YouTube / Google video hosts are never blocked on any page.
            if (tab.pageHost?.let { isYouTube(it) } == true || YT_REQUEST_HOST.containsMatchIn(url)) return null
            // Trusted sites (sign-in, GitHub, captcha / bot-check providers): nothing is blocked on their pages,
            // and requests to them are never blocked anywhere.
            // Google's sites (1.5.4, versionCode 15): nothing is blocked on their pages, as in a stock WebView
            // (their bot check needs its own gen_204 / csi / xjs / log requests). reCAPTCHA is never blocked
            // anywhere (trusted, see AuthHosts).
            val googleOk = AuthHosts.isGoogle(tab.pageUrl)
            if (tab.shieldOn && !googleOk && !AuthHosts.isTrusted(tab.pageUrl) && !AuthHosts.isTrusted(url)) {
                // v1.5.3: pre-roll video-ad requests (VAST / VMAP tags, IMA ad requests, video ad servers); the IMA SDK
                // loader itself stays, so players that need it get "no ad" and start the video.
                if (settings.adBlock && tab.pageHost?.let { !isYouTube(it) && settings.isVideoAdSkipOn(it) } == true &&
                    VIDEO_AD_REQ.containsMatchIn(url)) {
                    main.post { tab.blockedAds++; tab.logBlock(url, false); settings.totalBlocked = settings.totalBlocked + 1 }
                    return AdBlocker.emptyResponse()
                }
                val kind = AdBlocker.match(url, tab.pageHost, settings.adBlock, settings.trackerBlock)
                if (kind != null) {
                    main.post {
                        if (kind == AdBlocker.Kind.AD) tab.blockedAds++ else tab.blockedTrackers++
                        tab.logBlock(url, kind == AdBlocker.Kind.TRACKER)
                        settings.totalBlocked = settings.totalBlocked + 1
                    }
                    return AdBlocker.emptyResponse()
                }
            }
            if (settings.mediaDetection && MEDIA_EXT.containsMatchIn(url) && !EXCLUDED_MEDIA.containsMatchIn(url) && tab.pageHost?.let { isYouTube(it) } != true) {
                // Meta CDN (Instagram / Facebook) DASH: tell audio-only files apart from video files.
                val kind = when { HLS_EXT.containsMatchIn(url) -> "hls"; com.nymbrows.browser.core.MediaPairing.isAudioOnly(url) -> "audio"; else -> "video" }
                val clean = normalizeMediaUrl(url)
                main.post { addDetected(tab, MediaItem(clean, kind, tab.title)) }
            }
            return null
        }

        @Deprecated("API 23 only")
        override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean =
            if (view != null && url != null && android.os.Build.VERSION.SDK_INT < 24) CrashLog.guard("shouldOverrideUrlLoading(legacy)", false) { shouldOverrideUrlLoading0(view, LegacyRequest(url)) } else false

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean { if (view == null || request == null) return false; return CrashLog.guard("shouldOverrideUrlLoading", false) { shouldOverrideUrlLoading0(view, request) } }
        private fun shouldOverrideUrlLoading0(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme == "http" || scheme == "https") {
                val target = uri.toString()
                // pop-up guard for windows opened from a link: the first page must belong to the link's site
                tab.popupGuard?.let { guard ->
                    if (request.isForMainFrame && !AuthHosts.allowsPopups(UrlUtil.host(target)) && !AuthHosts.isSignIn(target)) {
                        val ts = siteOf(target)
                        if (AdBlocker.isPopupOrAdHost(target) || (ts != guard.first && ts != guard.second)) {
                            tab.popupGuard = null
                            notifyPopupBlocked(); main.post { closeTab(tab.id) }; return true
                        }
                    }
                }
                if (request.isForMainFrame && tab.shieldOn && settings.adBlock && settings.aggressiveBlocking &&
                    siteOf(target) != siteOf(tab.url) && AdBlocker.isPopupOrAdHost(target)) {
                    notifyPopupBlocked()
                    return true
                }
                // Tab another app opened for a login: an https link owned by an app (its OAuth callback) opens that app.
                if (tab.openedByApp && request.isForMainFrame && view.url != null && siteOf(target) != siteOf(view.url) &&
                    (request.isRedirectCompat() || !request.hasGesture()) && ExternalLinks.openAppLink(activity, target)) {
                    main.post { handedOffToApp(tab) }
                    return true
                }
                if (scheme == "http" && settings.httpsUpgrade && request.isForMainFrame) {
                    val host = uri.host ?: return false
                    if (host !in failedHttpsHosts && !isLocalHost(host)) {
                        val https = uri.buildUpon().scheme("https").build().toString()
                        tab.upgradedFrom = uri.toString()
                        applyUaFor(tab, https)
                        view.loadUrl(https, extraHeaders())
                        return true
                    }
                }
                // Main-frame navigation to a site that needs a different user agent (e.g. into or out of Google
                // sign-in): switch it, then restart this GET navigation so its request already carries it.
                if (request.isForMainFrame && applyUaFor(tab, target) && (request.method ?: "GET").equals("GET", true)) {
                    view.loadUrl(target, extraHeaders())
                    return true
                }
                return false
            }
            if (scheme == "about" || scheme == "data" || scheme == "blob" || scheme == "javascript") return false
            // External app schemes: custom app callbacks (fb…://, twitterkit-…://, game schemes), intent:// with
            // browser_fallback_url / Play Store fallback, market:, mailto:, tel: … (also reached via a server 302).
            val userTap = !request.isRedirectCompat() && request.hasGesture()
            // YouTube's own "open in app" jump (intent:// / vnd.youtube: without a tap) is never followed (v1.5.3).
            if (ExternalLinks.blocksAutoAppLink(UrlUtil.host(view.url) ?: tab.pageHost, uri.toString(), userTap)) return true
            val automatic = !userTap || AuthHosts.isSignIn(view.url)
            ExternalLinks.open(activity, uri.toString(), { view.loadUrl(it, extraHeaders()) }) {
                if (automatic && tab.openedByApp) main.post { handedOffToApp(tab) }
            }
            return true
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) { if (view == null || url == null || view.isDestroyedSafe) return; CrashLog.guard("onPageStarted") { onPageStarted0(view, url, favicon) } }
        private fun onPageStarted0(view: WebView, url: String, favicon: Bitmap?) {
            Crumb.add("onPageStarted tab ${tab.id} ${UrlUtil.host(url) ?: url.take(40)}")
            if (ExternalLinks.isExternalScheme(url)) {
                view.stopLoading()
                // No gesture information here: on YouTube an app link reaching onPageStarted is treated as automatic.
                if (ExternalLinks.blocksAutoAppLink(tab.pageHost, url, userTap = false)) return
                ExternalLinks.open(activity, url, { view.loadUrl(it, extraHeaders()) }) { if (tab.openedByApp) main.post { handedOffToApp(tab) } }
                return
            }
            val host = UrlUtil.host(url)
            tab.pageUrl = url
            if (url.startsWith("http")) applyUaFor(tab, url)
            val authPage = AuthHosts.isTrusted(url) || AuthHosts.allowsPopups(host)
            runCatching { view.settings.javaScriptCanOpenWindowsAutomatically = authPage }
            applyCookies(tab)
            tab.googleBlocked = AuthHosts.isGoogleRejected(url)
            if (AuthHosts.isGoogleSignIn(url) && !tab.googleBlocked) tab.lastGoogleUrl = url
            if (host != tab.pageHost) { tab.blockedAds = 0; tab.blockedTrackers = 0; tab.media.clear(); tab.mediaMeta.clear(); tab.hlsVariants.clear(); tab.reps.clear() }
            tab.resetPageState()
            if (tab.id == currentId) { pickerActive = false; if (qualitySheetPlaylist != null) qualitySheetPlaylist = null }
            tab.pageHost = host
            tab.shieldOn = settings.isShieldOn(host)
            tab.url = url
            tab.loading = true
            tab.isSecure = url.startsWith("https://")
            tab.favicon = favicon?.asImageBitmap()
            if (tab.id == currentId) barsVisible = true
            tab.popupGuard?.let { guard ->
                val ts = siteOf(url)
                if (url.startsWith("http") && !authPage && (AdBlocker.isPopupOrAdHost(url) || (ts != guard.first && ts != guard.second))) {
                    tab.popupGuard = null; view.stopLoading(); notifyPopupBlocked(); main.post { closeTab(tab.id) }; return
                }
                if (url.startsWith("http")) tab.popupGuard = null
            }
            if (!upgradeMatches(url)) tab.upgradedFrom = null
        }

        private fun upgradeMatches(url: String) = tab.upgradedFrom?.let { url == it.replaceFirst("http://", "https://") } ?: false

        override fun onPageCommitVisible(view: WebView?, url: String?) { if (view == null || url == null || view.isDestroyedSafe) return; CrashLog.guard("onPageCommitVisible") { onPageCommitVisible0(view, url) } }
        private fun onPageCommitVisible0(view: WebView, url: String) {
            Crumb.add("onPageCommitVisible tab ${tab.id}")
            injectPageScripts(view)
            injectLayoutScripts(view)
            if (settings.pureBlackWeb) applyPureBlack(view, tab)
        }

        override fun onPageFinished(view: WebView?, url: String?) { if (view == null || url == null || view.isDestroyedSafe) return; CrashLog.guard("onPageFinished") { onPageFinished0(view, url) } }
        private fun onPageFinished0(view: WebView, url: String) {
            Crumb.add("onPageFinished tab ${tab.id} ${UrlUtil.host(url) ?: url.take(40)}")
            tab.loading = false
            tab.progress = 100
            tab.canGoBack = view.canGoBack(); tab.canGoForward = view.canGoForward()
            injectEarlyFallback(view, tab)
            injectPageScripts(view)
            injectLayoutScripts(view)
            if (settings.pureBlackWeb) applyPureBlack(view, tab)
            main.postDelayed({ if (tab.webView === view) { injectLayoutScripts(view); if (settings.pureBlackWeb) applyPureBlack(view, tab) } }, 1600)
            afterLoadTranslate(tab, view)
            runUserScripts(view)
            if (AuthHosts.isGoogleSignIn(url)) checkGoogleBlocked(tab, view)
            if (settings.mediaDetection) view.evalJs(Scripts.MEDIA_SCAN, null)
            if (!tab.incognito && !tab.showHome) app.history.record(view.title ?: tab.title, url)
            if (!tab.incognito) runCatching { CookieManager.getInstance().flush() }
            if (tab.id == currentId) saveSession()
        }

        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) { if (view == null || url == null || view.isDestroyedSafe) return; CrashLog.guard("doUpdateVisitedHistory") { doUpdateVisitedHistory0(view, url, isReload) } }
        private fun doUpdateVisitedHistory0(view: WebView, url: String, isReload: Boolean) {
            if (tab.url != null && tab.url != url && !tab.loading) {
                // Single-page-app navigation: re-check colours / bottom bar once the new view has rendered.
                main.postDelayed({ if (tab.webView === view) { injectLayoutScripts(view); if (settings.pureBlackWeb) applyPureBlack(view, tab) } }, 900)
                tab.playingVideo = null; tab.lastVideo = null
            }
            tab.url = url
            tab.pageUrl = url
            tab.canGoBack = view.canGoBack(); tab.canGoForward = view.canGoForward()
            if (AuthHosts.isGoogleSignIn(url)) {
                if (AuthHosts.isGoogleRejected(url)) tab.googleBlocked = true
                main.postDelayed({ if (tab.webView === view) checkGoogleBlocked(tab, view) }, 1200)
            } else if (tab.googleBlocked) tab.googleBlocked = false
        }

        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) { if (view == null || request == null || error == null) return; CrashLog.guard("onReceivedError") { onReceivedError0(view, request, error) } }
        private fun onReceivedError0(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            val failed = request.url.toString()
            if (ExternalLinks.isExternalScheme(failed)) {
                // A redirect to an app scheme that this WebView turned into ERR_UNKNOWN_URL_SCHEME.
                if (view.canGoBack()) view.goBack() else view.stopLoading()
                if (ExternalLinks.blocksAutoAppLink(UrlUtil.host(view.url) ?: tab.pageHost, failed, userTap = false)) return
                ExternalLinks.open(activity, failed, { view.loadUrl(it, extraHeaders()) }) { if (tab.openedByApp) main.post { handedOffToApp(tab) } }
                return
            }
            val from = tab.upgradedFrom ?: return
            val u = request.url.toString()
            if (u == from.replaceFirst("http://", "https://")) {
                Uri.parse(from).host?.let { failedHttpsHosts.add(it) }
                tab.upgradedFrom = null
                view.loadUrl(from, extraHeaders())
            }
        }

        override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean { if (view == null || detail == null) return true; return CrashLog.guard("onRenderProcessGone", true) { onRenderProcessGone0(view, detail) } }
        private fun onRenderProcessGone0(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
            // Renderer crashed or was killed: rebuild this tab's WebView instead of crashing the app.
            // v1.5.5: never in a loop: a page whose renderer dies again within 20 s is not reloaded again.
            Crumb.add("renderer gone tab ${tab.id} crashed=${if (android.os.Build.VERSION.SDK_INT >= 26) detail.didCrash() else "?"} host=${UrlUtil.host(tab.url)}")
            CrashLog.caught("Renderer gone (crashed=${if (android.os.Build.VERSION.SDK_INT >= 26) detail.didCrash() else "?"}) on ${UrlUtil.host(tab.url)}", RuntimeException("render process gone"))
            val url = tab.url
            val now = android.os.SystemClock.elapsedRealtime()
            val again = now - tab.rendererGoneAt < 20_000
            tab.rendererGoneAt = now
            // The dead WebView must leave the view tree and be destroyed now (the API contract): left attached,
            // the host keeps drawing / calling into a WebView without a renderer. Only the replacement WebView
            // is created later, never inside this callback (other WebViews on the same renderer are still
            // being told about the same exit).
            if (tab.webView === view) runCatching { destroy(tab) }
            else runCatching { (view.parent as? android.view.ViewGroup)?.removeView(view); view.destroy() }
            main.post {
                if (url != null && !tab.showHome && tabs.any { it === tab } && tab.webView == null) {
                    if (again) { tab.pendingUrl = url; show("This page keeps crashing. Tap reload to try again") }
                    else if (tab.id == currentId) { ensureWebView(tab); load(tab, url); show("Page crashed and was reloaded") } else tab.pendingUrl = url
                }
            }
            return true
        }

        override fun onReceivedSslError(view: WebView?, handler: android.webkit.SslErrorHandler?, error: android.net.http.SslError?) { if (view == null || handler == null || error == null) return; CrashLog.guard("onReceivedSslError") { runCatching { onReceivedSslError0(view, handler, error) }.onFailure { e -> runCatching { handler.cancel() }; throw e } } }
        private fun onReceivedSslError0(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) {
            val from = tab.upgradedFrom
            if (from != null && error.url == from.replaceFirst("http://", "https://")) {
                Uri.parse(from).host?.let { failedHttpsHosts.add(it) }
                tab.upgradedFrom = null
                handler.cancel()
                view.loadUrl(from, extraHeaders())
                return
            }
            handler.cancel()
            show("Blocked: this site's security certificate isn't valid")
        }
    }

    private fun isLocalHost(h: String) = h == "localhost" || h.endsWith(".local") || Regex("^(10|127|192\\.168|172\\.(1[6-9]|2\\d|3[01]))\\.").containsMatchIn(h)

    private fun injectPageScripts(view: WebView) {
        val tab = tabs.firstOrNull { it.webView === view } ?: return
        if (AuthHosts.isTrusted(view.url)) return
        Crumb.add("inject page scripts (cosmetic/night/user css) tab ${tab.id}")
        if (tab.shieldOn && settings.adBlock && settings.cosmeticFilter && AdBlocker.loaded) {
            val host = UrlUtil.host(view.url) ?: tab.pageHost
            view.evalJs(Scripts.cosmetic(AdBlocker.cssFor(host)), null)
            // Generic token scanning watches the whole DOM; heavy single-page apps (YouTube, Instagram,
            // Facebook) re-render constantly, so they only get their site-specific CSS (smoother scrolling).
            if (host == null || !isHeavyApp(host)) view.evalJs(Scripts.COSMETIC_TOKENS, null)
        }
        if (settings.webNightMode && !settings.pureBlackWeb) view.evalJs(Scripts.NIGHT_ON, null)
        if (tab.shieldOn && settings.adBlock) {
            val css = AdBlocker.userCssFor(UrlUtil.host(view.url) ?: tab.pageHost)
            if (css.isNotBlank()) view.evalJs(Scripts14.userCss(css), null)
        }
    }

    /** Page colour sampler + bottom spacer for the floating controls. */
    private fun injectLayoutScripts(view: WebView) {
        if (!settings.javaScript) return
        if (AuthHosts.isTrusted(view.url)) return
        Crumb.add("inject PAGE_COLORS + spacer")
        view.evalJs(Scripts14.PAGE_COLORS, null)
        run {
            val navDp = (activity.window.decorView.rootWindowInsets?.let {
                androidx.core.view.WindowInsetsCompat.toWindowInsetsCompat(it).getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars()).bottom
            } ?: 0) / activity.resources.displayMetrics.density
            view.evalJs(Scripts14.spacer((PIECE_BOTTOM_DP + navDp).toInt()), null)
        }
    }

    /** Simple userscripts: JSON list of {name, match, code, on}; match is a host suffix or "*". */
    private fun runUserScripts(view: WebView) {
        val raw = settings.userScripts
        if (raw.length < 5) return
        val host = UrlUtil.host(view.url) ?: return
        if (AuthHosts.isTrusted(view.url)) return
        runCatching {
            val a = JSONArray(raw)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                if (!o.optBoolean("on", true)) continue
                val m = o.optString("match").trim().lowercase()
                val hit = m == "*" || m.split(',').map { it.trim().removePrefix("*.") }.any { it.isNotEmpty() && (host == it || host.endsWith(".$it")) }
                if (hit) Crumb.add("userscript ${o.optString("name").take(30)}")
                if (hit) view.evalJs("(function(){try{" + o.optString("code") + "\n}catch(e){console.error('NymBrows userscript',e)}})();", null)
            }
        }
    }

    private inner class Chrome(private val tab: BrowserTab) : WebChromeClient() {
        override fun onProgressChanged(view: WebView?, newProgress: Int) { if (view == null || view.isDestroyedSafe) return; CrashLog.guard("onProgressChanged") { onProgressChanged0(view, newProgress) } }
        private fun onProgressChanged0(view: WebView, newProgress: Int) {
            tab.progress = newProgress
            tab.loading = newProgress < 100
        }

        override fun onReceivedTitle(view: WebView?, title: String?) { if (view == null) return; CrashLog.guard("onReceivedTitle") { onReceivedTitle0(view, title) } }
        private fun onReceivedTitle0(view: WebView, title: String?) {
            if (!title.isNullOrBlank()) {
                tab.title = title
                if (!tab.incognito) view.url?.let { app.history.updateTitle(it, title) }
            }
        }

        override fun onReceivedIcon(view: WebView?, icon: Bitmap?) { if (view == null) return; CrashLog.guard("onReceivedIcon") { onReceivedIcon0(view, icon) } }
        private fun onReceivedIcon0(view: WebView, icon: Bitmap?) {
            tab.faviconBitmap = icon
            tab.favicon = icon?.asImageBitmap()
            if (icon != null && !tab.incognito) Favicons.storeCaptured(view.url ?: tab.url, icon)
        }

        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) { if (view == null || callback == null) return; CrashLog.guard("onShowCustomView") { onShowCustomView0(view, callback) } }
        private fun onShowCustomView0(view: View, callback: CustomViewCallback) {
            if (customView != null) { callback.onCustomViewHidden(); return }
            customView = view
            customViewCallback = callback
            fsLocked = false
            fsUserRotated = false
            fsTouchTick++
            barsVisible = true
            // Immersive (bars come back with a swipe and hide again) for the whole fullscreen session.
            activity.setFullscreen(true)
            fullscreenOrientation(tab)
            if (pendingPip) { pendingPip = false; main.postDelayed({ activity.enterPip() }, 300) }
        }

        override fun onHideCustomView() { CrashLog.guard("onHideCustomView") { onHideCustomView0() } }
        private fun onHideCustomView0() { exitFullscreen() }

        override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean { if (view == null || resultMsg == null) return false; return CrashLog.guard("onCreateWindow", false) { onCreateWindow0(view, isDialog, isUserGesture, resultMsg) } }
        private fun onCreateWindow0(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            // Sign-in flows open pop-ups (OAuth windows): always allowed on sign-in sites.
            val authOpener = AuthHosts.allowsPopups(tab.pageHost) || AuthHosts.isSignIn(tab.pageUrl)
            if (!isUserGesture && !authOpener) { notifyPopupBlocked(); return false }
            var guard: Pair<String?, String?>? = null
            if (!authOpener && tab.shieldOn && settings.adBlock && settings.aggressiveBlocking) {
                // Only a tap on a real link may open a window, and the new page must belong to that link's
                // site (or this site). Pop-unders fired from a tap anywhere else are refused.
                val hit = view.hitTestResult
                val isLink = hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE || hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
                val href = hit.extra
                // A tap on a button (not a link) may open a window only toward a sign-in site ("Sign in with Google").
                if (!isLink && !isUserGesture) { notifyPopupBlocked(); return false }
                if (href != null && href.startsWith("http") && AdBlocker.isPopupOrAdHost(href) && siteOf(href) != siteOf(tab.url)) { notifyPopupBlocked(); return false }
                guard = (if (href != null && href.startsWith("http")) siteOf(href) else siteOf(tab.url)) to siteOf(tab.url)
            }
            val newTab = newTab(null, tab.incognito, true, tab.id)
            newTab.popupGuard = guard
            newTab.showHome = false
            val wv = ensureWebView(newTab)
            val transport = resultMsg.obj as WebView.WebViewTransport
            transport.webView = wv
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView?) { if (window == null) return; CrashLog.guard("onCloseWindow") { onCloseWindow0(window) } }
        private fun onCloseWindow0(window: WebView) {
            // window.close() from the page: never destroy a WebView inside its own callback.
            tabs.firstOrNull { it.webView === window }?.let { t -> main.post { closeTab(t.id) } }
        }

        override fun onShowFileChooser(webView: WebView?, filePathCallback: ValueCallback<Array<Uri>>?, fileChooserParams: FileChooserParams?): Boolean { if (webView == null || filePathCallback == null || fileChooserParams == null) return false; return CrashLog.guard("onShowFileChooser", false) { onShowFileChooser0(webView, filePathCallback, fileChooserParams) } }
        private fun onShowFileChooser0(webView: WebView, filePathCallback: ValueCallback<Array<Uri>>, fileChooserParams: FileChooserParams): Boolean {
            fileCallback?.onReceiveValue(null)
            fileCallback = filePathCallback
            return activity.launchFileChooser(fileChooserParams)
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) { if (origin == null || callback == null) return; CrashLog.guard("onGeolocationPermissionsShowPrompt") { onGeolocationPermissionsShowPrompt0(origin, callback) } }
        private fun onGeolocationPermissionsShowPrompt0(origin: String, callback: GeolocationPermissions.Callback) {
            if (tab.incognito) { callback.invoke(origin, false, false); return }
            permissionPrompt = SitePermission.Geo(origin, callback)
        }

        override fun onPermissionRequest(request: PermissionRequest?) { if (request == null) return; CrashLog.guard("onPermissionRequest") { onPermissionRequest0(request) } }
        private fun onPermissionRequest0(request: PermissionRequest) {
            main.post { permissionPrompt = SitePermission.Media(request.origin.toString(), request) }
        }

        override fun onPermissionRequestCanceled(request: PermissionRequest?) { if (request == null) return; CrashLog.guard("onPermissionRequestCanceled") { onPermissionRequestCanceled0(request) } }
        private fun onPermissionRequestCanceled0(request: PermissionRequest) {
            if ((permissionPrompt as? SitePermission.Media)?.request === request) permissionPrompt = null
        }

        override fun getDefaultVideoPoster(): Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    }

    /**
     * YouTube's player showed an error ("Something went wrong"): reload the page once for that video.
     * If it is an embed error (101 / 150 / 152 / 153) and still fails, retry once with the desktop UA.
     */
    internal fun onPlayerError(tab: BrowserTab, text: String) {
        val wv = tab.webView ?: return
        val url = wv.url ?: return
        if (!UrlUtil.host(url).orEmpty().let { isYouTube(it) }) return
        val key = url.substringBefore('#')
        val embed = Regex("\\b(101|150|152|153)\\b|embed", RegexOption.IGNORE_CASE).containsMatchIn(text)
        when {
            tab.ytReloadedFor != key -> { tab.ytReloadedFor = key; wv.reload() }
            embed && !tab.ytDesktopFallback && !tab.desktopMode -> {
                tab.ytDesktopFallback = true
                applyUaFor(tab, url); wv.reload()
            }
        }
    }

    /** Orientation before page fullscreen started (restored when it ends); null = not changed by us. */
    private var orientationBeforeFs: Int? = null
    /** The user turned the screen with the overlay's Rotate button: the video's size no longer decides. */
    private var fsUserRotated = false

    /** Fullscreen overlay: touch lock (only the unlock handle takes touches) and its show-on-tap pulse. */
    var fsLocked by mutableStateOf(false)
    var fsTouchTick by mutableStateOf(0)
    fun onFsTouch() { fsTouchTick++ }

    /** Sets the activity orientation for page fullscreen, remembering the one to restore (guarded helper). */
    private fun setFsOrientation(o: Int) {
        if (orientationBeforeFs == null) orientationBeforeFs = activity.requestedOrientation
        activity.setOrientationGuarded(o)
    }

    /**
     * Page fullscreen (any site, YouTube included): a video wider than tall turns the screen to landscape
     * (either way, following the sensor); portrait videos and Shorts keep the current orientation. The
     * size is read from the page (videoWidth / videoHeight); while it is unknown a YouTube video (not a
     * Short) is taken as landscape. Respects the "Auto-rotate fullscreen video" setting.
     */
    private fun fullscreenOrientation(tab: BrowserTab) {
        if (!settings.autoRotateFullscreen || pendingPip) return
        val wv = tab.webView ?: return
        val land = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val ytWide = isYouTubeTab(tab) && (tab.url ?: "").contains("/shorts/").not()
        if (ytWide) setFsOrientation(land)
        var tries = 0
        fun check() {
            if (customView == null || tab.webView !== wv || fsUserRotated) return
            wv.evalJs(Scripts153.FULLSCREEN_VIDEO_SIZE) { r -> CrashLog.guard("fullscreenOrientation") {
                if (customView == null || fsUserRotated) return@guard
                val m = Regex("(\\d+)x(\\d+)").find(r ?: "")
                if (m == null) { if (++tries < 5) main.postDelayed({ check() }, 400L * tries); return@guard }
                val w = m.groupValues[1].toInt(); val h = m.groupValues[2].toInt()
                if (w <= 0 || h <= 0) return@guard
                when {
                    w > h * 1.05f -> setFsOrientation(land)
                    // A portrait video that we turned to landscape by default: back to the user's orientation.
                    h > w * 1.05f && orientationBeforeFs != null -> activity.setOrientationGuarded(orientationBeforeFs!!)
                }
            } }
        }
        check()
    }

    /** Overlay Rotate: turns a fullscreen video between landscape and portrait (restored on exit). */
    fun fsRotate() {
        if (customView == null) return
        fsUserRotated = true
        val landNow = activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        setFsOrientation(if (landNow) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
    }

    fun exitFullscreen() {
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        fsLocked = false
        fsUserRotated = false
        orientationBeforeFs?.let { o -> activity.setOrientationGuarded(o) }
        orientationBeforeFs = null
        activity.setFullscreen(false)
        // YouTube re-decides its pinned (sticky) player on resize; after fullscreen it can decide while the
        // player still has its fullscreen size. Ask the page's keeper to re-check once the layout settled.
        current?.let { t -> if (t.pageHost?.let { isYouTube(it) } == true) t.webView?.let { wv ->
            for (d in longArrayOf(700, 1800)) main.postDelayed({ if (t.webView === wv && !wv.destroyed && customView == null) wv.evalJs(YT_STICKY_NUDGE, null) }, d)
        } }
    }

    fun onPause() {
        current?.captureThumbnail()
        saveSession()
        runCatching { CookieManager.getInstance().flush() }
    }

    fun onDestroy() {
        uiScope.cancel()
        saveSession()
        tabs.forEach { destroy(it) }
    }

    /** A login another app started has handed control back to an app: close the tab and return to that app. */
    private fun handedOffToApp(tab: BrowserTab) {
        tab.openedByApp = false
        if (tabs.any { it.id == tab.id }) closeTab(tab.id)
        activity.moveTaskToBack(true)
    }

    private fun checkGoogleBlocked(tab: BrowserTab, view: WebView) {
        if (!AuthHosts.isGoogleSignIn(view.url)) return
        view.evalJs("(function(){var t=(document.body&&document.body.innerText)||'';return /may not be secure|disallowed_useragent/i.test(t);})()") { r -> CrashLog.guard("checkGoogleBlocked") {
            if (r == "true") tab.googleBlocked = true }
        }
    }

    companion object {
        const val INCOGNITO_PROFILE = "NymIncognito"
        private const val MEDIA_PLAYING_JS = "(function(){try{return [].some.call(document.querySelectorAll('video,audio'),function(m){return !m.paused&&!m.ended;});}catch(e){return false;}})()"
        private val MEDIA_EXT = Regex("\\.(mp4|webm|m4v|mov|mkv|3gp|mp3|m4a|aac|oga|opus|flac|wav|m3u8)(\\?|#|$)", RegexOption.IGNORE_CASE)
        private val HLS_EXT = Regex("\\.m3u8(\\?|#|$)", RegexOption.IGNORE_CASE)
        /** Floating controls height + margins (dp): the page gets this much room at its end. */
        const val PIECE_BOTTOM_DP = 76
        private val SEGMENT_RE = Regex("(seg|segment|frag|fragment|chunk|part)[-_]?\\d+|[-_/]\\d{1,6}\\.(mp4|m4s|m4a|m4v)$", RegexOption.IGNORE_CASE)
        fun isYouTube(host: String) = host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be"
        private val AUDIO_EXT = Regex("\\.(mp3|m4a|aac|oga|opus|flac|wav)(\\?|#|$)", RegexOption.IGNORE_CASE)
        /** Hosts YouTube's player loads from: never blocked (1.5.3, versionCode 13). */
        val YT_REQUEST_HOST = Regex("^https?://([a-z0-9-]+\\.)*(youtube\\.com|youtube-nocookie\\.com|googlevideo\\.com|ytimg\\.com|youtubei\\.googleapis\\.com)(:\\d+)?(/|$)", RegexOption.IGNORE_CASE)
        val YT_HOSTS = setOf("youtube.com", "youtube-nocookie.com", "youtu.be")
        /** Frames the YouTube ad scriptlet runs in (versionCode 14). */
        val YT_AD_ORIGINS = setOf("https://youtube.com", "https://*.youtube.com", "https://youtube-nocookie.com", "https://*.youtube-nocookie.com")
        private const val YT_STICKY_NUDGE = "window.__nymYTSticky&&window.__nymYTSticky();"
        fun isHeavyApp(host: String) = isYouTube(host) || host == "instagram.com" || host.endsWith(".instagram.com") ||
            host == "facebook.com" || host.endsWith(".facebook.com") || host.endsWith(".fb.com")
        private val EXCLUDED_MEDIA = com.nymbrows.browser.core.MediaPairing.EXCLUDED
        /** Pre-roll video-ad requests (never applied on YouTube or trusted / sign-in sites). */
        val VIDEO_AD_REQ = Regex(
            "imasdk\\.googleapis\\.com/(js/sdkloader/ima3_dai|pal/|admob|js/core/(bridge|admob))|" +
                "(pubads|securepubads)\\.g\\.doubleclick\\.net/gampad/(live/)?ads\\?[^#]*(output=(xml_)?(vast|vmap)|ad_type=video|env=(vp|instream)|vpos=preroll)|" +
                "[?&]output=(xml_)?(vast|vmap)[0-9]?\\b|/(vast|vmap)[0-9]?(\\.xml|\\.php|\\.json|/|\\?)|/vpaid[^/]*\\.js|" +
                "\\.fwmrm\\.net/ad/|\\bads\\.stickyadstv\\.com/|search\\.spotxchange\\.com/vast|\\.springserve\\.com/vast|" +
                "ads\\.adaptv\\.advertising\\.com/|\\.teads\\.tv/|ssp\\.aniview\\.com/|player\\.aniview\\.com/|\\.vidoomy\\.com/|" +
                "cd\\.connatix\\.com/|capi\\.connatix\\.com/|ads\\.viralize\\.tv/|\\.primis\\.tech/|live\\.primis\\.tech/|vid\\.springserve\\.com/|" +
                "\\.adnxs\\.com/[^?#]*vast|ad\\.360yield\\.com/[^?#]*vast|\\.lkqd\\.net/ad|\\.vidazoo\\.com/|\\.exco\\.ai/|\\.ex\\.co/",
            RegexOption.IGNORE_CASE)
    }
}

/** JavaScript → Kotlin bridge for the media scanner. */
class JsBridge(private val tab: BrowserTab, private val c: BrowserController) {
    private val handler = Handler(Looper.getMainLooper())
    /** v1.5.5: every main-thread follow-up of a page call is guarded, so a bad value from a page can't end the app. */
    private val main = object {
        fun post(r: () -> Unit) = handler.post { CrashLog.guard("JsBridge main") { r() } }
    }

    /** Page reports ids/classes it contains; answer with CSS for matching generic cosmetic filters. */
    @android.webkit.JavascriptInterface
    fun cosmeticTokens(json: String?) = CrashLog.guard("JsBridge.cosmeticTokens") { cosmeticTokens0(json ?: return@guard) }
    private fun cosmeticTokens0(json: String) {
        if (!tab.shieldOn) return
        val tokens = runCatching { JSONArray(json).let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrNull() ?: return
        val css = AdBlocker.cssForTokens(tokens, tab.pageHost)
        if (css.isNotEmpty()) main.post { tab.webView?.evalJs(Scripts.cosmeticAppend(css), null) }
    }

    @android.webkit.JavascriptInterface
    fun onPopupBlocked(url: String?) = CrashLog.guard("JsBridge.onPopupBlocked") { onPopupBlocked0(url ?: return@guard) }
    private fun onPopupBlocked0(url: String) { main.post { c.notifyPopupBlocked() } }

    @android.webkit.JavascriptInterface
    fun onMedia(json: String?) = CrashLog.guard("JsBridge.onMedia") { onMedia0(json ?: return@guard) }
    private fun onMedia0(json: String) {
        runCatching {
            val arr = JSONArray(json)
            val items = (0 until arr.length()).map { arr.getJSONObject(it) }
                .map { MediaItem(it.getString("url"), it.optString("kind", "video"), it.optString("title"), it.optString("quality")) }
            main.post { items.forEach { c.addDetected(tab, it) } }
        }
    }

    private fun color(hex: String): Int? = runCatching { android.graphics.Color.parseColor(hex) }.getOrNull()

    @android.webkit.JavascriptInterface
    fun onPageColors(top: String?, bottom: String?) = CrashLog.guard("JsBridge.onPageColors") { onPageColors0(top ?: return@guard, bottom ?: return@guard) }
    private fun onPageColors0(top: String, bottom: String) {
        val t = color(top); val b = color(bottom)
        main.post { if (t != null) tab.topColor = t; if (b != null) tab.bottomColor = b }
    }

    @android.webkit.JavascriptInterface
    fun onFixedBottom(fixed: Boolean) = CrashLog.guard("JsBridge.onFixedBottom") { onFixedBottom0(fixed) }
    private fun onFixedBottom0(fixed: Boolean) { main.post { if (tab.fixedBottom != fixed) { tab.fixedBottom = fixed; if (!fixed) c.barsVisible = true } } }

    @android.webkit.JavascriptInterface
    fun onVideoPlaying(json: String?) = CrashLog.guard("JsBridge.onVideoPlaying") { onVideoPlaying0(json ?: return@guard) }
    private fun onVideoPlaying0(json: String) {
        runCatching {
            val o = JSONObject(json)
            val v = VideoInfo(o.optString("src"), o.optDouble("time", 0.0), o.optDouble("dur", 0.0), o.optInt("w"), o.optInt("h"), o.optString("title"), o.optString("page"),
                o.optString("vurl"), o.optString("aurl"))
            main.post {
                tab.playingVideo = v; tab.lastVideo = v; tab.sawVideo = true
                if (c.settings.mediaDetection && v.src.startsWith("http")) c.scanMedia()
            }
        }
    }

    /** A DASH manifest the page data contains (Instagram / Facebook / Threads). */
    @android.webkit.JavascriptInterface
    fun onManifest(xml: String?, page: String?) = CrashLog.guard("JsBridge.onManifest") { onManifest0(xml, page) }
    private fun onManifest0(xml: String?, page: String?) {
        val reps = runCatching { com.nymbrows.browser.core.MediaReps.parseMpd(xml ?: return, page) }.getOrNull() ?: return
        if (reps.isNotEmpty()) main.post { tab.addReps(reps) }
    }

    /** Instagram "video_versions" (progressive MP4s with audio). */
    @android.webkit.JavascriptInterface
    fun onVersions(json: String?) = CrashLog.guard("JsBridge.onVersions") { onVersions0(json) }
    private fun onVersions0(json: String?) {
        val reps = com.nymbrows.browser.core.MediaReps.parseVersions(json ?: return)
        if (reps.isNotEmpty()) main.post { tab.addReps(reps) }
    }

    @android.webkit.JavascriptInterface
    fun onVideoPaused() = CrashLog.guard("JsBridge.onVideoPaused") { onVideoPaused0() }
    private fun onVideoPaused0() { main.post { tab.playingVideo = null } }

    /** YouTube player error text (sent once per video by the YouTube support script). */
    @android.webkit.JavascriptInterface
    fun onPlayerError(text: String?) = CrashLog.guard("JsBridge.onPlayerError") { onPlayerError0(text) }
    private fun onPlayerError0(text: String?) { main.post { c.onPlayerError(tab, text ?: "") } }

    @android.webkit.JavascriptInterface
    fun onMediaElement() = CrashLog.guard("JsBridge.onMediaElement") { onMediaElement0() }
    private fun onMediaElement0() { main.post { if (c.settings.mediaDetection && tab.id == c.currentId) c.scanMedia() } }

    @android.webkit.JavascriptInterface
    fun onTouchVideo(on: Boolean) = CrashLog.guard("JsBridge.onTouchVideo") { onTouchVideo0(on) }
    private fun onTouchVideo0(on: Boolean) { tab.touchOnVideo = on }

    @android.webkit.JavascriptInterface
    fun trBatch(id: Int, json: String?, src: String?) = CrashLog.guard("JsBridge.trBatch") { trBatch0(id, json ?: return@guard, src) }
    private fun trBatch0(id: Int, json: String, src: String?) {
        val texts = runCatching { JSONArray(json).let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrNull() ?: return
        main.post { c.translateBatch(tab, id, texts, src?.takeIf { it.isNotBlank() }) }
    }

    @android.webkit.JavascriptInterface
    fun trState(done: Int, total: Int, errors: Int, msg: String?) = CrashLog.guard("JsBridge.trState") { trState0(done, total, errors, msg) }
    private fun trState0(done: Int, total: Int, errors: Int, msg: String?) { main.post { c.translateState(tab, done, total, errors, msg ?: "") } }

    @android.webkit.JavascriptInterface
    fun blockElement(selector: String?) = CrashLog.guard("JsBridge.blockElement") { blockElement0(selector ?: return@guard) }
    private fun blockElement0(selector: String) { main.post { c.blockElement(tab, selector) } }
}

/**
 * Client for helper WebViews (reader view, cache clearing). All of the app's WebViews share one renderer
 * process; if it exits and any WebView on it does not handle onRenderProcessGone, Android ends the whole app
 * (no Java exception, so no crash log). This one only says "handled".
 */
open class RendererSafeClient : android.webkit.WebViewClient() {
    override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
        runCatching { (view?.parent as? android.view.ViewGroup)?.removeView(view); view?.destroy() }
        return true
    }
}
