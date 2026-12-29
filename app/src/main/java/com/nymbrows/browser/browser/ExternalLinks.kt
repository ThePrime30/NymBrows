package com.nymbrows.browser.browser

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import com.nymbrows.browser.core.AuthHosts
import com.nymbrows.browser.core.UrlUtil

/**
 * Hands links that are not web pages to the app that owns them: custom app schemes (fb…://,
 * twitterkit-…://, game callback schemes), intent:// URLs (with browser_fallback_url and the Play
 * Store as fallbacks), market:, mailto:, tel:, and verified https app links during app-started flows.
 */
object ExternalLinks {
    private val WEB_SCHEMES = setOf("http", "https", "about", "data", "blob", "javascript", "file", "content", "chrome", "view-source", "ws", "wss")

    /** browser_fallback_url of an intent:// URL, read without Intent.parseUri (works on malformed URIs too). */
    fun fallbackOf(intentUrl: String): String? {
        val frag = intentUrl.substringAfter("#Intent;", "").ifEmpty { return null }
        val raw = frag.split(';').firstOrNull { it.startsWith("S.browser_fallback_url=") }?.substringAfter('=') ?: return null
        val dec = runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
        return dec.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }

    /** Target package named in an intent:// URL ("package=…"), if any. */
    fun packageOf(intentUrl: String): String? =
        intentUrl.substringAfter("#Intent;", "").split(';').firstOrNull { it.startsWith("package=") }?.substringAfter('=')?.ifBlank { null }

    private val YT_APP_SCHEMES = setOf("vnd.youtube", "vnd.youtube.launch", "youtube")

    /** An app link into the YouTube app: vnd.youtube:, youtube://, or an intent:// aimed at the YouTube app. */
    fun isYouTubeAppLink(url: String?): Boolean {
        val u = url?.trim() ?: return false
        val scheme = u.substringBefore(':', "").lowercase()
        if (scheme in YT_APP_SCHEMES) return true
        if (scheme != "intent") return false
        val frag = u.substringAfter("#Intent;", "").lowercase()
        return packageOf(u) == "com.google.android.youtube" ||
            frag.split(';').any { it == "scheme=vnd.youtube" || it == "scheme=vnd.youtube.launch" || it == "scheme=youtube" } ||
            u.lowercase().startsWith("intent://www.youtube.com") || u.lowercase().startsWith("intent://m.youtube.com") ||
            u.lowercase().startsWith("intent://youtube.com") || u.lowercase().startsWith("intent://youtu.be")
    }

    /**
     * Pure policy (unit-tested): an intent:// / vnd.youtube: link that a YouTube page ([pageHost]) triggers by
     * itself, without a user tap, is never followed (YouTube's "open in app" redirect). A tapped link still opens.
     */
    fun blocksAutoAppLink(pageHost: String?, url: String?, userTap: Boolean): Boolean {
        if (userTap) return false
        val h = pageHost?.lowercase()?.removePrefix("www.") ?: return false
        val yt = h == "youtube.com" || h.endsWith(".youtube.com") || h == "youtu.be"
        if (!yt) return false
        val scheme = url?.substringBefore(':', "")?.lowercase() ?: return false
        return scheme == "intent" || scheme in YT_APP_SCHEMES || isYouTubeAppLink(url)
    }

    fun isExternalScheme(url: String?): Boolean {
        val s = url?.substringBefore(':', "")?.lowercase() ?: return false
        return s.isNotEmpty() && s !in WEB_SCHEMES && Regex("^[a-z][a-z0-9+.-]*$").matches(s)
    }

