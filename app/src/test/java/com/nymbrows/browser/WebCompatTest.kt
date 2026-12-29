package com.nymbrows.browser

import com.nymbrows.browser.core.CrashLog
import com.nymbrows.browser.core.OriginRules
import com.nymbrows.browser.core.WebCompat
import org.junit.Assert.*
import org.junit.Test

/** v1.5.3: WebView compatibility mode policy, origin rules and crash-trace text. */
class WebCompatTest {
    private fun exit(reason: Int, native: Boolean = false, crash: Boolean = false, renderer: Boolean = false, uptime: Long? = null) =
        CrashLog.LastExit(reason, CrashLog.reasonName(reason), "", 0L, 100, uptime, native, crash, renderer)

    @Test fun compatModeTriggers() {
        assertEquals("native crash", WebCompat.decide(exit(5, native = true, crash = true, uptime = 600_000), false))
        assertEquals("WebView renderer exit", WebCompat.decide(exit(12, renderer = true), false))
        assertEquals("crash within 60 s of start", WebCompat.decide(exit(4, crash = true, uptime = 20_000), false))
        assertEquals("crash within 60 s of start", WebCompat.decide(null, true))
    }

    @Test fun ordinaryExitsDoNotTrigger() {
        assertNull(WebCompat.decide(null, false))
        assertNull(WebCompat.decide(exit(10), false))                              // user swiped it away
        assertNull(WebCompat.decide(exit(3), false))                               // low memory
        assertNull(WebCompat.decide(exit(4, crash = true, uptime = 300_000), false)) // Java crash after 5 min
        assertNull(WebCompat.decide(exit(4, crash = true, uptime = null), false))
    }

    @Test fun originRules() {
        for (r in listOf("*", "https://youtube.com", "https://*.youtube.com", "http://example.com:8080")) assertTrue(r, OriginRules.valid(r))
        for (r in listOf("", "youtube.com", "https://youtube.com/", "https://youtube.com/watch", "*.youtube.com", "https://*", "ftp://a.com", "https://a.*.com"))
            assertFalse(r, OriginRules.valid(r))
        assertFalse(OriginRules.valid(emptySet<String>()))
        assertTrue(OriginRules.valid(setOf("https://youtube.com", "https://*.youtube.com")))
    }

    @Test fun traceTextKeepsReadableParts() {
        assertEquals("plain ANR trace\nline 2", CrashLog.traceText("plain ANR trace\nline 2".toByteArray()))
        val proto = byteArrayOf(0x0a, 0x12) + "Abort message: render process".toByteArray() + byteArrayOf(0, 1, 2, -1) +
            "libwebviewchromium.so".toByteArray() + byteArrayOf(0x10, 0x05) + "ab".toByteArray()
        val t = CrashLog.traceText(proto)
        assertTrue(t.contains("Abort message: render process"))
        assertTrue(t.contains("libwebviewchromium.so"))
        assertFalse(t.contains("\u0000"))
    }

    @Test fun exitReasonNames() {
        assertEquals("CRASH_NATIVE", CrashLog.reasonName(5))
        assertEquals("ANR", CrashLog.reasonName(6))
        assertEquals("DEPENDENCY_DIED", CrashLog.reasonName(12))
    }
}
