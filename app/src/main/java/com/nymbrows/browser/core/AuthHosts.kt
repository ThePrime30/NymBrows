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

    /** Wraps an injected script so it skips sign-in pages. */
    fun guard(script: String): String = "if(!$JS_SKIP){\n$script\n}"
}
