package com.nymbrows.browser

import com.nymbrows.browser.core.StreamResolver
import com.nymbrows.browser.core.VideoCandidate
import com.nymbrows.browser.core.VideoPick
import org.junit.Assert.*
import org.junit.Test

private fun v(
    i: Int, area: Double, ratio: Double = 1.0, paused: Boolean = false, adv: Long = 200, hidden: Boolean = false,
    src: String = "blob:https://site.example/v$i", dur: Double = 15.0,
) = VideoCandidate(i, area, ratio, 400.0, 700.0, paused, false, adv, hidden, false, src, "", "", 3.0, dur, 720, 1280)

/** Download / player must target exactly the video the user means, never a guess (strict targeting). */
class StrictVideoTargetTest {
    @Test fun twoEquallyVisiblePausedVideosAreNotCertain() {
        assertNull(VideoPick.choose(listOf(v(0, 200_000.0, paused = true, adv = -1), v(1, 190_000.0, paused = true, adv = -1))))
    }

    @Test fun twoEquallyVisiblePlayingVideosAreNotCertain() {
        assertNull(VideoPick.choose(listOf(v(0, 200_000.0, adv = 100), v(1, 195_000.0, adv = 300))))
    }

    @Test fun thePlayingOneWinsOverAnEqualPausedOne() {
        assertEquals(1, VideoPick.choose(listOf(v(0, 200_000.0, paused = true, adv = -1), v(1, 195_000.0, adv = 100)))!!.index)
    }

    @Test fun clearlyLargerStillWinsATie() {
        assertEquals(0, VideoPick.choose(listOf(v(0, 300_000.0, paused = true), v(1, 200_000.0, paused = true)))!!.index)
    }

    @Test fun longPressTargetIsThatElementOnly() {
        val list = listOf(v(0, 300_000.0, adv = 100), v(1, 40_000.0, paused = true))
        // The user long-pressed the small paused video: never the big playing one.
        assertEquals(1, VideoPick.byTarget(list, 1, "blob:https://site.example/v1")!!.index)
        // Its source changed (the page swapped the element's video): not certain.
        assertNull(VideoPick.byTarget(list, 1, "blob:https://site.example/other"))
        // Gone, hidden or unknown index: nothing.
        assertNull(VideoPick.byTarget(list, 5, ""))
        assertNull(VideoPick.byTarget(list, -1, ""))
        assertNull(VideoPick.byTarget(listOf(v(0, 300_000.0, hidden = true)), 0, ""))
    }

    @Test fun singleHlsMasterOnlyWhenTheVideoIsAlone() {
        val c = v(0, 300_000.0, src = "blob:https://site.example/1")
        assertNotNull(StreamResolver.resolve(c, listOf("https://site.example/master.m3u8"), videosOnPage = 1))
        assertNull(StreamResolver.resolve(c, listOf("https://site.example/master.m3u8"), videosOnPage = 2))
    }
}
