package com.nymbrows.browser

import com.nymbrows.browser.core.AuthHosts
import com.nymbrows.browser.core.UserAgents
import com.nymbrows.browser.core.YouTubeAds
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 1.5.4 (versionCode 15): Google Search kept answering with its "unusual traffic" reCAPTCHA. Google's sites
 * now get the stock WebView identity, no API-patching scripts and no request blocking.
 */
class GoogleCaptchaFixTest {
    private val google = listOf(
        "https://www.google.com/search?q=hi", "https://google.com/", "https://www.google.co.uk/search?q=a",
        "https://www.google.com.bd/search?q=a", "https://consent.google.com/ml?continue=x", "https://news.google.com/",
        "https://www.google.de/", "https://www.google.com/sorry/index?continue=x",
    )
    private val notGoogle = listOf(
        "https://m.youtube.com/watch?v=x", "https://notgoogle.com/", "https://google.com.evil.example/",
        "https://example.com/google.com", "https://github.com/login", "https://www.googlevideo.com/x", null, "garbage",
    )

    @Test fun googleHostsRecognised() {
        google.forEach { assertTrue(it, AuthHosts.isGoogle(it)) }
        notGoogle.forEach { assertFalse(it.toString(), AuthHosts.isGoogle(it)) }
        // Google sign-in keeps its own policy.
        assertFalse(AuthHosts.isGoogle("https://accounts.google.com/v3/signin/identifier"))
        assertTrue(AuthHosts.isGoogleHost("accounts.google.com"))
    }

    @Test fun googleGetsNativeWebViewIdentity() {
        google.forEach { assertEquals(it, UserAgents.Profile.NATIVE, UserAgents.profileFor(it, false)) }
        // Everything else is unchanged: YouTube keeps the clean Chrome identity (vc14), sign-in keeps Chrome.
        assertEquals(UserAgents.Profile.CHROME, UserAgents.profileFor("https://m.youtube.com/watch?v=x", false))
        assertEquals(UserAgents.Profile.CHROME, UserAgents.profileFor("https://accounts.google.com/v3/signin/identifier", false))
        assertEquals(UserAgents.Profile.CHROME, UserAgents.profileFor("https://example.com/", false))
        // Desktop site still wins, and without Client Hints overrides Google stays native too.
        assertEquals(UserAgents.Profile.DESKTOP, UserAgents.profileFor("https://www.google.com/", true))
        assertEquals(UserAgents.Profile.NATIVE, UserAgents.profileFor("https://www.google.com/", false, clientHints = false))
    }

    @Test fun captchaPagesAreTrusted() {
        assertTrue(AuthHosts.isTrusted("https://www.google.com/sorry/index?continue=https://www.google.com/search"))
        assertTrue(AuthHosts.isTrusted("https://www.google.com/recaptcha/api2/anchor?k=x"))
        assertTrue(AuthHosts.isTrusted("https://www.gstatic.com/recaptcha/releases/x/recaptcha__en.js"))
        assertFalse(AuthHosts.isTrusted("https://www.google.com/search?q=a"))
        assertTrue(AuthHosts.JS_TRUSTED.contains("(recaptcha|sorry)"))
    }

    @Test fun apiPatchingGuardSkipsGoogle() {
        val g = AuthHosts.guardNoGoogle("go()")
        assertTrue(g.contains(AuthHosts.JS_SKIP) && g.contains(AuthHosts.JS_TRUSTED) && g.contains(AuthHosts.JS_GOOGLE))
        assertTrue(g.trim().endsWith("}"))
    }

    @Test fun pageSideGoogleCheckMatchesKotlin() {
        // The JS regex literal compiles the same way in Java.
        val m = Regex("/(\\(\\^\\|.*?\\$)/\\.test").find(AuthHosts.JS_GOOGLE)!!.groupValues[1]
        val re = Regex(m)
        listOf("www.google.com", "google.com", "www.google.co.uk", "www.google.com.bd", "consent.google.com").forEach { assertTrue(it, re.containsMatchIn(it)) }
        listOf("notgoogle.com", "m.youtube.com", "google.com.evil.example", "googlevideo.com").forEach { assertFalse(it, re.containsMatchIn(it)) }
    }

    @Test fun youTubeScriptletOnlyRunsOnYouTube() {
        val s = YouTubeAds.SCRIPTLET
        val guard = s.indexOf("youtube\\.com|youtube-nocookie\\.com)$/.test(")
        assertTrue(guard in 0 until s.indexOf("JSON.parse=np"))
        assertTrue(s.contains("if(window.__nymYTA)return;window.__nymYTA=1;"))
    }

    // ---- run in node when installed: the scriptlet leaves JSON / fetch / XHR untouched off YouTube
    private fun node(): String? = listOf("/usr/bin/node", "/usr/local/bin/node", "/opt/homebrew/bin/node").firstOrNull { File(it).canExecute() }

    private fun runIn(host: String): String {
        val n = node(); Assume.assumeTrue("no JavaScript engine installed", n != null)
        val f = File.createTempFile("nymg", ".js")
        try {
            f.writeText("""
                var location={hostname:${JSONObject.quote(host)}};var window=globalThis;var document={addEventListener:function(){},getElementById:function(){return null;},documentElement:null};
                function Response(){};Response.prototype.text=function(){};Response.prototype.json=function(){};
                function XMLHttpRequest(){};XMLHttpRequest.prototype.open=function(){};
                var jp=JSON.parse,rt=Response.prototype.text,xo=XMLHttpRequest.prototype.open;
                ${YouTubeAds.SCRIPTLET}
                console.log((JSON.parse===jp)+','+(Response.prototype.text===rt)+','+(XMLHttpRequest.prototype.open===xo)+','+(globalThis.__nymYTA===1));
            """.trimIndent())
            val p = ProcessBuilder(n, f.absolutePath).redirectErrorStream(true).start()
            assertTrue(p.waitFor(30, TimeUnit.SECONDS))
            return p.inputStream.bufferedReader().readText().trim()
        } finally { f.delete() }
    }

    @Test fun scriptletIsInertOnGoogle() {
        assertEquals("true,true,true,false", runIn("www.google.com"))
        assertEquals("true,true,true,false", runIn("example.com"))
        // On YouTube it still installs its hooks.
        assertEquals("false,false,false,true", runIn("m.youtube.com"))
    }
}
