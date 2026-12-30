package com.nymbrows.browser.core

/**
 * Sign-in / OAuth hosts. On these pages NymBrows stays out of the way: no injected scripts
 * (fingerprint protection, ad-block scriptlets, translator, userscripts), third-party cookies on,
 * and pop-up windows allowed, because sign-in flows depend on all of that.
 */
object AuthHosts {
    /** Pop-ups are always allowed on these sites (and their subdomains). */
    private val POPUP_SITES = listOf(
        "x.com", "twitter.com", "api.twitter.com", "api.x.com", "accounts.google.com", "facebook.com",
        "appleid.apple.com", "login.microsoftonline.com", "login.live.com", "github.com", "discord.com",
        "accounts.youtube.com", "garena.com", "kakao.com", "line.me", "vk.com", "steamcommunity.com",
    )

    /** Pure sign-in hosts: never inject anything here. */
    private val SIGN_IN_HOSTS = listOf(
        "accounts.google.com", "accounts.youtube.com", "myaccount.google.com", "appleid.apple.com",
        "idmsa.apple.com", "api.twitter.com", "api.x.com", "login.microsoftonline.com", "login.live.com",
        "account.live.com", "login.yahoo.com", "auth.garena.com", "sso.garena.com",
    )
    private val GOOGLE_SIGN_IN = Regex("^accounts\\.google\\.[a-z.]+$")
    private val SOCIAL_LOGIN_PATH = Regex("^/(i/oauth2|oauth|oauth2|i/flow/login|login|signin|dialog/oauth|v\\d+(\\.\\d+)?/dialog/oauth|v\\d+(\\.\\d+)?/oauth|authorize|sessions?)")

    private fun under(host: String, d: String) = host == d || host.endsWith(".$d")

    /** Pure URL split (no android.net.Uri, so it is unit-testable and never throws). */
    private val URL_RE = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://(?:[^@/?#]*@)?(\\[[^\\]]*\\]|[^/?#:]*)(?::\\d*)?([^?#]*)(?:\\?([^#]*))?")
    private class Parts(val host: String, val path: String, val query: String)
    private fun parts(url: String?): Parts? {
        val m = URL_RE.find(url ?: return null) ?: return null
        val h = m.groupValues[1].lowercase().ifEmpty { return null }
        return Parts(h, m.groupValues[2], m.groupValues[3])
    }
    fun hostOf(url: String?): String? = parts(url)?.host

    fun allowsPopups(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return POPUP_SITES.any { under(h, it) } || GOOGLE_SIGN_IN.matches(h)
    }

    /** True for a sign-in page: a pure auth host, or the login / OAuth path of a social site. */
    fun isSignIn(url: String?): Boolean {
        val u = parts(url) ?: return false
        val h = u.host
        if (SIGN_IN_HOSTS.any { under(h, it) } || GOOGLE_SIGN_IN.matches(h)) return true
        if (POPUP_SITES.any { under(h, it) } && SOCIAL_LOGIN_PATH.containsMatchIn(u.path)) return true
        val q = u.query
        return (q.contains("redirect_uri=") && (q.contains("client_id=") || q.contains("response_type="))) ||
            q.contains("oauth_token=")
    }

    fun isGoogleSignIn(url: String?): Boolean {
        val h = hostOf(url) ?: return false
        return GOOGLE_SIGN_IN.matches(h) || h == "accounts.youtube.com"
    }

    /** Google's "Couldn't sign you in / This browser or app may not be secure" page. */
    fun isGoogleRejected(url: String?): Boolean {
        if (!isGoogleSignIn(url)) return false
        val u = url ?: return false
        return u.contains("/signin/rejected") || u.contains("disallowed_useragent") || u.contains("/v3/signin/rejected")
    }

