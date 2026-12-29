package com.nymbrows.browser

import com.nymbrows.browser.browser.ExternalLinks
import com.nymbrows.browser.core.Scripts153
import com.nymbrows.browser.core.UserAgents
import org.junit.Assert.*
import org.junit.Test

class YouTubeIdentityTest {
    @Test fun defaultUaIsCleanChromeMobile() {
        assertEquals(UserAgents.Profile.CHROME, UserAgents.profileFor("https://www.youtube.com/", false))
        val wv = "Mozilla/5.0 (Linux; Android 14; Pixel 7 Build/UQ1A.240205.004; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/160.0.7400.12 Mobile Safari/537.36"
        val major = UserAgents.chromeVersionIn(wv)!!.substringBefore('.')
        val ua = UserAgents.build(major, false)
        assertFalse(ua.contains("; wv")); assertFalse(ua.contains("Version/4.0"))
        assertTrue(ua.contains("Chrome/160.0.0.0 Mobile Safari/537.36"))
    }

    @Test fun youTubeAppLinks() {
        assertTrue(ExternalLinks.isYouTubeAppLink("vnd.youtube:dQw4w9WgXcQ"))
        assertTrue(ExternalLinks.isYouTubeAppLink("intent://www.youtube.com/watch?v=x#Intent;scheme=https;package=com.google.android.youtube;end"))
        assertTrue(ExternalLinks.isYouTubeAppLink("intent://watch?v=x#Intent;scheme=vnd.youtube;end"))
        assertFalse(ExternalLinks.isYouTubeAppLink("https://m.youtube.com/watch?v=x"))
        assertFalse(ExternalLinks.isYouTubeAppLink("mailto:a@b.c"))
    }

    @Test fun autoAppJumpBlockedOnYouTubeOnly() {
        val i = "intent://m.youtube.com/watch?v=x#Intent;scheme=https;package=com.google.android.youtube;end"
        assertTrue(ExternalLinks.blocksAutoAppLink("m.youtube.com", i, userTap = false))
        assertTrue(ExternalLinks.blocksAutoAppLink("www.youtube.com", "vnd.youtube:x", userTap = false))
        assertTrue(ExternalLinks.blocksAutoAppLink("youtube.com", "intent://x#Intent;package=com.example;end", userTap = false))
        // A tap still opens; other sites are unaffected.
        assertFalse(ExternalLinks.blocksAutoAppLink("m.youtube.com", i, userTap = true))
        assertFalse(ExternalLinks.blocksAutoAppLink("example.com", i, userTap = false))
        assertFalse(ExternalLinks.blocksAutoAppLink(null, i, userTap = false))
        assertFalse(ExternalLinks.blocksAutoAppLink("m.youtube.com", "https://m.youtube.com/", userTap = false))
    }

    @Test fun openAppPromptCss() {
        val js = Scripts153.YT_OPEN_APP_HIDE
        listOf("ytm-app-promo-renderer", "ytm-mealbar-promo-renderer", ".open-app-button").forEach { assertTrue(it, js.contains(it)) }
        assertTrue(js.contains("display:none!important"))
        assertFalse(js.contains("\"intent")) // selectors never break the JS string literal
    }
}
