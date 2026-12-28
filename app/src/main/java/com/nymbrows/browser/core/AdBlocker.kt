package com.nymbrows.browser.core

import android.content.Context
import android.net.Uri
import android.util.LruCache
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

/**
 * Ad & tracker blocker built from EasyList / EasyPrivacy / uBlock filters (and optionally AdGuard Base).
 *
 * Lists come from `files/filters/` when the auto-updater has compiled a fresh set there (see [FilterUpdater]),
 * otherwise from the copy bundled in `assets/adblock`. [reload] hot-swaps the whole rule set atomically.
 *
 *  - network: host rules match the request host and all its parent domains; path rules are plain substrings
 *  - popups: hosts whose pop-ups / redirects are blocked (also every ad-server host)
 *  - cosmetic: generic CSS, generic #id/.class tokens (applied only when present on the page) and
 *    per-site element hiding rules with exceptions
 */
object AdBlocker {
    enum class Kind { AD, TRACKER }

    private class Data(
        val ads: HashSet<String>,
        val trackers: HashSet<String>,
        val paths: Array<String>,
        val popup: HashSet<String>,
        val genericCss: List<String>,
        val genericTokens: HashSet<String>,
        val site: HashMap<String, MutableList<String>>,
        val fromUpdate: Boolean,
    )

    /** User's own filter rules (Settings -> Custom filters, and elements blocked with the picker). */
    @Volatile private var u = FilterRules.UserRules()

    /** Parses user rules (see [FilterRules]). Returns the rule count. */
    fun setUserRules(text: String): Int {
        u = FilterRules.parse(text)
        siteCssCache.evictAll()
        return u.count
    }

    /** User-rule decision: true = block, false = allow, null = no user rule matched. */
    private fun userMatch(url: String, host: String): Boolean? = FilterRules.decide(u, url, host)

    @Volatile private var d = Data(HashSet(), HashSet(), emptyArray(), HashSet(), emptyList(), HashSet(), HashMap(), false)
    private val siteCssCache = LruCache<String, Pair<String, Set<String>>>(48)

    /** Generic CSS (kept for callers that want everything generic). */
    @Volatile var cosmeticCss: String = ""
        private set
    @Volatile var loaded = false
        private set
    /** True when the active rules come from a downloaded update rather than the bundled lists. */
    val usingUpdatedLists: Boolean get() = d.fromUpdate

    fun load(ctx: Context) {
        if (loaded) return
        reload(ctx)
    }

    /** (Re)reads the lists — downloaded set if complete, else bundled — and swaps them in. */
    @Synchronized
    fun reload(ctx: Context) {
        val dir = File(ctx.filesDir, "filters")
        val updated = File(dir, ".complete").exists()
        fun open(name: String): InputStream? {
            if (updated) File(dir, name).takeIf { it.exists() }?.let { return it.inputStream() }
            return runCatching { ctx.assets.open("adblock/$name") }.getOrNull()
        }
        fun lines(name: String): List<String> = runCatching {
            open(name)?.bufferedReader()?.useLines { seq -> seq.map { it.trim() }.filter { it.isNotEmpty() }.toList() } ?: emptyList()
        }.getOrDefault(emptyList())

        val ads = HashSet(lines("ads.txt"))
        if (ads.isEmpty() && updated) {
            // corrupt update: fall back to the bundled lists
            dir.listFiles()?.forEach { if (it.isFile) it.delete() }
            return reload(ctx)
        }
        val trackers = HashSet(lines("trackers.txt"))
        val paths = lines("paths.txt").toTypedArray()
        val popup = HashSet(lines("popup.txt"))
        val generic = lines("cosmetic.txt") + EXTRA_SELECTORS
        val tokens = HashSet(lines("generic_tokens.txt"))
        val site = HashMap<String, MutableList<String>>(16384)
        lines("cosmetic_sites.txt").forEach { l ->
            val tab = l.indexOf('\t')
            if (tab > 0) site.getOrPut(l.substring(0, tab)) { ArrayList(4) }.add(l.substring(tab + 1))
        }
        d = Data(ads, trackers, paths, popup, generic, tokens, site, updated)
        siteCssCache.evictAll()
        cosmeticCss = rules(generic)
        loaded = true
    }

    val ruleCount: Int get() = d.ads.size + d.trackers.size + d.paths.size + d.popup.size + d.genericCss.size + d.genericTokens.size + d.site.values.sumOf { it.size }

