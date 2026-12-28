package com.nymbrows.browser.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.net.URI
import java.nio.ByteBuffer

/** Minimal HLS (m3u8) parser: master playlists (qualities) and media playlists (segments, AES-128 keys, fMP4 map). */
object Hls {
    data class Variant(val url: String, val bandwidth: Long, val width: Int, val height: Int, val codecs: String?, val audioUrl: String?) {
        val label: String get() = when {
            height > 0 -> "${height}p"
            bandwidth > 0 -> "${bandwidth / 1000} kbps"
            else -> "Auto"
        }
    }

    data class Key(val method: String, val uri: String?, val iv: ByteArray?)
    data class Segment(val url: String, val duration: Double, val key: Key?, val seq: Long, val rangeLen: Long = -1, val rangeOff: Long = -1)
    data class Media(val segments: List<Segment>, val mapUrl: String?, val mapRange: Pair<Long, Long>?, val duration: Double, val drm: Boolean, val live: Boolean)

    fun resolve(base: String, ref: String): String = runCatching { URI(base).resolve(ref.trim()).toString() }.getOrDefault(ref)

    fun isMaster(text: String) = text.contains("#EXT-X-STREAM-INF")

    private fun attrs(line: String): Map<String, String> {
        val out = HashMap<String, String>()
        val body = line.substringAfter(':', "")
        val re = Regex("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)")
        re.findAll(body).forEach { m -> out[m.groupValues[1]] = m.groupValues[2].trim('"') }
        return out
    }

    fun parseMaster(text: String, base: String): List<Variant> {
        val lines = text.lines().map { it.trim() }
        val audio = HashMap<String, String>() // group -> uri (DEFAULT preferred)
        lines.filter { it.startsWith("#EXT-X-MEDIA:") }.forEach { l ->
            val a = attrs(l)
            if (a["TYPE"] == "AUDIO" && a["URI"] != null) {
                val g = a["GROUP-ID"] ?: return@forEach
                if (!audio.containsKey(g) || a["DEFAULT"] == "YES") audio[g] = resolve(base, a["URI"]!!)
            }
        }
        val out = ArrayList<Variant>()
        for (i in lines.indices) {
            val l = lines[i]
            if (!l.startsWith("#EXT-X-STREAM-INF")) continue
            val a = attrs(l)
            val uri = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: continue
            val res = a["RESOLUTION"]?.split('x')
            out.add(Variant(resolve(base, uri), a["BANDWIDTH"]?.toLongOrNull() ?: a["AVERAGE-BANDWIDTH"]?.toLongOrNull() ?: 0,
                res?.getOrNull(0)?.toIntOrNull() ?: 0, res?.getOrNull(1)?.toIntOrNull() ?: 0, a["CODECS"], a["AUDIO"]?.let { audio[it] }))
        }
        return out.distinctBy { it.url }.sortedByDescending { if (it.height > 0) it.height.toLong() * 1_000_000_000 + it.bandwidth else it.bandwidth }
    }

