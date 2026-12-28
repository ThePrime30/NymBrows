package com.nymbrows.browser

import com.nymbrows.browser.core.MediaPairing
import com.nymbrows.browser.core.MediaRep
import com.nymbrows.browser.core.MediaReps
import com.nymbrows.browser.core.OfferBuilder
import com.nymbrows.browser.core.ResolvedStream
import com.nymbrows.browser.core.StreamResolver
import com.nymbrows.browser.core.VideoCandidate
import com.nymbrows.browser.core.VideoPick
import org.junit.Assert.*
import org.junit.Test

private fun b64(s: String): String {
    val t = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    val b = s.toByteArray(); val sb = StringBuilder()
    var i = 0
    while (i < b.size) {
        val n = ((b[i].toInt() and 255) shl 16) or ((if (i + 1 < b.size) b[i + 1].toInt() and 255 else 0) shl 8) or (if (i + 2 < b.size) b[i + 2].toInt() and 255 else 0)
        sb.append(t[n shr 18 and 63]).append(t[n shr 12 and 63]).append(if (i + 1 < b.size) t[n shr 6 and 63] else '=').append(if (i + 2 < b.size) t[n and 63] else '=')
        i += 3
    }
    return sb.toString()
}

/** A Meta CDN URL like Instagram's, with an efg tag naming the asset. */
private fun ig(path: String, tag: String, asset: Long, dur: Int = 15, bitrate: Long = 900000, range: Boolean = true): String {
    val efg = java.net.URLEncoder.encode(b64("""{"vencode_tag":"$tag","video_id":null,"xpv_asset_id":$asset,"duration_s":$dur,"bitrate":$bitrate,"urlgen_source":"www"}"""), "UTF-8")
    return "https://scontent-x.cdninstagram.com/o1/v/t16/f2/m86/$path.mp4?efg=$efg&_nc_ht=x&oh=1" + if (range) "&bytestart=0&byteend=999" else ""
}

private fun cand(
    i: Int, area: Double, ratio: Double = 1.0, paused: Boolean = false, adv: Long = 200, hidden: Boolean = false, occ: Boolean = false,
    src: String = "blob:https://www.instagram.com/x$i", vurl: String = "", aurl: String = "", dur: Double = 15.0, w: Double = 400.0, h: Double = 700.0,
) = VideoCandidate(i, area, ratio, w, h, paused, false, adv, hidden, occ, src, vurl, aurl, 3.0, dur, 720, 1280)

class VisibleVideoPickTest {
    @Test fun largestVisibleWins() {
        val c = listOf(cand(0, 20_000.0, ratio = 0.9), cand(1, 280_000.0), cand(2, 0.0, ratio = 0.0))
        assertEquals(1, VideoPick.choose(c)!!.index)
    }

    @Test fun offscreenPreloadedReelNeverChosen() {
        // The next reel plays muted below the fold (10 % visible); the one on screen is paused for a moment.
        val c = listOf(cand(0, 300_000.0, paused = true, adv = 4000), cand(1, 30_000.0, ratio = 0.1, adv = 100))
        assertEquals(0, VideoPick.choose(c)!!.index)
    }

    @Test fun hiddenOrCoveredIgnored() {
        val c = listOf(cand(0, 300_000.0, hidden = true), cand(1, 300_000.0, occ = true), cand(2, 200_000.0))
        assertEquals(2, VideoPick.choose(c)!!.index)
    }

    @Test fun lessThanHalfVisibleIsNotEnough() {
        assertNull(VideoPick.choose(listOf(cand(0, 100_000.0, ratio = 0.49))))
        assertNotNull(VideoPick.choose(listOf(cand(0, 100_000.0, ratio = 0.5))))
    }

    @Test fun tinyVideosIgnored() {
        assertNull(VideoPick.choose(listOf(cand(0, 9_000.0, w = 100.0, h = 90.0))))
    }

    @Test fun amongComparablePrefersPlayingAndAdvancing() {
        // Two feed videos of similar visible size: the one that plays and moves wins over a bigger paused one.
        val c = listOf(cand(0, 200_000.0, paused = true, adv = -1), cand(1, 170_000.0, adv = 300), cand(2, 180_000.0, adv = 9000))
        assertEquals(1, VideoPick.choose(c)!!.index)
    }

    @Test fun clearlyLargerBeatsSmallPlaying() {
        val c = listOf(cand(0, 300_000.0, paused = true), cand(1, 60_000.0, adv = 100))
        assertEquals(0, VideoPick.choose(c)!!.index)
    }

