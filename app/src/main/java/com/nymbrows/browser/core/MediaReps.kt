package com.nymbrows.browser.core

import org.json.JSONArray

/**
 * One rendition of a post's video that the page described (v1.5.3): a DASH representation from the
 * page's MPD (video-only or audio-only file) or a progressive MP4 (video + audio in one file).
 */
data class MediaRep(
    val url: String,
    val audio: Boolean,
    val width: Int = 0,
    val height: Int = 0,
    val bandwidth: Long = 0,
    val codecs: String = "",
    val progressive: Boolean = false,
    val duration: Double = 0.0,
) {
    val keys: Set<String> get() = MediaPairing.assetKeys(url)
}

/** Parses the renditions Instagram / Facebook embed in their page data (pure, unit-tested). */
object MediaReps {
    private val ADAPT = Regex("<AdaptationSet\\b([^>]*)>([\\s\\S]*?)</AdaptationSet>", RegexOption.IGNORE_CASE)
    private val REP = Regex("<Representation\\b([^>]*?)(/>|>([\\s\\S]*?)</Representation>)", RegexOption.IGNORE_CASE)
    private val BASE = Regex("<BaseURL[^>]*>([\\s\\S]*?)</BaseURL>", RegexOption.IGNORE_CASE)
    private val ATTR = Regex("([A-Za-z_:][-A-Za-z0-9_:.]*)\\s*=\\s*\"([^\"]*)\"")
    private val DUR = Regex("mediaPresentationDuration\\s*=\\s*\"([^\"]+)\"")

    private fun attrs(s: String): Map<String, String> = ATTR.findAll(s).associate { it.groupValues[1] to unescape(it.groupValues[2]) }

    fun unescape(s: String) = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").trim()

    /** ISO 8601 duration ("PT1M5.2S") in seconds, 0 when absent. */
    fun isoSeconds(s: String): Double {
        val m = Regex("P(?:(\\d+)D)?T?(?:(\\d+)H)?(?:(\\d+)M)?(?:([\\d.]+)S)?").matchEntire(s.trim()) ?: return 0.0
        val (d, h, mi, se) = m.destructured
        return (d.toDoubleOrNull() ?: 0.0) * 86400 + (h.toDoubleOrNull() ?: 0.0) * 3600 + (mi.toDoubleOrNull() ?: 0.0) * 60 + (se.toDoubleOrNull() ?: 0.0)
    }

    fun parseMpd(xml: String, base: String? = null): List<MediaRep> {
        val dur = DUR.find(xml)?.groupValues?.get(1)?.let { isoSeconds(it) } ?: 0.0
        val out = ArrayList<MediaRep>()
        for (a in ADAPT.findAll(xml)) {
            val sa = attrs(a.groupValues[1])
            for (r in REP.findAll(a.groupValues[2])) {
                val ra = attrs(r.groupValues[1])
                val body = r.groupValues.getOrNull(3) ?: ""
                var url = BASE.find(body)?.groupValues?.get(1)?.let { unescape(it) } ?: continue
                if (!url.startsWith("http")) url = base?.let { b -> runCatching { java.net.URL(java.net.URL(b), url).toString() }.getOrNull() } ?: continue
                val mime = ra["mimeType"] ?: sa["mimeType"] ?: ""
                val type = sa["contentType"] ?: ""
                val audio = mime.startsWith("audio") || type == "audio" || (ra["width"] == null && ra["height"] == null && MediaPairing.isAudioOnly(url))
                out.add(MediaRep(url, audio, ra["width"]?.toIntOrNull() ?: 0, ra["height"]?.toIntOrNull() ?: 0,
                    ra["bandwidth"]?.toLongOrNull() ?: 0, ra["codecs"] ?: sa["codecs"] ?: "", false, dur))
            }
        }
        return out.distinctBy { it.url }
    }

    /** Instagram "video_versions": [{"width":720,"height":1280,"url":"…"}] (progressive, with audio). */
    fun parseVersions(json: String): List<MediaRep> = runCatching {
        val a = JSONArray(json)
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val u = o.optString("url"); if (!u.startsWith("http")) return@mapNotNull null
            MediaRep(u, false, o.optInt("width"), o.optInt("height"), 0, "", true, 0.0)
        }
    }.getOrDefault(emptyList())

    /** Short codec name for display ("avc1.4d401f" -> "avc1", "vp09.00…" -> "vp9"). */
    fun codecName(c: String): String {
        val l = c.lowercase().substringBefore(',').trim()
        return when {
            l.isEmpty() -> ""
            l.startsWith("avc") -> "avc1"; l.startsWith("vp09") || l == "vp9" -> "vp9"; l.startsWith("av01") || l == "av1" -> "av1"
            l.startsWith("hvc") || l.startsWith("hev") || l == "hevc" -> "hevc"; l.startsWith("mp4a") -> "aac"; l.startsWith("opus") -> "opus"
            else -> l.substringBefore('.')
        }
    }

    /** Renditions belonging to the same post as [url] (shared Meta asset id / video id). */
    fun forUrl(url: String, reps: List<MediaRep>): List<MediaRep> {
        val keys = MediaPairing.assetKeys(url); if (keys.isEmpty()) return emptyList()
        val n = MediaPairing.normalize(url)
        return reps.filter { r -> r.keys.any { it in keys } || MediaPairing.normalize(r.url) == n }
    }
}

