package com.nymbrows.browser.core

import android.content.Context
import android.os.Build
import android.webkit.WebSettings
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * User agents that match stock Chrome instead of Android WebView: no "; wv", no "Version/4.0",
 * no device build id (Chrome's reduced UA uses "Android 10; K"), and the real Chrome major version
 * of the installed WebView. Google's sign-in uses these markers to refuse embedded browsers.
 */
object UserAgents {
    @Volatile private var major: String? = null
    @Volatile private var full: String? = null

    private fun versions(ctx: Context): Pair<String, String> {
        major?.let { return it to (full ?: "$it.0.0.0") }
        val pkgVer = runCatching { WebViewCompat.getCurrentWebViewPackage(ctx)?.versionName }.getOrNull()
        val uaVer = runCatching { chromeVersionIn(WebSettings.getDefaultUserAgent(ctx)) }.getOrNull()
        val f = (pkgVer?.takeIf { Regex("^\\d+\\.").containsMatchIn(it) } ?: uaVer ?: "131.0.0.0").substringBefore(' ')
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

    fun mobile(ctx: Context): String = build(versions(ctx).first, false)
    fun desktop(ctx: Context): String = build(versions(ctx).first, true)

    /**
     * Applies the Chrome-like UA string plus the matching client hints (Sec-CH-UA brands say
     * "Google Chrome" instead of "Android WebView"), and drops the X-Requested-With header.
     */
    @android.annotation.SuppressLint("RequiresFeature") // guarded by isFeatureSupported checks
    fun apply(ctx: Context, s: WebSettings, desktop: Boolean) {
        s.userAgentString = if (desktop) desktop(ctx) else mobile(ctx)
        runCatching {
            // Feature name as a literal: the constant is library-restricted in webkit 1.12.
            if (WebViewFeature.isFeatureSupported("REQUESTED_WITH_HEADER_ALLOW_LIST"))
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s, emptySet())
        }
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
                val (m, f) = versions(ctx)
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
    }
}
