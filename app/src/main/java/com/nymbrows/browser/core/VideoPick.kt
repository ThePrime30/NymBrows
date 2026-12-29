package com.nymbrows.browser.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * One <video> on the page as the page script measured it at the moment of a tap (v1.5.3).
 * Areas are CSS pixels of the part inside the viewport; [ratio] is the IntersectionObserver-style
 * visible fraction of the element itself.
 */
data class VideoCandidate(
    val index: Int,
    val visibleArea: Double,
    val ratio: Double,
    val cssWidth: Double,
    val cssHeight: Double,
    val paused: Boolean,
    val ended: Boolean,
    /** Milliseconds since currentTime last advanced, or -1 when it never did. */
    val sinceAdvanceMs: Long,
    /** display:none / visibility:hidden / opacity 0 (itself or an ancestor). */
    val hidden: Boolean,
    /** Another <video> is drawn on top of this one's visible centre. */
    val occluded: Boolean,
    val src: String,
    val videoUrl: String = "",
    val audioUrl: String = "",
    val time: Double = 0.0,
    val duration: Double = 0.0,
    val width: Int = 0,
    val height: Int = 0,
    val muted: Boolean = false,
    val poster: String = "",
    val title: String = "",
    val page: String = "",
) {
    val playing get() = !paused && !ended
    /** Playing and its picture moved in the last 1.5 s. */
    val advancing get() = playing && sinceAdvanceMs in 0..1500
}

/**
 * Chooses the video the user is looking at. Only videos that are not hidden, not covered by another
 * video, at least 50 % visible and of a real size qualify. Among them the largest visible area wins;
 * videos whose visible area is comparable (within 60 % of the largest) are ranked by "playing and
 * advancing" first, then "playing", then area. Never falls back to an off-screen or cached element.
 */
object VideoPick {
    const val MIN_RATIO = 0.5
    const val MIN_W = 120.0
    const val MIN_H = 90.0
    private const val COMPARABLE = 0.6

    fun eligible(c: VideoCandidate): Boolean =
        !c.hidden && !c.occluded && c.ratio >= MIN_RATIO && c.visibleArea > 0 && c.cssWidth >= MIN_W && c.cssHeight >= MIN_H

    /** Two candidates whose visible areas are this close (and play / advance alike) are a tie: not certain. */
    private const val TIE = 0.85

    fun choose(cands: List<VideoCandidate>): VideoCandidate? {
        val ok = cands.filter(::eligible)
        if (ok.isEmpty()) return null
        val maxArea = ok.maxOf { it.visibleArea }
        val ranked = ok.filter { it.visibleArea >= maxArea * COMPARABLE }
            .sortedWith(compareByDescending<VideoCandidate> { it.advancing }.thenByDescending { it.playing }.thenByDescending { it.visibleArea })
        val first = ranked.first()
        // Two equally visible videos in the same state (both paused, or both playing): we can't tell which
        // one the user means, so report "couldn't detect" instead of guessing.
        val second = ranked.getOrNull(1)
        if (second != null && second.advancing == first.advancing && second.playing == first.playing &&
            second.visibleArea >= first.visibleArea * TIE) return null
        return first
    }

    /**
     * The element the user pointed at (long-press): the candidate with that [index] whose source is still
     * [src] (when known) and that is not hidden. Never another video on the page.
     */
    fun byTarget(cands: List<VideoCandidate>, index: Int, src: String): VideoCandidate? {
        if (index < 0) return null
        val c = cands.firstOrNull { it.index == index } ?: return null
        if (src.isNotEmpty() && c.src != src) return null
        if (c.hidden || c.visibleArea <= 0) return null
        return c
    }

    fun parseList(json: String?): List<VideoCandidate> {
        if (json.isNullOrBlank() || json == "null") return emptyList()
        val str = if (json.startsWith("\"")) runCatching { JSONArray("[$json]").getString(0) }.getOrNull() ?: return emptyList() else json
        val a = runCatching { JSONArray(str) }.getOrNull() ?: return emptyList()
        return (0 until a.length()).mapNotNull { k -> runCatching { fromJson(a.getJSONObject(k)) }.getOrNull() }
    }