/** One choice in the download sheet. [audioUrl] is muxed in after download (split DASH streams). */
data class DlOption(
    val url: String,
    val height: Int,
    val width: Int,
    val bitrate: Long,
    val codec: String,
    val audioUrl: String?,
    val hls: Boolean = false,
    /** Video and audio end up in the file (progressive file, or video muxed with [audioUrl]). */
    val combined: Boolean = true,
    val audioOnly: Boolean = false,
    /** Exact size from the server when known, else -1 (estimated from bitrate × duration). */
    val size: Long = -1,
) {
    val label: String get() = when {
        audioOnly -> "Audio"
        height > 0 -> "${minOf(height, if (width > 0) width else height)}p"
        else -> "Original"
    }
}

/** Builds the download sheet's quality list for the video on screen (pure, unit-tested). */
object OfferBuilder {
    /**
     * [stream]: the resolved source of the chosen element. [reps]: renditions the page described.
     * [elementHeight]/[duration]: from the <video> element. Returns options best first; the first one
     * is the default (highest combined video + audio).
     */
    fun options(stream: ResolvedStream, reps: List<MediaRep>, elementWidth: Int, elementHeight: Int): List<DlOption> {
        if (stream.kind == "hls") return listOf(DlOption(stream.url, elementHeight, elementWidth, 0, "", null, hls = true))
        val mine = MediaReps.forUrl(stream.url, reps)
        val audios = mine.filter { it.audio && !it.progressive }.sortedByDescending { it.bandwidth }
        val bestAudio = stream.audioUrl ?: audios.firstOrNull()?.url?.let { MediaPairing.normalize(it) }
        val opts = ArrayList<DlOption>()
        mine.filter { !it.audio }.forEach { r ->
            val u = MediaPairing.normalize(r.url)
            if (r.progressive) opts.add(DlOption(u, r.height, r.width, r.bandwidth, MediaReps.codecName(r.codecs), null, combined = true))
            else opts.add(DlOption(u, r.height, r.width, r.bandwidth.takeIf { it > 0 } ?: (MediaPairing.bitrateOf(r.url) ?: 0),
                MediaReps.codecName(r.codecs).ifEmpty { MediaPairing.codecOf(r.url) }, bestAudio, combined = bestAudio != null || !MediaPairing.isMetaCdn(u)))
        }
        if (opts.none { it.url == stream.url }) {
            // The file the element plays (always offered, even when the page listed no renditions).
            val known = mine.firstOrNull { MediaPairing.normalize(it.url) == stream.url }
            opts.add(DlOption(stream.url, known?.height ?: elementHeight, known?.width ?: elementWidth,
                MediaPairing.bitrateOf(stream.url) ?: 0, MediaPairing.codecOf(stream.url), bestAudio,
                combined = bestAudio != null || !MediaPairing.isMetaCdn(stream.url)))
        }
        // One row per height: a combined file beats a video-only one, a progressive file (no mux) beats DASH.
        val best = opts.groupBy { it.height.takeIf { h -> h > 0 } ?: -opts.indexOf(it) - 1 }.values.map { same ->
            same.sortedWith(compareByDescending<DlOption> { it.combined }.thenByDescending { it.audioUrl == null }.thenByDescending { it.bitrate }).first()
        }.sortedWith(compareByDescending<DlOption> { it.combined }.thenByDescending { minOf(it.height, if (it.width > 0) it.width else it.height) }.thenByDescending { it.bitrate })
        val out = ArrayList(best)
        if (bestAudio != null) {
            val a = audios.firstOrNull()
            out.add(DlOption(bestAudio, 0, 0, a?.bandwidth ?: (MediaPairing.bitrateOf(bestAudio) ?: 0), MediaReps.codecName(a?.codecs ?: "").ifEmpty { "aac" },
                null, combined = false, audioOnly = true))
        }
        return out
    }
}