    /** Looks like an OAuth / login URL another app opened (used to pick the compact custom-tab UI). */
    fun looksLikeLogin(url: String?): Boolean {
        if (isSignIn(url)) return true
        val u = url?.lowercase() ?: return false
        return u.contains("/oauth") || u.contains("/authorize") || u.contains("redirect_uri=") || u.contains("/login") || u.contains("/signin")
    }

    /**
     * JavaScript guard put in front of every injected script: the script does not run on sign-in pages.
     * Mirrors [isSignIn] closely enough for the page side.
     */
    const val JS_SKIP = "(function(){try{var h=location.hostname.toLowerCase(),p=location.pathname,q=location.search;" +
        "if(/(^|\\.)(accounts\\.google\\.[a-z.]+|accounts\\.youtube\\.com|myaccount\\.google\\.com|appleid\\.apple\\.com|idmsa\\.apple\\.com|api\\.twitter\\.com|api\\.x\\.com|login\\.microsoftonline\\.com|login\\.live\\.com|account\\.live\\.com|login\\.yahoo\\.com|auth\\.garena\\.com|sso\\.garena\\.com)$/.test(h))return true;" +
        "if(/(^|\\.)(x\\.com|twitter\\.com|facebook\\.com|github\\.com|discord\\.com|garena\\.com)$/.test(h)&&/^\\/(i\\/oauth2|oauth|oauth2|i\\/flow\\/login|login|signin|dialog\\/oauth|v\\d+(\\.\\d+)?\\/dialog\\/oauth|v\\d+(\\.\\d+)?\\/oauth|authorize|sessions?)/.test(p))return true;" +
        "if(q.indexOf('redirect_uri=')>=0&&(q.indexOf('client_id=')>=0||q.indexOf('response_type=')>=0))return true;" +
        "return false;}catch(e){return false;}})()"

    /**
     * Trusted sites (v1.5.2): sign-in, account and bot-check / captcha hosts. On a trusted page nothing is
     * blocked and no script is injected, and requests TO these hosts are never blocked on any page (a
     * captcha frame or GitHub's own assets must load). JavaScript, DOM storage and third-party cookies stay on.
     */
    private val TRUSTED_HOSTS = listOf(
        "github.com", "githubassets.com", "githubusercontent.com", "github.io", "octocaptcha.com",
        "arkoselabs.com", "funcaptcha.com", "arkoselabs.cn",
        "accounts.google.com", "accounts.youtube.com", "login.live.com", "login.microsoftonline.com", "account.live.com",
        "appleid.apple.com", "idmsa.apple.com", "appleid.cdn-apple.com",
        "hcaptcha.com", "recaptcha.net", "challenges.cloudflare.com",
    )
    /** Path-scoped trusted pages on big sites (their login flows), plus Google's reCAPTCHA. */
    private val TRUSTED_PATHS = listOf(
        "x.com" to Regex("^/(i/flow/login|i/flow/signup|login|i/oauth2|oauth|account/)"),
        "twitter.com" to Regex("^/(i/flow/login|login|i/oauth2|oauth|account/)"),
        "facebook.com" to Regex("^/(login|checkpoint|recover|dialog/oauth|v\\d+(\\.\\d+)?/dialog/oauth|two_step_verification|auth_platform)"),
        "instagram.com" to Regex("^/(accounts/(login|emailsignup|password|onetap|two_factor)|challenge|oauth)"),
        "google.com" to Regex("^/(recaptcha|sorry)/"),
        "gstatic.com" to Regex("^/recaptcha/"),
    )

    /** Pure check (unit-tested): page or request URL belongs to a trusted site. */
    fun isTrusted(url: String?): Boolean {
        val u = parts(url) ?: return false
        val h = u.host
        if (TRUSTED_HOSTS.any { under(h, it) } || GOOGLE_SIGN_IN.matches(h)) return true
        if (TRUSTED_PATHS.any { (d, re) -> under(h, d) && re.containsMatchIn(u.path) }) return true
        return isSignIn(url)
    }

