package com.nymbrows.browser

import com.nymbrows.browser.browser.BrowserController
import com.nymbrows.browser.core.Breadcrumbs
import com.nymbrows.browser.core.CrashLog
import com.nymbrows.browser.core.DisplayRate
import com.nymbrows.browser.core.SafeMode
import com.nymbrows.browser.core.Scripts14
import com.nymbrows.browser.core.Scripts153
import com.nymbrows.browser.core.Tombstone
import com.nymbrows.browser.core.UserAgents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

/** 1.5.3 (versionCode 13): startup crash loop, crash log decoding, safe start and YouTube playback fixes. */
class StartupCrashFixTest {

    // ---------------------------------------------------------------- tiny protobuf writer for tombstones
    private class Pb {
        val out = ByteArrayOutputStream()
        fun varint(v: Long) { var x = v; while (true) { if (x and 0x7fL.inv() == 0L) { out.write(x.toInt()); return }; out.write(((x and 0x7f) or 0x80).toInt()); x = x ushr 7 } }
        fun tag(f: Int, w: Int) = varint(((f shl 3) or w).toLong())
        fun int(f: Int, v: Long) = apply { tag(f, 0); varint(v) }
        fun str(f: Int, s: String) = bytes(f, s.toByteArray())
        fun bytes(f: Int, b: ByteArray) = apply { tag(f, 2); varint(b.size.toLong()); out.write(b) }
        fun msg(f: Int, m: Pb) = bytes(f, m.out.toByteArray())
        fun build(): ByteArray = out.toByteArray()
    }

    private fun frame(relPc: Long, file: String, fn: String = "", build: String = "") =
        Pb().int(1, relPc).int(2, relPc + 0x7000000000L).also { if (fn.isNotEmpty()) it.str(4, fn).int(5, 12) }.str(6, file).also { if (build.isNotEmpty()) it.str(8, build) }

    private fun thread(id: Int, name: String, frames: List<Pb>) = Pb().int(1, id.toLong()).str(2, name).also { t -> frames.forEach { t.msg(4, it) } }

    private fun tombstone(): ByteArray {
        val sig = Pb().int(1, 5).str(2, "SIGTRAP").int(3, 1).str(4, "TRAP_BRKPT").int(8, 1).int(9, 0x7758a1e108L)
        val crashing = thread(4321, "VizWebView", listOf(
            frame(0x4c2a10, "/data/app/~~x/com.google.android.webview/base.apk!libwebviewchromium.so", build = "abc123"),
            frame(0x4c1000, "/data/app/~~x/com.google.android.webview/base.apk!libwebviewchromium.so"),
            frame(0x5f0c, "/system/lib64/libc.so", fn = "__pthread_start"),
        ))
        val other1 = thread(4300, "com.nymbrows.browser", listOf(frame(0x1000, "/system/lib64/libc.so", fn = "epoll_wait")))
        val other2 = thread(4400, "blastAsyncWork", emptyList())
        val log = Pb().str(1, "main").msg(2, Pb().str(1, "12-29 10:00:01.123").int(2, 4300).int(3, 4321).int(4, 7).str(5, "chromium")
            .str(6, "[FATAL:surface_aggregator.cc(123)] Check failed: false"))
        return Pb().int(1, 3).str(2, "Redmi/25078RA3EA:16/OS3.0.304.0:user/release-keys").int(5, 4300).int(6, 4321).int(7, 10123)
            .str(9, "com.nymbrows.browser").msg(10, sig).str(14, "")
            .msg(16, Pb().int(1, 4400).msg(2, other2))     // the crashing thread is not the first entry
            .msg(16, Pb().int(1, 4321).msg(2, crashing))
            .msg(16, Pb().int(1, 4300).msg(2, other1))
            .msg(18, log).int(20, 3).build()
    }

