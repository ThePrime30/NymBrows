package com.nymbrows.browser.core

import android.content.Context
import android.webkit.WebView
import androidx.webkit.WebViewFeature

/**
 * v1.5.3 WebView compatibility mode.
 *
 * Turned on automatically when the previous run ended in a way a Java handler never sees: a native crash,
 * any crash within 60 s of start, or a kill tied to the WebView renderer ([CrashLog.lastExit]). While on,
 * NymBrows uses only the plain, long-standing WebView APIs:
 * - no WebView profiles (incognito keeps its no-cache / no-form-data settings, cookies are shared),
 * - no document-start scripts (the same scripts run with evaluateJavascript when the page has finished),
 * - no renderer priority changes, no off-screen pre-raster toggling,
 * - no user-agent Client Hints overrides and no X-Requested-With allow list.
 * (NymBrows uses no web message listeners and runs every WebView in its single main process.)
 *
 * It clears itself when the WebView version changes, so the full feature set is tried once again with the
 * new WebView; a new crash turns it back on. Settings › About › "WebView compatibility mode" shows it and
 * lets the user turn it off (or on) by hand.
 */
object WebCompat {
    private const val PREFS = "nym_webcompat"
    private const val K_ON = "on"
    private const val K_VERSION = "webview_version"
    private const val K_REASON = "reason"
    private const val K_RETEST = "retest"

    /** Read by the WebView code. Changes take effect for WebViews created afterwards. */
    @Volatile var enabled: Boolean = false; private set
    @Volatile var reason: String = ""; private set
    /** True on the first run after a WebView update cleared compatibility mode (full features re-tested). */
    @Volatile var retesting: Boolean = false; private set

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Called once at start, after [CrashLog.install]. */
    fun init(ctx: Context) {
        val p = prefs(ctx)
        val wv = CrashLog.webViewVersion()
        var on = p.getBoolean(K_ON, false)
        var why = p.getString(K_REASON, "") ?: ""
        // A WebView update ends compatibility mode once: the new version gets the full feature set again.
        if (on && p.getString(K_VERSION, null) != wv) {
            on = false; why = ""
            p.edit().putBoolean(K_ON, false).putString(K_REASON, "").putBoolean(K_RETEST, true).putString(K_VERSION, wv).apply()
            retesting = true
        } else retesting = p.getBoolean(K_RETEST, false)
        decide(CrashLog.lastExit, CrashLog.earlyJavaCrash)?.let { trigger ->
            if (!on) {
                on = true; why = trigger
                p.edit().putBoolean(K_ON, true).putString(K_REASON, trigger).putString(K_VERSION, wv).putBoolean(K_RETEST, false).apply()
                retesting = false
            }
        }
        enabled = on; reason = why
    }

    /** Pure policy (unit-tested): why the last exit turns compatibility mode on, or null. */
    fun decide(exit: CrashLog.LastExit?, earlyJavaCrash: Boolean): String? = when {
        exit != null && exit.nativeCrash -> "native crash"
        exit != null && exit.rendererRelated -> "WebView renderer exit"
        exit != null && exit.crash && exit.uptimeMs != null && exit.uptimeMs < 60_000 -> "crash within 60 s of start"
        earlyJavaCrash -> "crash within 60 s of start"
        else -> null
    }

    /** Settings › About switch. */
    fun set(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(K_ON, on).putString(K_REASON, if (on) "turned on in Settings" else "")
            .putString(K_VERSION, CrashLog.webViewVersion()).putBoolean(K_RETEST, false).apply()
        enabled = on; reason = if (on) "turned on in Settings" else ""; retesting = false
    }

    /** The app ran a minute without trouble: a re-test after a WebView update passed. */
    fun markHealthy(ctx: Context) {
        if (retesting) { prefs(ctx).edit().putBoolean(K_RETEST, false).apply(); retesting = false }
    }

    /** WebViewFeature check that never throws and is always false in compatibility mode. */
    fun feature(name: String): Boolean =
        !enabled && runCatching { WebViewFeature.isFeatureSupported(name) }.getOrDefault(false)

    /** Same as [feature], for features that also work (and are safe) in compatibility mode. */
    fun basicFeature(name: String): Boolean = runCatching { WebViewFeature.isFeatureSupported(name) }.getOrDefault(false)

    /** Largest script handed to evaluateJavascript (characters); bigger ones are skipped and logged. */
    const val MAX_SCRIPT = 1_000_000
}

/** True once [WebView.destroy] was called on a [com.nymbrows.browser.browser.NymWebView]. */
val WebView.isDestroyedSafe: Boolean get() = (this as? com.nymbrows.browser.browser.NymWebView)?.destroyed == true

/**
 * evaluateJavascript that never reaches a destroyed WebView, never sends a huge string over the renderer
 * IPC, never throws and never lets a callback exception end the app. The callback gets "null" for a null result.
 */
fun WebView.evalJs(script: String, cb: ((String) -> Unit)? = null) {
    if (isDestroyedSafe) return
    if (script.length > WebCompat.MAX_SCRIPT) {
        CrashLog.caught("evalJs", IllegalArgumentException("script of ${script.length} chars skipped"))
        return
    }
    try {
        evaluateJavascript(script, if (cb == null) null else android.webkit.ValueCallback<String> { r ->
            CrashLog.guard("evalJs callback") { cb(r ?: "null") }
        })
    } catch (e: Throwable) {
        if (e is VirtualMachineError && e !is StackOverflowError) throw e
        CrashLog.caught("evaluateJavascript", e)
    }
}
