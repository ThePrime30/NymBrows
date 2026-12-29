package com.nymbrows.browser

import com.nymbrows.browser.core.AuthHosts
import com.nymbrows.browser.core.MediaPairing
import com.nymbrows.browser.core.UserAgents
import org.junit.Assert.*
import org.junit.Test

class UserAgentPolicyTest {
    @Test fun chromeMobileByDefault() {
        // v1.5.3: a clean Chrome Mobile UA everywhere (YouTube must see a normal browser).
        assertEquals(UserAgents.Profile.CHROME, UserAgents.profileFor("https://m.youtube.com/watch?v=abc", false))
        assertEquals(UserAgents.Profile.CHROME, UserAgents.profileFor("https://github.com/login", false))
        assertEquals(UserAgents.Profile.CHROME, UserAgents.profileFor("https://www.instagram.com/", false))
        assertEquals(UserAgents.Profile.CHROME, UserAgents.profileFor("https://accounts.google.com/v3/signin/identifier", false))
        assertEquals(UserAgents.Profile.DESKTOP, UserAgents.profileFor("https://m.youtube.com/", true))
    }
}

class TrustedSitesTest {
    @Test fun trusted() {
        listOf(
            "https://github.com/login", "https://github.com/ThePrime30/NymBrows", "https://github.githubassets.com/assets/x.js",
            "https://api.github.com/user", "https://octocaptcha.com/", "https://client-api.arkoselabs.com/v2/x",
            "https://accounts.google.com/signin", "https://login.live.com/", "https://appleid.apple.com/auth",
            "https://x.com/i/flow/login", "https://www.facebook.com/login/", "https://www.instagram.com/accounts/login/",
            "https://newassets.hcaptcha.com/captcha/v1/x", "https://www.google.com/recaptcha/api2/anchor", "https://www.recaptcha.net/recaptcha/api.js",
            "https://challenges.cloudflare.com/turnstile/v0/api.js",
        ).forEach { assertTrue(it, AuthHosts.isTrusted(it)) }
    }
    @Test fun notTrusted() {
        listOf("https://www.youtube.com/", "https://www.instagram.com/reel/x/", "https://www.facebook.com/watch", "https://x.com/home",
            "https://www.google.com/search?q=a", "https://example.com/").forEach { assertFalse(it, AuthHosts.isTrusted(it)) }
    }
    @Test fun guardSkipsTrusted() {
        val g = AuthHosts.guard("go()")
        assertTrue(g.contains("githubassets"))
        assertTrue(g.contains("go()"))
    }
}

class MediaPairingTest {
    private fun efg(json: String): String {
        val b = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray())
        return java.net.URLEncoder.encode(b, "UTF-8")
    }
    private val v = "https://scontent.cdninstagram.com/o1/v/t16/f2/m69/abc.mp4?efg=" + efg("{\"vencode_tag\":\"ig-xpvds.clips.c2-C3.dash_baseline_1_v1\",\"video_id\":null}") + "&bytestart=0&byteend=900"
    private val a = "https://scontent.cdninstagram.com/o1/v/t16/f2/m69/def.mp4?efg=" + efg("{\"vencode_tag\":\"ig-xpvds.clips.c2-C3.dash_ln_heaac_vbr3_audio\"}") + "&bytestart=0&byteend=100"

    @Test fun classifiesAudio() {
        assertTrue(MediaPairing.isAudioOnly(a))
        assertFalse(MediaPairing.isAudioOnly(v))
        assertTrue(MediaPairing.isAudioOnly("https://x.com/a/song.m4a"))
    }
    @Test fun normalizesRanges() {
        val n = MediaPairing.normalize(v)
        assertFalse(n.contains("bytestart")); assertFalse(n.contains("byteend")); assertTrue(n.contains("efg="))
    }
    @Test fun picksReportedPair() {
        val p = MediaPairing.pick(v, a, emptyList())!!
        assertEquals(MediaPairing.normalize(v), p.first); assertEquals(MediaPairing.normalize(a), p.second)
    }
    @Test fun picksNewestSniffed() {
        val v2 = v.replace("abc", "zzz")
        val p = MediaPairing.pick(null, null, listOf(MediaPairing.normalize(v), MediaPairing.normalize(a), MediaPairing.normalize(v2)))!!
        assertEquals(MediaPairing.normalize(v2), p.first); assertEquals(MediaPairing.normalize(a), p.second)
    }
    @Test fun excluded() {
        assertTrue(MediaPairing.isExcluded("https://rr1---sn.googlevideo.com/videoplayback?x"))
        assertTrue(MediaPairing.isExcluded("blob:https://www.instagram.com/123"))
        assertTrue(MediaPairing.isExcluded("data:video/mp4;base64,AAA"))
        assertNull(MediaPairing.pick("https://www.youtube.com/watch?v=1", null, emptyList()))
    }
}
