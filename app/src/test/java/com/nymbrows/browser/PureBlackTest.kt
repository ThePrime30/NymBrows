package com.nymbrows.browser

import com.nymbrows.browser.core.PureBlack
import com.nymbrows.browser.core.Scripts14
import org.junit.Assert.*
import org.junit.Test

/** v1.5.3 fixes: colour classifier of the pure black "blacken" pass. */
class PureBlackTest {
    private fun hex(h: String): PureBlack.Rgba {
        val v = h.removePrefix("#").toInt(16)
        return PureBlack.Rgba(v shr 16, (v shr 8) and 255, v and 255)
    }

    @Test fun parsesComputedColours() {
        assertEquals(PureBlack.Rgba(31, 31, 31), PureBlack.parse("rgb(31, 31, 31)"))
        assertEquals(PureBlack.Rgba(0, 0, 0, 0.5), PureBlack.parse("rgba(0, 0, 0, 0.5)"))
        assertEquals(PureBlack.Rgba(27, 26, 25, 0.9), PureBlack.parse("rgb(27 26 25 / 0.9)"))
        assertNull(PureBlack.parse("transparent"))
        assertNull(PureBlack.parse("oklch(0.2 0 0)"))
    }

    @Test fun yahooDarkGreysBecomeBlack() {
        // search.yahoo.com dark mode: result cards and section bands #1f1f1f .. #2a2a2a; header already #000.
        for (c in listOf("#1f1f1f", "#202020", "#232323", "#262626", "#2a2a2a")) assertTrue(c, PureBlack.blackensSurface(hex(c)))
        assertFalse("already black", PureBlack.blackensSurface(hex("#000000")))
        assertTrue(PureBlack.isNearBlackGrey(hex("#000000")))
    }

    @Test fun searchEngineDarkPalettes() {
        // Typical dark-mode surface greys of Google, Bing, DuckDuckGo, Brave, Startpage, Ecosia and Yandex.
        val surfaces = mapOf(
            "google" to listOf("#202124", "#171717", "#28292c"),
            "bing" to listOf("#1b1a19", "#252423", "#2b2b2b"),
            "duckduckgo" to listOf("#161616", "#1c1c1c", "#282828"),
            "brave" to listOf("#17191e", "#1e2029", "#212329"),
            "startpage" to listOf("#1d1d1d", "#262626", "#2a2a2a"),
            "ecosia" to listOf("#121212", "#1d1d1d", "#242424"),
            "yandex" to listOf("#151515", "#202020", "#2b2b2b"),
        )
        surfaces.forEach { (engine, cs) -> cs.forEach { assertTrue("$engine $it", PureBlack.blackensSurface(hex(it))) } }
    }

    @Test fun boundaryAndNonGreysAreKept() {
        assertTrue(PureBlack.blackensSurface(hex("#303030")))
        assertTrue(PureBlack.blackensSurface(hex("#303134")))      // Google search box: blue channel 0x34
        assertTrue(PureBlack.blackensSurface(hex("#363636")))      // every channel exactly 0x36
        assertFalse(PureBlack.blackensSurface(hex("#373737")))     // above 0x36
        assertFalse(PureBlack.blackensSurface(hex("#36363a")))     // one channel above 0x36
        assertFalse(PureBlack.blackensSurface(hex("#361e1e")))     // within the limit but not neutral (spread 0x18)
        assertFalse(PureBlack.blackensSurface(hex("#1a237e")))     // dark blue
        assertFalse(PureBlack.blackensSurface(hex("#300a0a")))     // dark red, not neutral
        assertFalse(PureBlack.blackensSurface(hex("#0a280a")))     // dark green, not neutral
        assertFalse(PureBlack.blackensSurface(hex("#3c4043")))     // chip grey, too light
        assertFalse(PureBlack.blackensSurface(PureBlack.Rgba(0, 0, 0, 0.5)))   // scrim
        assertFalse(PureBlack.blackensSurface(PureBlack.Rgba(31, 31, 31, 0.3))) // faint overlay
        assertTrue(PureBlack.blackensSurface(PureBlack.Rgba(28, 28, 28, 0.9)))  // translucent sticky bar
        assertFalse(PureBlack.blackensSurface(null))
    }

    @Test fun bordersAndSeparators() {
        assertTrue(PureBlack.recoloursBorder(hex("#2a2a2a")))
        assertTrue(PureBlack.recoloursBorder(hex("#000000")))
        assertFalse(PureBlack.recoloursBorder(hex("#1a1a1a")))
        assertFalse(PureBlack.recoloursBorder(hex("#3c4043")))
        assertEquals("#1a1a1a", PureBlack.BORDER)
    }

    @Test fun gradients() {
        assertTrue(PureBlack.isNearBlackGradient("linear-gradient(rgb(31, 31, 31), rgb(42, 42, 42))"))
        assertTrue(PureBlack.isNearBlackGradient("linear-gradient(180deg, rgb(32, 33, 36) 0%, rgb(23, 23, 23) 100%)"))
        assertFalse(PureBlack.isNearBlackGradient("linear-gradient(rgba(0, 0, 0, 0), rgb(31, 31, 31))")) // fade overlay
        assertFalse(PureBlack.isNearBlackGradient("linear-gradient(rgb(31, 31, 31), rgb(200, 0, 0))"))
        assertFalse(PureBlack.isNearBlackGradient("url(\"a.png\"), linear-gradient(rgb(31, 31, 31), rgb(31, 31, 31))"))
        assertFalse(PureBlack.isNearBlackGradient("none"))
    }

    @Test fun onlyVeryDarkTextIsLifted() {
        assertTrue(PureBlack.liftsText(hex("#202124")))
        assertTrue(PureBlack.liftsText(hex("#1a0dab")))   // light-theme link blue
        assertFalse(PureBlack.liftsText(hex("#e8eaed")))
        assertFalse(PureBlack.liftsText(hex("#8ab4f8")))
        assertFalse(PureBlack.liftsText(hex("#9aa0a6")))
        assertFalse(PureBlack.liftsText(PureBlack.Rgba(0, 0, 0, 0.1)))
    }

    @Test fun scriptsCarryTheSameRules() {
        val on = Scripts14.PURE_BLACK_ON
        assertTrue(on.contains("PB_MAX=54,PB_SPREAD=20"))
        assertTrue(on.contains("MutationObserver"))
        assertTrue(on.contains("requestAnimationFrame"))
        assertFalse("no unresolved template", on.contains("\${"))
        val wrapped = Scripts14.pureBlackAtDocEnd(setOf("example.com"))
        assertTrue(wrapped.contains("DOMContentLoaded"))
        assertTrue(wrapped.contains("\"example.com\""))
        assertTrue(Scripts14.PURE_BLACK_OFF.contains("__nymPB"))
    }
}