    /** Returns the kind of block, or null if the request is allowed. */
    fun match(url: String, pageHost: String?, blockAds: Boolean, blockTrackers: Boolean): Kind? {
        if (!loaded || (!blockAds && !blockTrackers)) return null
        val data = d
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (blockAds) userMatch(url, host)?.let { return if (it) Kind.AD else null }
        // never block first-party requests to the exact page host's registrable domain
        if (pageHost != null && (host == pageHost || host.endsWith(".$pageHost"))) return null
        var h = host
        while (true) {
            if (blockAds && data.ads.contains(h)) return Kind.AD
            if (blockTrackers && data.trackers.contains(h)) return Kind.TRACKER
            val dot = h.indexOf('.')
            if (dot < 0 || dot == h.lastIndexOf('.')) break
            h = h.substring(dot + 1)
        }
        if (blockAds) {
            val lower = url.lowercase()
            val pathStart = lower.indexOf('/', lower.indexOf("//") + 2).let { if (it < 0) lower.length else it }
            val path = lower.substring(pathStart)
            for (p in data.paths) if (path.contains(p)) return Kind.AD
        }
        return null
    }

    /** True when [url]'s host is a known pop-up / redirect / ad-server domain. */
    fun isPopupOrAdHost(url: String?): Boolean {
        if (!loaded || url == null) return false
        val data = d
        var h = runCatching { Uri.parse(url).host?.lowercase() }.getOrNull() ?: return false
        while (true) {
            if (data.popup.contains(h) || data.ads.contains(h)) return true
            val dot = h.indexOf('.')
            if (dot < 0 || dot == h.lastIndexOf('.')) return false
            h = h.substring(dot + 1)
        }
    }

    /** Keys a site rule can be stored under for [host]: each parent domain, plus "name.*" entity forms. */
    private fun keysFor(host: String): List<String> {
        val out = ArrayList<String>(8)
        var h = host.lowercase()
        while (true) {
            out.add(h)
            val dot = h.indexOf('.')
            if (dot < 0) break
            out.add(h.substring(0, dot) + ".*")
            if (dot == h.lastIndexOf('.')) break
            h = h.substring(dot + 1)
        }
        return out
    }

    /**
     * CSS for a page on [host]: generic rules plus that site's own rules, minus the site's exceptions.
     * One rule per selector, so a selector the WebView can't parse only drops itself.
     */
    fun cssFor(host: String?): String {
        if (!loaded) return userCssFor(host)
        val h = host?.lowercase() ?: return cosmeticCss + "\n" + userCssFor(null)
        siteCssCache.get(h)?.let { return it.first }
        val data = d
        val add = ArrayList<String>()
        val exc = HashSet<String>()
        for (k in keysFor(h)) data.site[k]?.forEach { if (it.startsWith("@")) exc.add(it.substring(1)) else add.add(it) }
        val generic = if (exc.isEmpty()) cosmeticCss else rules(data.genericCss.filter { it !in exc })
        val css = generic + "\n" + rules(add.filter { it !in exc }) + "\n" + userCssFor(h)
        siteCssCache.put(h, css to exc)
        return css
    }

    /** CSS from the user's own cosmetic rules for [host]. */
    fun userCssFor(host: String?): String {
        val uu = u
        val sel = ArrayList(uu.genericCss)
        if (host != null) for (k in keysFor(host.lowercase())) uu.siteCss[k]?.let { sel.addAll(it) }
        return rules(sel)
    }

    /** CSS for generic #id / .class rules whose token is present on the page (sent by the page's token collector). */
    fun cssForTokens(tokens: Collection<String>, host: String?): String {
        if (!loaded || tokens.isEmpty()) return ""
        val data = d
        val exc = host?.let { cssFor(it); siteCssCache.get(it.lowercase())?.second } ?: emptySet()
        val hit = tokens.filter { it in data.genericTokens && it !in exc }
        return rules(hit)
    }

    private fun rules(selectors: List<String>): String =
        if (selectors.isEmpty()) "" else selectors.joinToString("\n") { "$it{display:none!important}" }

    fun emptyResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

    private val EXTRA_SELECTORS = listOf(
        "ins.adsbygoogle", "iframe[id^=\"google_ads_iframe\"]", "div[id^=\"div-gpt-ad\"]", "[data-ad-slot]",
        "[id^=\"taboola-\"]", ".OUTBRAIN", "[data-google-query-id]", "amp-ad", "amp-embed[type=\"taboola\"]",
    )
}
