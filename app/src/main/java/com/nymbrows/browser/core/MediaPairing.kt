package com.nymbrows.browser.core

/**
 * Pure helpers (unit-tested) for split audio / video streams. Instagram and Facebook serve DASH:
 * a video-only file and an audio-only file per post. They are told apart by the "efg" query
 * parameter (base64 JSON whose vencode_tag ends in "audio" / "video") or by the file name.
 */
object MediaPairing {
    private val AUDIO_EXT = Regex("\\.(mp3|m4a|aac|oga|opus|flac|wav)(\\?|#|$)", RegexOption.IGNORE_CASE)
    private val AUDIO_TAG = Regex("(_|\\b)audio(\\b|_|\")", RegexOption.IGNORE_CASE)
    private val VIDEO_TAG = Regex("(_|\\b)(video|vp9|h264|av1|hevc)(\\b|_|\")", RegexOption.IGNORE_CASE)

    /** Never downloaded or handed to the player as a download: YouTube, DRM services, page-generated URLs. */
    val EXCLUDED = Regex("googlevideo\\.com|youtube\\.com|youtube-nocookie\\.com|youtu\\.be|ytimg\\.com|netflix|nflxvideo|primevideo|disneyplus|hulu|drm", RegexOption.IGNORE_CASE)

    fun isExcluded(url: String?): Boolean =
        url == null || url.startsWith("blob:") || url.startsWith("data:") || EXCLUDED.containsMatchIn(url)

    /** Removes the byte-range parameters a DASH player adds, giving the whole file. */
    fun normalize(u: String): String {
        if (!u.contains("bytestart=") && !u.contains("byteend=")) return u
        var r = u.replace(Regex("[&?](bytestart|byteend)=\\d+"), "")
        if (!r.contains('?') && r.contains('&')) r = r.replaceFirst('&', '?')
        return r
    }

    /** The decoded "efg" tag of a Meta CDN URL ("" when absent). */
    fun efgTag(url: String): String {
        val raw = Regex("[?&]efg=([^&#]+)").find(url)?.groupValues?.get(1) ?: return ""
        val dec = runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
        return runCatching { String(b64(dec), Charsets.UTF_8) }.getOrDefault("")
    }

    /** Minimal base64 / base64url decoder (java.util.Base64 needs API 26). */
    private fun b64(s: String): ByteArray {
        val out = java.io.ByteArrayOutputStream(s.length * 3 / 4)
        var buf = 0; var bits = 0
        for (ch in s) {
            val v = when (ch) {
                in 'A'..'Z' -> ch - 'A'; in 'a'..'z' -> ch - 'a' + 26; in '0'..'9' -> ch - '0' + 52
                '+', '-' -> 62; '/', '_' -> 63; else -> -1
            }
            if (v < 0) continue
            buf = (buf shl 6) or v; bits += 6
            if (bits >= 8) { bits -= 8; out.write((buf shr bits) and 0xff) }
        }
        return out.toByteArray()
    }

    /** True when the URL is an audio-only stream (by extension, Meta's efg tag or the path). */
    fun isAudioOnly(url: String): Boolean {
        if (AUDIO_EXT.containsMatchIn(url)) return true
        val tag = efgTag(url)
        if (tag.isNotEmpty()) {
            val vt = Regex("\"vencode_tag\"\\s*:\\s*\"([^\"]*)\"").find(tag)?.groupValues?.get(1) ?: tag
            if (AUDIO_TAG.containsMatchIn(vt)) return true
            if (VIDEO_TAG.containsMatchIn(vt)) return false
        }
        val path = url.substringBefore('?').lowercase()
        return path.contains("/audio/") || path.contains("_audio") || path.endsWith("audio.mp4")
    }

    /**
     * Chooses the stream pair for the video that is playing: the given URLs when the page reported
     * them, otherwise the newest sniffed video-only file and the newest audio-only file.
     * [sniffed] is in detection order (oldest first). Returns (video, audio) or null.
     */
    fun pick(videoUrl: String?, audioUrl: String?, sniffed: List<String>): Pair<String, String?>? {
        val v = videoUrl?.takeIf { it.startsWith("http") && !isExcluded(it) }?.let { normalize(it) }
        val a = audioUrl?.takeIf { it.startsWith("http") && !isExcluded(it) }?.let { normalize(it) }
        if (v != null) return v to (a ?: sniffed.lastOrNull { isAudioOnly(it) && it != v })
        val lastV = sniffed.lastOrNull { !isAudioOnly(it) && !isExcluded(it) } ?: return null
        return lastV to (a ?: sniffed.lastOrNull { isAudioOnly(it) && !isExcluded(it) })
    }

    // ---- v1.5.3: Meta (Instagram / Facebook / Threads) CDN metadata from the efg tag

    private val META_HOST = Regex("^https?://[^/]*(cdninstagram\\.com|fbcdn\\.net)/", RegexOption.IGNORE_CASE)

    fun isMetaCdn(url: String): Boolean = META_HOST.containsMatchIn(url)

    private fun efgField(url: String, key: String): String? {
        val tag = efgTag(url); if (tag.isEmpty()) return null
        val m = Regex("\"" + key + "\"\\s*:\\s*(\"([^\"]*)\"|(-?[0-9.]+))").find(tag) ?: return null
        return m.groupValues[2].ifEmpty { m.groupValues[3] }.ifEmpty { null }
    }

    /** The asset a Meta DASH / progressive file belongs to (video and audio of one post share it). */
    fun assetId(url: String): String? = efgField(url, "xpv_asset_id")?.takeIf { it != "0" && it != "null" }
        ?: efgField(url, "video_id")?.takeIf { it != "0" && it != "null" }

    /** Ids a URL can be matched by: xpv_asset_id and video_id. */
    fun assetKeys(url: String): Set<String> = listOfNotNull(efgField(url, "xpv_asset_id"), efgField(url, "video_id"))
        .filter { it != "0" && it != "null" }.toSet()

    fun durationOf(url: String): Double? = efgField(url, "duration_s")?.toDoubleOrNull()?.takeIf { it > 0 }
    fun bitrateOf(url: String): Long? = efgField(url, "bitrate")?.toDoubleOrNull()?.toLong()?.takeIf { it > 0 }

    /** Codec named by Meta's vencode_tag ("vp9", "av1", "hevc", "h264"), or "". */
    fun codecOf(url: String): String {
        val t = (efgField(url, "vencode_tag") ?: "").lowercase()
        return when {
            t.isEmpty() -> ""
            "vp9" in t -> "vp9"; "av1" in t -> "av1"; "hevc" in t || "h265" in t -> "hevc"
            "audio" in t -> "aac"
            else -> "h264"
        }
    }

    /** The audio-only file of the same asset as [videoUrl] among [sniffed] (newest first), or null. */
    fun audioForAsset(videoUrl: String, sniffed: List<String>): String? {
        val keys = assetKeys(videoUrl); if (keys.isEmpty()) return null
        return sniffed.lastOrNull { isAudioOnly(it) && !isExcluded(it) && assetKeys(it).any { k -> k in keys } }?.let { normalize(it) }
    }
}
