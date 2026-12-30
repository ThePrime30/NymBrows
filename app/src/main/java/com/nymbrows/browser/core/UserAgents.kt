package com.nymbrows.browser.core

import android.content.Context
import android.os.Build
import android.webkit.WebSettings
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * User-agent policy (v1.5.2; default changed in v1.5.3: clean Chrome Mobile UA, see [profileFor]).
 *
 * Every page gets the engine's real, native Android WebView user agent and its untouched Client Hints
 * (Sec-CH-UA, navigator.userAgentData). The UA string, the brands and the versions therefore always
 * agree with what the engine really is. A spoofed Chrome UA that disagrees with the engine made
 * YouTube cut playback ("Something went wrong") and made GitHub's bot check block sign-in.
 *
 * Two exceptions, each internally consistent (UA string, brands, full version, platform and mobile
 * flag all describe the same browser, with the installed engine's real Chromium version):
 *  - Google's own sign-in pages get a Chrome-like UA (Google refuses embedded-browser sign-in);
 *  - "Desktop site" (and YouTube's embed-error fallback) gets a desktop Chrome UA.
 */
object UserAgents {
    enum class Profile { NATIVE, CHROME, DESKTOP }

    @Volatile private var major: String? = null
    @Volatile private var full: String? = null
    @Volatile private var nativeUa: String? = null
    @Volatile private var nativeMeta: UserAgentMetadata? = null
    @Volatile private var metaCaptured = false
    /** Per WebSettings (weak keys, main thread only): the profile whose Client Hints were last applied. */
    private val metaApplied = java.util.WeakHashMap<WebSettings, Profile>()
    private val requestedWithSet = java.util.WeakHashMap<WebSettings, Boolean>()

    /** The engine's own user agent, unchanged. */
    fun native(ctx: Context): String {
        nativeUa?.let { return it }
        val ua = runCatching { WebSettings.getDefaultUserAgent(ctx) }.getOrNull()
            ?: "Mozilla/5.0 (Linux; Android ${Build.VERSION.RELEASE}; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.0.0 Mobile Safari/537.36"
        nativeUa = ua
        return ua
    }

    private fun versions(ctx: Context): Pair<String, String> {
        major?.let { return it to (full ?: "$it.0.0.0") }
        val uaVer = runCatching { chromeVersionIn(native(ctx)) }.getOrNull()
        val pkgVer = runCatching { WebViewCompat.getCurrentWebViewPackage(ctx)?.versionName }.getOrNull()
            ?.substringBefore(' ')?.takeIf { Regex("^\\d+\\.\\d+\\.\\d+\\.\\d+$").matches(it) }
        // The UA's major is the truth; the package version only adds the full build number when it agrees.
        val f = when {
            uaVer != null && pkgVer != null && pkgVer.substringBefore('.') == uaVer.substringBefore('.') -> pkgVer
            uaVer != null -> uaVer
            pkgVer != null -> pkgVer
            else -> "131.0.0.0"
        }
        val m = f.substringBefore('.').ifBlank { "131" }
        major = m; full = f
        return m to f
    }

    /** Pure builder (unit-tested): Chrome's reduced UA for a Chrome major version. */
    fun build(major: String, desktop: Boolean): String {
        val m = major.takeWhile { it.isDigit() }.ifEmpty { "131" }
        return if (desktop) "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$m.0.0.0 Safari/537.36"
        else "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$m.0.0.0 Mobile Safari/537.36"
    }

    /** Chrome version from a WebView UA or package version ("131.0.6778.39"); null when absent. */
    fun chromeVersionIn(ua: String): String? = Regex("Chrome/([\\d.]+)").find(ua)?.groupValues?.get(1)

    /**
     * Pure policy (unit-tested): which UA profile a URL gets. [clientHints] = this WebView can override its
     * Client Hints (user-agent metadata). Without that (WebView compatibility mode or an old WebView) the
     * Chrome UA would travel with the engine's own "Android WebView" Sec-CH-UA brands, a mismatch that makes
     * YouTube stop playback, so pages then get the engine's native UA (both agree); only Google sign-in
     * keeps the Chrome UA (Google refuses embedded-browser sign-in).
     */
    fun profileFor(url: String?, desktop: Boolean, clientHints: Boolean = true): Profile = when {
        desktop -> Profile.DESKTOP
        !clientHints && !AuthHosts.isGoogleSignIn(url) -> Profile.NATIVE
        // 1.5.4 (versionCode 15): Google's own sites get the engine's real WebView UA and Client Hints, as a
        // stock WebView sends them. A "Google Chrome" identity from an engine that is not Chrome made Google
        // Search answer with its "unusual traffic" reCAPTCHA again and again (versionCode 14).
        AuthHosts.isGoogle(url) -> Profile.NATIVE
        // v1.5.3: every page gets a clean Chrome Mobile UA (no "; wv", no "Version/4.0") with matching Chrome
        // Client Hints and the WebView's real Chrome major version, so sites such as YouTube see a normal
        // browser instead of an in-app WebView (which got "Open app" prompts).
        else -> Profile.CHROME
    }

    /** UA string for downloads / probes / the player: the default page UA (matches what the page itself sent). */
    fun mobile(ctx: Context): String = forProfile(ctx, Profile.CHROME)
    fun desktop(ctx: Context): String = build(versions(ctx).first, true)
    fun forProfile(ctx: Context, p: Profile): String = when (p) {
        Profile.NATIVE -> native(ctx)
        Profile.CHROME -> build(versions(ctx).first, false)
        Profile.DESKTOP -> build(versions(ctx).first, true)
    }

    /** Back-compat entry point: default Chrome Mobile UA (or desktop when asked). */
    fun apply(ctx: Context, s: WebSettings, desktop: Boolean) {
        applyProfile(ctx, s, if (desktop) Profile.DESKTOP else Profile.CHROME)
    }

    /**
     * Applies the UA for [url] to [s]. Returns true when the UA string changed (the caller then
     * restarts a pending navigation so its request carries the new UA).
     */
    fun applyFor(ctx: Context, s: WebSettings, url: String?, desktop: Boolean): Boolean =
        applyProfile(ctx, s, profileFor(url, desktop, WebCompat.feature(WebViewFeature.USER_AGENT_METADATA)))

    @android.annotation.SuppressLint("RequiresFeature") // guarded by isFeatureSupported checks
    fun applyProfile(ctx: Context, s: WebSettings, p: Profile): Boolean {
        // v1.5.3: Client Hints overrides only outside WebView compatibility mode, and only when the profile
        // changes for these settings (they used to be re-sent on every page start, mid-navigation).
        val metaOk = WebCompat.feature(WebViewFeature.USER_AGENT_METADATA)
        // Remember the engine's own Client Hints once (read from settings that were never overridden).
        if (metaOk && !metaCaptured) {
            runCatching {
                if (s.userAgentString == native(ctx)) { nativeMeta = WebSettingsCompat.getUserAgentMetadata(s); metaCaptured = true }
            }
        }
        val ua = forProfile(ctx, p)
        val changed = s.userAgentString != ua
        if (changed) s.userAgentString = ua
        if (s !in requestedWithSet) runCatching {
            // Feature name as a literal: the constant is library-restricted in webkit 1.12.
            // A plain settings call, also in compatibility mode: X-Requested-With goes to no site.
            if (WebCompat.basicFeature("REQUESTED_WITH_HEADER_ALLOW_LIST"))
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s, emptySet())
            requestedWithSet[s] = true
        }.onFailure { CrashLog.caught("setRequestedWithHeaderOriginAllowList", it) }
        // A WebView that was never overridden already sends its own native Client Hints: nothing to set.
        val untouchedNative = p == Profile.NATIVE && !metaApplied.containsKey(s)
        if (metaOk && !untouchedNative && metaApplied[s] != p) runCatching {
            when (p) {
                Profile.NATIVE -> {
                    val md = nativeMeta ?: run {
                        // Same shape as the engine's defaults: Android WebView brands, real version.
                        val (m, f) = versions(ctx)
                        UserAgentMetadata.Builder()
                            .setBrandVersionList(listOf(
                                UserAgentMetadata.BrandVersion.Builder().setBrand("Android WebView").setMajorVersion(m).setFullVersion(f).build(),
                                UserAgentMetadata.BrandVersion.Builder().setBrand("Chromium").setMajorVersion(m).setFullVersion(f).build(),
                                UserAgentMetadata.BrandVersion.Builder().setBrand("Not_A Brand").setMajorVersion("24").setFullVersion("24.0.0.0").build(),
                            ))
                            .setFullVersion(f).setPlatform("Android").setPlatformVersion(Build.VERSION.RELEASE ?: "10")
                            .setMobile(true).setModel(Build.MODEL ?: "").build()
                    }
                    WebSettingsCompat.setUserAgentMetadata(s, md)
                }
                else -> {
                    val (m, f) = versions(ctx)
                    val desktop = p == Profile.DESKTOP
                    val brands = listOf(
                        UserAgentMetadata.BrandVersion.Builder().setBrand("Chromium").setMajorVersion(m).setFullVersion(f).build(),
                        UserAgentMetadata.BrandVersion.Builder().setBrand("Google Chrome").setMajorVersion(m).setFullVersion(f).build(),
                        UserAgentMetadata.BrandVersion.Builder().setBrand("Not_A Brand").setMajorVersion("24").setFullVersion("24.0.0.0").build(),
                    )
                    val md = UserAgentMetadata.Builder()
                        .setBrandVersionList(brands)
                        .setFullVersion(f)
                        .setPlatform(if (desktop) "Linux" else "Android")
                        .setPlatformVersion(if (desktop) "" else Build.VERSION.RELEASE ?: "10")
                        .setMobile(!desktop)
                        .setModel(if (desktop) "" else "K")
                        .build()
                    WebSettingsCompat.setUserAgentMetadata(s, md)
                }
            }
            metaApplied[s] = p
        }.onFailure { CrashLog.caught("setUserAgentMetadata", it) }
        return changed
    }
}