    @Test fun tombstoneDecodesCrashingThreadFirst() {
        val rep = Tombstone.parse(tombstone())!!
        assertEquals(4321, rep.tid)
        assertEquals("SIGTRAP", rep.signalName); assertEquals("TRAP_BRKPT", rep.signalCodeName)
        assertEquals(0x7758a1e108L, rep.faultAddress)
        assertEquals(3, rep.threads.size)
        assertEquals("VizWebView", rep.threads[4321]!!.name)
        val text = Tombstone.format(rep)
        val crashAt = text.indexOf("Crashing thread: VizWebView (tid 4321)")
        assertTrue(text, crashAt >= 0)
        assertTrue(text.contains("#00 pc 00000000004c2a10  /data/app/~~x/com.google.android.webview/base.apk!libwebviewchromium.so (BuildId: abc123)"))
        assertTrue(text.contains("(__pthread_start+12)"))
        assertTrue(text.contains("Abort message: (none)"))
        assertTrue(text.contains("Check failed: false"))
        val others = text.indexOf("Other threads (2): ")
        assertTrue(others > crashAt)
        assertTrue(text.contains("blastAsyncWork(4400)"))
        assertTrue(text.indexOf("Abort message") in crashAt..others)
        assertTrue(text.length < 15_000)
    }

    @Test fun tombstoneRejectsGarbageAndText() {
        assertNull(Tombstone.parse("----- pid 123 at 2026 -----\nCmd line: x".toByteArray()))
        assertNull(Tombstone.parse(byteArrayOf(0x0a, 0x7f, 1, 2)))
        val t = tombstone(); assertNull(Tombstone.parse(t.copyOf(t.size / 2)))
    }

    @Test fun compactStaysBelowLimit() {
        val big = "x".repeat(40_000)
        val c = CrashLog.compact(big, CrashLog.MAX_SHARE)
        assertTrue(c.toByteArray().size <= CrashLog.MAX_SHARE)
        assertEquals("short", CrashLog.compact("short", CrashLog.MAX_SHARE))
    }

    @Test fun breadcrumbRingKeepsLast60InOrder() {
        val steps = (1..75).map { "step $it" }
        val got = Breadcrumbs.decode(Breadcrumbs.encodeForTest(steps))
        assertEquals(Breadcrumbs.SLOTS, got.size)
        assertEquals("step 16", got.first()); assertEquals("step 75", got.last())
        assertTrue(Breadcrumbs.decode(ByteArray(10)).isEmpty())
        assertEquals(listOf("a", "b"), Breadcrumbs.decode(Breadcrumbs.encodeForTest(listOf("a", "b"))))
    }

    // ---------------------------------------------------------------- refresh rate
    private val m60 = DisplayRate.ModeInfo(1, 720, 1600, 60f)
    private val m120a = DisplayRate.ModeInfo(2, 720, 1600, 120f)
    private val m120b = DisplayRate.ModeInfo(3, 720, 1600, 120.00001f)
    private val m90 = DisplayRate.ModeInfo(4, 720, 1600, 90f)
    private val big120 = DisplayRate.ModeInfo(5, 1080, 2400, 120f)
    private val all = listOf(m60, m120b, m90, m120a, big120)

    @Test fun twinModesNeverFlip() {
        // Current mode is one of two 120 Hz twins: max and "120" both keep it (no switch to the other twin).
        assertEquals(m120b, DisplayRate.pick(all, m120b, "max"))
        assertEquals(m120b, DisplayRate.pick(all, m120b, "120"))
        assertEquals(m120a, DisplayRate.pick(all, m120a, "120"))
        // From 60 Hz the choice among twins is stable (lowest mode id), and the resolution never changes.
        assertEquals(m120a, DisplayRate.pick(all, m60, "max"))
        assertEquals(m120a, DisplayRate.pick(all.reversed(), m60, "max"))
        assertEquals(listOf(60, 90, 120), DisplayRate.distinctModes(all, m60).map { Math.round(it.rate) })
    }

    @Test fun refreshRatePrefs() {
        assertNull(DisplayRate.pick(all, m60, "auto"))
        assertEquals(m90, DisplayRate.pick(all, m60, "88"))
        assertEquals(m60, DisplayRate.pick(all, m60, "60"))
        assertNull(DisplayRate.pick(emptyList(), null, "max"))
        assertEquals("max", DisplayRate.DEFAULT)
    }

    // ---------------------------------------------------------------- safe start
    private fun exit(reason: Int, native: Boolean = false, crash: Boolean = false, renderer: Boolean = false, uptime: Long? = null) =
        CrashLog.LastExit(reason, CrashLog.reasonName(reason), "", 0L, 100, uptime, native, crash, renderer)