    fun fromJson(o: JSONObject) = VideoCandidate(
        o.optInt("i"), o.optDouble("a", 0.0), o.optDouble("ratio", 0.0), o.optDouble("cw", 0.0), o.optDouble("ch", 0.0),
        o.optBoolean("paused", true), o.optBoolean("ended"), o.optLong("adv", -1), o.optBoolean("hid"), o.optBoolean("occ"),
        o.optString("src"), o.optString("vurl"), o.optString("aurl"), o.optDouble("time", 0.0), o.optDouble("dur", 0.0),
        o.optInt("w"), o.optInt("h"), o.optBoolean("muted"), o.optString("poster"), o.optString("title"), o.optString("page"),
    )
}

/** The file(s) a chosen video plays from. [audioUrl] is a separate audio-only stream (DASH), muxed on download. */
data class ResolvedStream(val url: String, val kind: String, val audioUrl: String?)

/**
 * Maps the chosen element to its source, only when that is certain:
 *  - a progressive http(s) src is used as it is;
 *  - an MSE (blob:) element uses the video / audio files the page script saw feeding THAT element's
 *    MediaSource; a missing audio file is matched by the same Meta asset id;
 *  - without that, a Meta DASH file is accepted only when exactly one sniffed asset has the element's
 *    duration; an HLS player only when the page loaded exactly one master playlist and has one video.
 * Otherwise null ("couldn't detect"), never "the newest file fetched", which on Instagram is usually
 * the next, preloaded reel.
 */
object StreamResolver {
    private val HLS = Regex("\\.m3u8(\\?|#|$)", RegexOption.IGNORE_CASE)

    /** [videosOnPage] = <video> elements with a source on the page (an unmapped HLS master needs it to be 1). */
    fun resolve(c: VideoCandidate, sniffed: List<String>, videosOnPage: Int = 1): ResolvedStream? {
        val src = c.src
        if (src.startsWith("http")) {
            if (MediaPairing.isExcluded(src)) return null
            return ResolvedStream(MediaPairing.normalize(src), if (HLS.containsMatchIn(src)) "hls" else "video", null)
        }
        if (src.isNotEmpty() && !src.startsWith("blob:")) return null // data:, mediastream: …
        val v = c.videoUrl.takeIf { it.startsWith("http") && !MediaPairing.isExcluded(it) }?.let { MediaPairing.normalize(it) }
        if (v != null) {
            if (HLS.containsMatchIn(v.substringBefore('?'))) return ResolvedStream(v, "hls", null)
            val a = c.audioUrl.takeIf { it.startsWith("http") && !MediaPairing.isExcluded(it) }?.let { MediaPairing.normalize(it) }
                ?: MediaPairing.audioForAsset(v, sniffed)
            return ResolvedStream(v, "video", a)
        }
        // Not mapped by the MSE hooks (e.g. the page fetches in a worker).
        val masters = sniffed.filter { HLS.containsMatchIn(it.substringBefore('#')) }.distinct()
        val meta = sniffed.filter { MediaPairing.isMetaCdn(it) && !MediaPairing.isExcluded(it) }
        if (meta.isNotEmpty()) {
            if (c.duration <= 0.5) return null
            val vids = meta.filter { !MediaPairing.isAudioOnly(it) }
            val byAsset = vids.groupBy { MediaPairing.assetId(it) }.filterKeys { it != null }
            val match = byAsset.filter { (_, urls) -> urls.any { u -> MediaPairing.durationOf(u)?.let { kotlin.math.abs(it - c.duration) <= 1.5 } == true } }
            if (match.size != 1) return null
            val (asset, urls) = match.entries.first()
            val vUrl = MediaPairing.normalize(urls.last())
            val aUrl = meta.lastOrNull { MediaPairing.isAudioOnly(it) && MediaPairing.assetId(it) == asset }?.let { MediaPairing.normalize(it) }
            return ResolvedStream(vUrl, "video", aUrl)
        }
        // One master playlist is only certain to be this element's when it is the only video on the page.
        if (masters.size == 1 && videosOnPage <= 1) return ResolvedStream(masters[0], "hls", null)
        return null
    }
}