    @Test fun parsesPageJson() {
        val json = """[{"i":0,"a":1000,"ratio":0.2,"cw":300,"ch":500,"paused":false,"ended":false,"adv":50,"hid":false,"occ":false,"src":"blob:x","vurl":"","aurl":""},
            {"i":1,"a":250000,"ratio":1,"cw":400,"ch":700,"paused":false,"ended":false,"adv":120,"hid":false,"occ":false,"src":"blob:y","vurl":"https://a/v.mp4","aurl":"https://a/a.mp4","time":4.5,"dur":30}]"""
        val l = VideoPick.parseList("\"" + json.replace("\"", "\\\"").replace("\n", "") + "\"")
        assertEquals(2, l.size)
        val p = VideoPick.choose(l)!!
        assertEquals(1, p.index); assertEquals("https://a/v.mp4", p.videoUrl); assertEquals(4.5, p.time, 0.001)
        assertTrue(VideoPick.parseList("null").isEmpty())
    }
}

class StreamResolverTest {
    private val vA = ig("minecraft_v", "ig-xpvds.clips.c2-C3.dash_baseline_1_v1", 111)
    private val aA = ig("minecraft_a", "ig-xpvds.clips.c2-C3.dash_ln_heaac_vbr3_audio", 111)
    private val vB = ig("guitar_v", "ig-xpvds.clips.c2-C3.dash_baseline_1_v1", 222, dur = 92)
    private val aB = ig("guitar_a", "ig-xpvds.clips.c2-C3.dash_ln_heaac_vbr3_audio", 222, dur = 92)

    @Test fun mseMappedElementUsesItsOwnFilesNotTheNewest() {
        // Guitar reel (B) was fetched last (preloaded); the element on screen is fed by A.
        val c = cand(0, 300_000.0, vurl = vA, aurl = "")
        val r = StreamResolver.resolve(c, listOf(vA, aA, vB, aB))!!
        assertTrue(r.url.contains("minecraft_v")); assertFalse(r.url.contains("bytestart"))
        assertTrue(r.audioUrl!!.contains("minecraft_a"))
    }

    @Test fun unmappedMseMatchesByUniqueDuration() {
        val r = StreamResolver.resolve(cand(0, 300_000.0, dur = 15.04), listOf(vA, aA, vB, aB))!!
        assertTrue(r.url.contains("minecraft_v")); assertTrue(r.audioUrl!!.contains("minecraft_a"))
    }

    @Test fun ambiguousOrUnknownIsNotGuessed() {
        val vC = ig("other_v", "dash_baseline_1_v1", 333, dur = 15)
        assertNull(StreamResolver.resolve(cand(0, 300_000.0, dur = 15.0), listOf(vA, vC)))
        assertNull(StreamResolver.resolve(cand(0, 300_000.0, dur = 0.0), listOf(vA, aA)))
        assertNull(StreamResolver.resolve(cand(0, 300_000.0, dur = 40.0), listOf(vA, aA, vB, aB)))
    }

    @Test fun progressiveSrcUsedAsIs() {
        val r = StreamResolver.resolve(cand(0, 1.0, src = "https://cdn.example.com/clip.mp4"), emptyList())!!
        assertEquals("https://cdn.example.com/clip.mp4", r.url); assertNull(r.audioUrl); assertEquals("video", r.kind)
    }

    @Test fun excludedSourcesNeverResolved() {
        assertNull(StreamResolver.resolve(cand(0, 1.0, src = "https://rr1.googlevideo.com/videoplayback?x"), emptyList()))
        assertNull(StreamResolver.resolve(cand(0, 1.0, src = "data:video/mp4;base64,AAAA"), emptyList()))
        assertNull(StreamResolver.resolve(cand(0, 1.0, vurl = "https://rr1.googlevideo.com/videoplayback"), emptyList()))
    }

    @Test fun hlsOnlyWhenSingleMaster() {
        val one = StreamResolver.resolve(cand(0, 1.0, src = "blob:https://site/1"), listOf("https://site/master.m3u8"))!!
        assertEquals("hls", one.kind)
        assertNull(StreamResolver.resolve(cand(0, 1.0, src = "blob:https://site/1"), listOf("https://site/a.m3u8", "https://site/b.m3u8")))
    }