    /**
     * Opens [url] (a non-web scheme) in its app. [loadFallback] loads an http(s) fallback in the page.
     * [onLaunched] runs after another app was started (e.g. to close a tab another app opened).
     * Returns true when the URL was consumed (launched, fell back, or refused) — never load it in the WebView.
     */
    fun open(a: Activity, url: String, loadFallback: (String) -> Unit, onLaunched: () -> Unit): Boolean {
        val scheme = url.substringBefore(':').lowercase()
        val intent = try {
            when (scheme) {
                "intent" -> Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                "android-app" -> Intent.parseUri(url, Intent.URI_ANDROID_APP_SCHEME)
                else -> Intent(Intent.ACTION_VIEW, Uri.parse(url))
            }
        } catch (e: Exception) {
            // Malformed intent:// URL: still honour its http(s) fallback, else swallow it (never load it as a page).
            fallbackOf(url)?.let { loadFallback(it) }
            return true
        }
        // Security: a web page may name the target app (package), never a component or selector.
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        val fallback = intent.getStringExtra("browser_fallback_url")?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        // An intent:// URL aimed back at NymBrows itself just loads its http(s) data.
        if (intent.`package` == a.packageName) {
            val d = intent.dataString
            if (d != null && (d.startsWith("http://") || d.startsWith("https://"))) loadFallback(d)
            return true
        }
        try {
            a.startActivity(intent)
            onLaunched()
            return true
        } catch (e: ActivityNotFoundException) {
        } catch (e: RuntimeException) { // SecurityException, FileUriExposedException, …
        }
        if (fallback != null) { loadFallback(fallback); return true }
        val pkg = intent.`package`
        if (pkg != null) {
            val ok = runCatching {
                a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).addCategory(Intent.CATEGORY_BROWSABLE))
            }.isSuccess
            if (ok) return true
        }
        Toast.makeText(a, "No app can open this link", Toast.LENGTH_SHORT).show()
        return true
    }

    /**
     * For flows another app started (logins): if a non-browser app owns this https link (an Android
     * App Link such as the app's OAuth callback page), open that app instead of loading the page.
     */
    fun openAppLink(a: Activity, url: String): Boolean {
        if (!(url.startsWith("https://") || url.startsWith("http://"))) return false
        if (AuthHosts.allowsPopups(UrlUtil.host(url)) || AuthHosts.isSignIn(url)) return false
        val uri = Uri.parse(url)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val i = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER)
            return try { a.startActivity(i); true } catch (e: ActivityNotFoundException) { false } catch (e: RuntimeException) { false }
        }
        val pm = a.packageManager
        val browsers = runCatching {
            pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/")).addCategory(Intent.CATEGORY_BROWSABLE), PackageManager.MATCH_ALL)
                .map { it.activityInfo.packageName }.toSet()
        }.getOrDefault(emptySet())
        val handler = runCatching {
            pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE), PackageManager.GET_RESOLVED_FILTER)
                .firstOrNull { ri ->
                    val p = ri.activityInfo.packageName
                    p != a.packageName && p !in browsers && (ri.filter?.countDataAuthorities() ?: 0) > 0
                }
        }.getOrNull() ?: return false
        return runCatching {
            a.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(handler.activityInfo.packageName))
        }.isSuccess
    }

    /** Known browsers that can show a Custom Tab with their own (trusted) engine, best first. */
    private val SYSTEM_BROWSERS = listOf(
        "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary",
        "com.google.android.apps.chrome", "com.sec.android.app.sbrowser", "com.microsoft.emmx",
        "com.brave.browser", "org.mozilla.firefox", "com.opera.browser", "com.vivaldi.browser",
    )

    /**
     * "Sign in with Google via the system": opens [url] in a Custom Tab of the device's Chrome
     * (or another installed full browser). Returns false when no such browser exists.
     */
    fun openInSystemCustomTab(a: Activity, url: String): Boolean {
        val pkg = runCatching { CustomTabsClient.getPackageName(a, SYSTEM_BROWSERS, true) }.getOrNull()
            ?.takeIf { it != a.packageName }
            ?: SYSTEM_BROWSERS.firstOrNull { p -> runCatching { a.packageManager.getPackageInfo(p, 0); true }.getOrDefault(false) }
            ?: return false
        return runCatching {
            val cti = CustomTabsIntent.Builder().setShowTitle(true).build()
            cti.intent.setPackage(pkg)
            cti.launchUrl(a, Uri.parse(url))
        }.isSuccess
    }
}

/**
 * Android 6 (API 23) WebView only calls the deprecated shouldOverrideUrlLoading(view, String):
 * this wraps that URL as a main-frame request so one code path handles every API level.
 */
class LegacyRequest(private val u: String) : android.webkit.WebResourceRequest {
    override fun getUrl(): Uri = Uri.parse(u)
    override fun isForMainFrame(): Boolean = true
    override fun isRedirect(): Boolean = false
    override fun hasGesture(): Boolean = false
    override fun getMethod(): String = "GET"
    override fun getRequestHeaders(): MutableMap<String, String> = HashMap()
}