    @Test fun safeStartPolicy() {
        assertNotNull(SafeMode.decide(exit(5, native = true, crash = true, uptime = 3_000), false))
        assertNotNull(SafeMode.decide(exit(5, native = true, crash = true, uptime = null), false))
        assertNotNull(SafeMode.decide(exit(12, renderer = true, uptime = 10_000), false))
        assertNotNull(SafeMode.decide(null, true))
        assertNull(SafeMode.decide(exit(5, native = true, crash = true, uptime = 600_000), false)) // crash after 10 min
        assertNull(SafeMode.decide(exit(12, renderer = true, uptime = 45_000), false))
        assertNull(SafeMode.decide(exit(10), false))
        assertNull(SafeMode.decide(null, false))
    }

    @Test fun safeSessionKeepsCrashedTabs() {
        val kept = JSONArray().put(JSONObject().put("url", "https://m.youtube.com/watch?v=x").put("title", "YT"))
            .put(JSONObject().put("url", "").put("title", "New tab"))
        val live = JSONArray().put(JSONObject().put("url", "").put("title", "New tab")).put(JSONObject().put("url", "https://example.com").put("title", "Ex"))
        val m = SafeMode.mergeSession(kept, live, 1)
        val tabs = m.getJSONArray("tabs")
        assertEquals(3, tabs.length())
        assertEquals("https://m.youtube.com/watch?v=x", tabs.getJSONObject(0).getString("url"))
        assertEquals(2, m.getInt("current")) // still points at the live tab the user was on
        assertEquals(0, SafeMode.mergeSession(null, live, 0).getInt("current"))
    }

    // ---------------------------------------------------------------- YouTube
    @Test fun youTubeRequestsNeverBlocked() {
        val yes = listOf("https://www.youtube.com/api/stats/ads?x", "https://m.youtube.com/youtubei/v1/player/ad_break?k=1",
            "https://rr3---sn-abc.googlevideo.com/videoplayback?x", "https://i.ytimg.com/vi/x/hq.jpg", "https://www.youtube.com/pagead/viewthroughconversion",
            "https://youtubei.googleapis.com/youtubei/v1/player", "https://www.youtube-nocookie.com/embed/x")
        yes.forEach { assertTrue(it, BrowserController.YT_REQUEST_HOST.containsMatchIn(it)) }
        val no = listOf("https://ad.doubleclick.net/x", "https://evil.com/?u=https://www.youtube.com/", "https://notyoutube.com/x", "https://youtube.com.evil.net/x")
        no.forEach { assertFalse(it, BrowserController.YT_REQUEST_HOST.containsMatchIn(it)) }
        assertTrue(BrowserController.isYouTube("m.youtube.com"))
    }

    @Test fun pauseGuardIgnoresScrollTouches() {
        val js = Scripts153.YT_PAUSE_GUARD
        assertFalse(js.contains("'touchstart'")); assertFalse(js.contains("'pointerdown'"))
        assertTrue(js.contains("'click','keydown'"))
        assertTrue(js.contains("NotAllowedError"))
        assertTrue(Scripts153.VIDEO_AD_SKIP.contains("youtube\\.com"))
    }

    @Test fun uaAndClientHintsAgree() {
        // With Client Hints overrides: clean Chrome UA (hints then say Chrome with the same version).
        assertEquals(UserAgents.Profile.CHROME, UserAgents.profileFor("https://m.youtube.com/watch?v=x", false, clientHints = true))
        // Without them (compatibility mode): the engine's own UA, which matches its own Sec-CH-UA.
        assertEquals(UserAgents.Profile.NATIVE, UserAgents.profileFor("https://m.youtube.com/watch?v=x", false, clientHints = false))
        assertEquals(UserAgents.Profile.DESKTOP, UserAgents.profileFor("https://m.youtube.com/", true, clientHints = false))
        val wv = "Mozilla/5.0 (Linux; Android 16; 25078RA3EA Build/BP2A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/159.0.8154.107 Mobile Safari/537.36"
        assertTrue(UserAgents.build(UserAgents.chromeVersionIn(wv)!!.substringBefore('.'), false).contains("Chrome/159.0.0.0 Mobile"))
    }

    @Test fun spacerHasLoopGuard() {
        val js = Scripts14.spacer(100)
        assertTrue(js.contains("__nymSp")); assertTrue(js.contains("st.flips>=3"))
        assertTrue(js.contains("if(st.fb!==fb){st.fb=fb;NymBridge.onFixedBottom(fb);}"))
        assertTrue(js.contains("})(100);"))
    }
}
