package com.nymbrows.browser

import com.nymbrows.browser.browser.ExternalLinks
import com.nymbrows.browser.core.AuthHosts
import com.nymbrows.browser.core.FilterRules
import com.nymbrows.browser.core.UserAgents
import org.junit.Assert.*
import org.junit.Test

class ExternalLinksTest {
    @Test fun appSchemesAreExternal() {
        listOf(
            "intent://scan/#Intent;scheme=zxing;package=com.google.zxing.client.android;end",
            "fb1234567890://authorize/#access_token=x", "fbconnect://cct.com.dts.freefireth",
            "twitterkit-abc123://callback?oauth_token=x", "market://details?id=com.whatsapp",
            "mailto:a@b.c", "tel:+8801000000", "garena-ff://login?code=1", "android-app://com.x/https/x.com",
        ).forEach { assertTrue(it, ExternalLinks.isExternalScheme(it)) }
    }

    @Test fun webSchemesStayInBrowser() {
        listOf("https://x.com/i/oauth2/authorize", "http://example.com", "javascript:void(0)", "about:blank",
            "blob:https://x.com/123", "data:text/html,hi", "", "no-scheme-here", "file:///sdcard/a.html")
            .forEach { assertFalse(it, ExternalLinks.isExternalScheme(it)) }
        assertFalse(ExternalLinks.isExternalScheme(null))
    }

    @Test fun intentFallbackIsDecoded() {
        val u = "intent://scan/#Intent;scheme=zxing;package=com.google.zxing.client.android;S.browser_fallback_url=https%3A%2F%2Fexample.com%2Fqr%3Fa%3D1;end"
        assertEquals("https://example.com/qr?a=1", ExternalLinks.fallbackOf(u))
        assertEquals("com.google.zxing.client.android", ExternalLinks.packageOf(u))
    }

    @Test fun unsafeOrMissingFallbackIsIgnored() {
        assertNull(ExternalLinks.fallbackOf("intent://x#Intent;scheme=a;S.browser_fallback_url=javascript%3Aalert(1);end"))
        assertNull(ExternalLinks.fallbackOf("intent://x#Intent;scheme=a;end"))
        assertNull(ExternalLinks.fallbackOf("intent://broken"))
        assertNull(ExternalLinks.packageOf("intent://x#Intent;scheme=a;end"))
    }
}

class AuthHostsTest {
    @Test fun signInPages() {
        listOf(
            "https://accounts.google.com/v3/signin/identifier?continue=https%3A%2F%2Fmail.google.com",
            "https://accounts.google.co.uk/ServiceLogin",
            "https://accounts.youtube.com/accounts/SetSID",
            "https://x.com/i/oauth2/authorize?client_id=abc&redirect_uri=x",
            "https://twitter.com/i/flow/login",
            "https://api.twitter.com/oauth/authenticate?oauth_token=abc",
            "https://m.facebook.com/v18.0/dialog/oauth?client_id=1&redirect_uri=fbconnect%3A%2F%2Fsuccess",
            "https://appleid.apple.com/auth/authorize?client_id=x",
            "https://login.microsoftonline.com/common/oauth2/v2.0/authorize",
            "https://example.org/authorize?response_type=code&client_id=1&redirect_uri=app%3A%2F%2Fcb",
        ).forEach { assertTrue(it, AuthHosts.isSignIn(it)) }
    }

    @Test fun normalPagesAreNotSignIn() {
        listOf("https://x.com/home", "https://www.facebook.com/somepage", "https://example.com/news?id=1",
            "https://www.google.com/search?q=login", null, "", "not a url", "https://[::1]:8080/x")
            .forEach { assertFalse(it.toString(), AuthHosts.isSignIn(it)) }
    }