    const val JS_TRUSTED = "(function(){try{var h=location.hostname.toLowerCase(),p=location.pathname;" +
        "if(/(^|\\.)(github\\.com|githubassets\\.com|githubusercontent\\.com|github\\.io|octocaptcha\\.com|arkoselabs\\.com|funcaptcha\\.com|arkoselabs\\.cn|accounts\\.youtube\\.com|login\\.live\\.com|login\\.microsoftonline\\.com|account\\.live\\.com|appleid\\.apple\\.com|idmsa\\.apple\\.com|appleid\\.cdn-apple\\.com|hcaptcha\\.com|recaptcha\\.net|challenges\\.cloudflare\\.com)$/.test(h))return true;" +
        "if(/(^|\\.)(x\\.com|twitter\\.com)$/.test(h)&&/^\\/(i\\/flow\\/|login|i\\/oauth2|oauth|account\\/)/.test(p))return true;" +
        "if(/(^|\\.)facebook\\.com$/.test(h)&&/^\\/(login|checkpoint|recover|dialog\\/oauth|v\\d+(\\.\\d+)?\\/dialog\\/oauth|two_step_verification|auth_platform)/.test(p))return true;" +
        "if(/(^|\\.)instagram\\.com$/.test(h)&&/^\\/(accounts\\/(login|emailsignup|password|onetap|two_factor)|challenge|oauth)/.test(p))return true;" +
        "if(/(^|\\.)google\\.com$/.test(h)&&/^\\/(recaptcha|sorry)\\//.test(p))return true;" +
        "if(/(^|\\.)gstatic\\.com$/.test(h)&&/^\\/recaptcha\\//.test(p))return true;" +
        "return false;}catch(e){return false;}})()"

    /** Wraps an injected script so it skips sign-in pages and trusted sites. */
    fun guard(script: String): String = "if(!$JS_SKIP&&!$JS_TRUSTED){\n$script\n}"

    // ---------------------------------------------------------------- Google (1.5.4, versionCode 15)
    /**
     * Google's own sites (google.com, google.co.uk, google.com.bd, www., consent., news. …). Since 1.5.3
     * (versionCode 14, the first public build with it) every page got a spoofed "Google Chrome" identity and
     * the page-hooking scripts; Google Search's bot check saw a Chrome UA / Sec-CH-UA brands from an engine
     * that is not Chrome plus patched browser APIs and answered with the "unusual traffic" reCAPTCHA.
     * On these hosts NymBrows now behaves like a stock Android WebView: native UA and Client Hints, no
     * prototype-patching scripts, no request blocking. Google sign-in (accounts.google.*) keeps its own policy.
     */
    private val GOOGLE_HOST = Regex("^([a-z0-9-]+\\.)*google\\.(com|[a-z]{2}|co\\.[a-z]{2}|com\\.[a-z]{2})$")

    /** Pure check (unit-tested): a Google host by name (sign-in hosts included). */
    fun isGoogleHost(host: String?): Boolean = host?.lowercase()?.let { GOOGLE_HOST.matches(it) } ?: false

    /** Pure check (unit-tested): a page on Google's own sites that is not Google sign-in. */
    fun isGoogle(url: String?): Boolean = isGoogleHost(hostOf(url)) && !isGoogleSignIn(url)

    /** Page side of [isGoogleHost]. */
    const val JS_GOOGLE = "(function(){try{return /(^|\\.)google\\.(com|[a-z]{2}|co\\.[a-z]{2}|com\\.[a-z]{2})$/.test(location.hostname.toLowerCase());}catch(e){return false;}})()"

    /**
     * Guard for scripts that patch browser APIs (fingerprint noise, fetch / XHR / history / window.open
     * hooks, navigator overrides): like [guard], and they never run on Google's sites either.
     */
    fun guardNoGoogle(script: String): String = "if(!$JS_SKIP&&!$JS_TRUSTED&&!$JS_GOOGLE){\n$script\n}"
}