    @Test fun assetHelpers() {
        assertEquals("111", MediaPairing.assetId(vA))
        assertEquals(15.0, MediaPairing.durationOf(vA)!!, 0.01)
        assertEquals(900000L, MediaPairing.bitrateOf(vA))
        assertEquals("h264", MediaPairing.codecOf(vA))
        assertTrue(MediaPairing.isAudioOnly(aA)); assertFalse(MediaPairing.isAudioOnly(vA))
        assertTrue(MediaPairing.audioForAsset(vB, listOf(aA, aB, vA))!!.contains("guitar_a"))
        assertNull(MediaPairing.audioForAsset(vB, listOf(aA)))
        assertTrue(MediaPairing.isMetaCdn(vA)); assertFalse(MediaPairing.isMetaCdn("https://example.com/v.mp4"))
    }
}

class MediaRepsTest {
    private val v720 = ig("r720", "dash_baseline_1_v1", 555, range = false)
    private val v360 = ig("r360", "dash_baseline_3_v1", 555, range = false)
    private val aud = ig("raud", "dash_ln_heaac_vbr3_audio", 555, range = false)

    private fun mpd() = """<?xml version="1.0"?><MPD xmlns="urn:mpeg:dash:schema:mpd:2011" mediaPresentationDuration="PT0H0M15.040S"><Period>
        <AdaptationSet segmentAlignment="true" contentType="video">
          <Representation id="1" mimeType="video/mp4" codecs="avc1.4d401f" width="720" height="1280" bandwidth="1200000"><BaseURL>${v720.replace("&", "&amp;")}</BaseURL><SegmentBase indexRange="0-1"/></Representation>
          <Representation id="2" mimeType="video/mp4" codecs="avc1.4d401e" width="360" height="640" bandwidth="350000"><BaseURL>${v360.replace("&", "&amp;")}</BaseURL></Representation>
        </AdaptationSet>
        <AdaptationSet contentType="audio"><Representation id="3" mimeType="audio/mp4" codecs="mp4a.40.5" bandwidth="64000"><BaseURL>${aud.replace("&", "&amp;")}</BaseURL></Representation></AdaptationSet>
        </Period></MPD>"""

    @Test fun parsesMpd() {
        val reps = MediaReps.parseMpd(mpd())
        assertEquals(3, reps.size)
        val r720 = reps.first { it.height == 1280 }
        assertEquals(720, r720.width); assertEquals(1200000L, r720.bandwidth); assertFalse(r720.audio)
        assertTrue(r720.url.contains("&_nc_ht=x")); assertFalse(r720.url.contains("&amp;"))
        assertTrue(reps.single { it.audio }.url.contains("raud"))
        assertEquals(15.04, r720.duration, 0.001)
        assertEquals("avc1", MediaReps.codecName(r720.codecs))
    }

    @Test fun isoDurations() {
        assertEquals(65.5, MediaReps.isoSeconds("PT1M5.5S"), 0.001)
        assertEquals(3600.0, MediaReps.isoSeconds("PT1H"), 0.001)
    }

    @Test fun offerListsQualitiesWithAudioFirstCombined() {
        val reps = MediaReps.parseMpd(mpd()) + MediaRep(ig("other", "dash_baseline_1_v1", 999, range = false), false, 720, 1280, 1, "avc1")
        val stream = ResolvedStream(MediaPairing.normalize(v360), "video", null)
        val opts = OfferBuilder.options(stream, reps, 360, 640)
        // 720p and 360p of THIS asset (not asset 999), each muxed with the asset's audio, then audio only.
        assertEquals(listOf("720p", "360p", "Audio"), opts.map { it.label })
        assertTrue(opts[0].combined && opts[0].audioUrl!!.contains("raud"))
        assertTrue(opts.none { it.url.contains("other") })
        assertTrue(opts.last().audioOnly)
    }

    @Test fun offerWithoutRenditionsStillOffersThePlayingFile() {
        val vA = ig("solo_v", "dash_baseline_1_v1", 777)
        val aA = ig("solo_a", "dash_ln_heaac_vbr3_audio", 777)
        val st = ResolvedStream(MediaPairing.normalize(vA), "video", MediaPairing.normalize(aA))
        val opts = OfferBuilder.options(st, emptyList(), 720, 1280)
        assertEquals(st.url, opts[0].url); assertEquals("720p", opts[0].label); assertTrue(opts[0].combined)
        assertTrue(opts[1].audioOnly)
    }

    @Test fun progressiveVersionsParsed() {
        val reps = MediaReps.parseVersions("""[{"type":101,"width":720,"height":1280,"url":"https://x.cdninstagram.com/p.mp4?efg=a"},{"width":0,"height":0,"url":"nope"}]""")
        assertEquals(1, reps.size); assertTrue(reps[0].progressive)
    }
}