    @Test fun googleRejectedPage() {
        assertTrue(AuthHosts.isGoogleRejected("https://accounts.google.com/v3/signin/rejected?rrk=46"))
        assertTrue(AuthHosts.isGoogleRejected("https://accounts.google.com/o/oauth2/auth?error=disallowed_useragent"))
        assertFalse(AuthHosts.isGoogleRejected("https://accounts.google.com/v3/signin/identifier"))
        assertFalse(AuthHosts.isGoogleRejected("https://evil.com/signin/rejected"))
    }

    @Test fun popupHosts() {
        listOf("x.com", "api.twitter.com", "accounts.google.com", "m.facebook.com", "appleid.apple.com", "accounts.google.co.in")
            .forEach { assertTrue(it, AuthHosts.allowsPopups(it)) }
        listOf("evil.com", "notx.com", "facebook.com.evil.io", null).forEach { assertFalse(it.toString(), AuthHosts.allowsPopups(it)) }
    }

    @Test fun loginHeuristicForAppOpenedLinks() {
        assertTrue(AuthHosts.looksLikeLogin("https://sso.garena.com/universal/login?app_id=100067&redirect_uri=gop100067%3A%2F%2Fauth"))
        assertFalse(AuthHosts.looksLikeLogin("https://www.bbc.com/news/world"))
    }

    @Test fun guardWrapsScript() {
        val g = AuthHosts.guard("(function(){})();")
        assertTrue(g.startsWith("if(!"))
        assertTrue(g.contains("(function(){})();"))
        assertTrue(g.contains("accounts\\.google"))
    }
}

class UserAgentsTest {
    @Test fun mobileUaLooksLikeChrome() {
        val ua = UserAgents.build("131", false)
        assertEquals("Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36", ua)
        assertFalse(ua.contains("; wv")); assertFalse(ua.contains("Version/"))
    }

    @Test fun desktopUa() {
        val ua = UserAgents.build("142", true)
        assertTrue(ua.contains("X11; Linux x86_64")); assertTrue(ua.contains("Chrome/142.0.0.0 Safari/537.36")); assertFalse(ua.contains("Mobile"))
    }

    @Test fun versionParsing() {
        val wv = "Mozilla/5.0 (Linux; Android 14; Pixel 7 Build/UQ1A.240205.004; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.39 Mobile Safari/537.36"
        assertEquals("131.0.6778.39", UserAgents.chromeVersionIn(wv))
        assertNull(UserAgents.chromeVersionIn("Mozilla/5.0 Firefox/120"))
        assertTrue(UserAgents.build("garbage", false).contains("Chrome/131.0.0.0"))
        assertTrue(UserAgents.build("133.0.1", false).contains("Chrome/133.0.0.0"))
    }
}

class FilterRulesTest {
    private val rules = FilterRules.parse("""
        ! my rules
        [Adblock Plus 2.0]
        ||ads.example.com^
        @@||good.ads.example.com^
        ||cdn.site.com/ads/
        /track/pixel
        ##.banner
        news.com,~sub.news.com##.promo
        example.org#@#.x
        ab
    """.trimIndent())

    @Test fun counts() {
        assertEquals(6, rules.count)
        assertEquals(listOf(".banner"), rules.genericCss)
        assertEquals(listOf(".promo"), rules.siteCss["news.com"])
        assertNull(rules.siteCss["~sub.news.com"])
    }

    @Test fun decisions() {
        assertEquals(true, FilterRules.decide(rules, "https://x.ads.example.com/a.js", "x.ads.example.com"))
        assertEquals(false, FilterRules.decide(rules, "https://good.ads.example.com/a.js", "good.ads.example.com"))
        assertEquals(true, FilterRules.decide(rules, "https://cdn.site.com/ads/1.png", "cdn.site.com"))
        assertEquals(true, FilterRules.decide(rules, "https://t.co/track/pixel?id=1", "t.co"))
        assertNull(FilterRules.decide(rules, "https://cdn.site.com/img/1.png", "cdn.site.com"))
        assertNull(FilterRules.decide(FilterRules.parse(""), "https://a.com", "a.com"))
    }
}