    fun parseMedia(text: String, base: String): Media {
        val lines = text.lines().map { it.trim() }
        var seq = 0L
        var key: Key? = null
        var dur = 0.0
        var mapUrl: String? = null
        var mapRange: Pair<Long, Long>? = null
        var drm = false
        var pendingRange: Pair<Long, Long>? = null
        var lastEnd = 0L
        val segs = ArrayList<Segment>()
        for (l in lines) {
            when {
                l.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> seq = l.substringAfter(':').trim().toLongOrNull() ?: 0
                l.startsWith("#EXT-X-KEY:") -> {
                    val a = attrs(l)
                    val m = a["METHOD"] ?: "NONE"
                    val fmt = a["KEYFORMAT"]
                    key = when {
                        m == "NONE" -> null
                        m == "AES-128" && (fmt == null || fmt == "identity") -> Key(m, a["URI"]?.let { resolve(base, it) }, a["IV"]?.let { hex(it) })
                        else -> { drm = true; Key(m, null, null) }
                    }
                }
                l.startsWith("#EXT-X-MAP:") -> {
                    val a = attrs(l)
                    mapUrl = a["URI"]?.let { resolve(base, it) }
                    a["BYTERANGE"]?.let { r -> val p = r.split('@'); mapRange = (p[0].toLong()) to (p.getOrNull(1)?.toLongOrNull() ?: 0L) }
                }
                l.startsWith("#EXTINF:") -> dur = l.substringAfter(':').substringBefore(',').trim().toDoubleOrNull() ?: 0.0
                l.startsWith("#EXT-X-BYTERANGE:") -> {
                    val p = l.substringAfter(':').split('@')
                    val len = p[0].trim().toLong()
                    val off = p.getOrNull(1)?.trim()?.toLongOrNull() ?: lastEnd
                    pendingRange = len to off; lastEnd = off + len
                }
                l.isNotEmpty() && !l.startsWith("#") -> {
                    val r = pendingRange
                    segs.add(Segment(resolve(base, l), dur, key, seq++, r?.first ?: -1, r?.second ?: -1))
                    pendingRange = null; dur = 0.0
                }
            }
        }
        val live = !text.contains("#EXT-X-ENDLIST")
        return Media(segs, mapUrl, mapRange, segs.sumOf { it.duration }, drm, live)
    }

    private fun hex(s: String): ByteArray? = runCatching {
        val h = s.removePrefix("0x").removePrefix("0X").padStart(32, '0')
        ByteArray(16) { i -> h.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }.getOrNull()

    fun ivFor(seq: Long): ByteArray = ByteArray(16).also { b -> var v = seq; for (i in 15 downTo 8) { b[i] = (v and 0xff).toByte(); v = v shr 8 } }
}

/** Re-muxes MPEG-TS / fragmented MP4 files (video and optional separate audio) into one regular MP4. */
object Remux {
    fun toMp4(inputs: List<File>, out: File): Boolean {
        val extractors = ArrayList<MediaExtractor>()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            data class Src(val ex: MediaExtractor, val map: HashMap<Int, Int>)
            val srcs = ArrayList<Src>()
            var haveVideo = false; var haveAudio = false
            for (f in inputs) {
                val ex = MediaExtractor(); extractors.add(ex)
                ex.setDataSource(f.path)
                val map = HashMap<Int, Int>()
                for (t in 0 until ex.trackCount) {
                    val fmt = ex.getTrackFormat(t)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    val isV = mime.startsWith("video/"); val isA = mime.startsWith("audio/")
                    if ((isV && !haveVideo) || (isA && !haveAudio)) {
                        ex.selectTrack(t)
                        map[t] = muxer.addTrack(fmt)
                        if (isV) haveVideo = true else haveAudio = true
                    }
                }
                if (map.isNotEmpty()) srcs.add(Src(ex, map))
            }
            if (srcs.isEmpty() || !haveVideo && !haveAudio) return false
            muxer.start(); started = true
            val buf = ByteBuffer.allocateDirect(8 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            val base = srcs.mapNotNull { s -> s.ex.sampleTime.takeIf { it >= 0 } }.minOrNull() ?: 0L
            val live = srcs.toMutableList()
            while (live.isNotEmpty()) {
                // Interleave by timestamp across inputs.
                val s = live.minByOrNull { it.ex.sampleTime.let { t -> if (t < 0) Long.MAX_VALUE else t } }!!
                val t = s.ex.sampleTime
                if (t < 0) { live.remove(s); continue }
                buf.clear()
                val size = s.ex.readSampleData(buf, 0)
                if (size < 0) { live.remove(s); continue }
                val dst = s.map[s.ex.sampleTrackIndex]
                if (dst != null) {
                    var flags = 0
                    if (s.ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) flags = flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                    info.set(0, size, (t - base).coerceAtLeast(0), flags)
                    muxer.writeSampleData(dst, buf, info)
                }
                if (!s.ex.advance()) live.remove(s)
            }
            muxer.stop()
            return out.length() > 0
        } catch (e: Throwable) {
            return false
        } finally {
            extractors.forEach { runCatching { it.release() } }
            runCatching { if (started) muxer?.release() else muxer?.release() }
        }
    }
}
