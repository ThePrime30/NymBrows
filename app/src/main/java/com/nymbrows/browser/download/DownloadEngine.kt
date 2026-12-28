package com.nymbrows.browser.download

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.compose.runtime.mutableStateListOf
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.nymbrows.browser.NymApp
import com.nymbrows.browser.core.Net
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.coroutineContext

enum class DlState { QUEUED, RUNNING, PAUSED, DONE, FAILED, CANCELED }

/** One media download handled by NymBrows' own download manager (direct files and HLS streams). */
data class DlTask(
    val id: Long,
    val url: String,
    val title: String,
    val fileName: String,
    val hls: Boolean,
    val quality: String = "",
    val audioUrl: String? = null,
    val toPlaylist: Boolean = false,
    val folder: String = "Saved",
    val ua: String? = null,
    val referer: String? = null,
    val cookie: String? = null,
    val page: String? = null,
    val state: DlState = DlState.QUEUED,
    val done: Long = 0,
    val total: Long = -1,
    val segDone: Int = 0,
    val segTotal: Int = 0,
    val output: String? = null,
    val mime: String = "video/mp4",
    val error: String? = null,
    val created: Long = System.currentTimeMillis(),
    val speed: Long = 0,
    /** v1.5.3: folder picked with the system folder picker (SAF tree URI); null = Download/NymBrows. */
    val treeUri: String? = null,
    /** v1.5.3: saved to Files and also listed in the Playlist. */
    val alsoPlaylist: Boolean = false,
) {
    val fraction: Float get() = when {
        segTotal > 0 -> segDone.toFloat() / segTotal
        total > 0 -> (done.toFloat() / total).coerceIn(0f, 1f)
        else -> -1f
    }
    val active get() = state == DlState.QUEUED || state == DlState.RUNNING

    fun toJson(): JSONObject = JSONObject().put("id", id).put("url", url).put("title", title).put("fileName", fileName).put("hls", hls)
        .put("quality", quality).put("audioUrl", audioUrl ?: "").put("toPlaylist", toPlaylist).put("folder", folder)
        .put("ua", ua ?: "").put("referer", referer ?: "").put("cookie", cookie ?: "").put("page", page ?: "")
        .put("state", state.name).put("done", done).put("total", total).put("segDone", segDone).put("segTotal", segTotal)
        .put("output", output ?: "").put("mime", mime).put("error", error ?: "").put("created", created)
        .put("treeUri", treeUri ?: "").put("alsoPlaylist", alsoPlaylist)

    companion object {
        fun fromJson(o: JSONObject) = DlTask(
            o.getLong("id"), o.getString("url"), o.optString("title"), o.optString("fileName"), o.optBoolean("hls"),
            o.optString("quality"), o.optString("audioUrl").ifBlank { null }, o.optBoolean("toPlaylist"), o.optString("folder", "Saved"),
            o.optString("ua").ifBlank { null }, o.optString("referer").ifBlank { null }, o.optString("cookie").ifBlank { null }, o.optString("page").ifBlank { null },
            runCatching { DlState.valueOf(o.optString("state")) }.getOrDefault(DlState.FAILED).let { if (it == DlState.RUNNING || it == DlState.QUEUED) DlState.PAUSED else it },
            o.optLong("done"), o.optLong("total", -1), o.optInt("segDone"), o.optInt("segTotal"),
            o.optString("output").ifBlank { null }, o.optString("mime", "video/mp4"), o.optString("error").ifBlank { null }, o.optLong("created"),
            treeUri = o.optString("treeUri").ifBlank { null }, alsoPlaylist = o.optBoolean("alsoPlaylist"),
        )
    }
}

/**
 * NymBrows download manager for media: resumable direct downloads (HTTP Range) and HLS streams
 * (parallel segments, AES-128 decryption, merged and remuxed to MP4). Runs inside [DownloadService]
 * so downloads continue in the background with a progress notification.
 */
object DownloadEngine {
    val tasks = mutableStateListOf<DlTask>()
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = HashMap<Long, Job>()
    private val main = Handler(Looper.getMainLooper())
    private val file by lazy { File(app.filesDir, "media_downloads.json") }
    private val maxConcurrent = 2
    var onChange: (() -> Unit)? = null

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        runCatching {
            if (file.exists()) {
                val a = JSONArray(file.readText())
                for (i in 0 until a.length()) runCatching { tasks.add(DlTask.fromJson(a.getJSONObject(i))) }
            }
        }
    }

    val activeCount: Int get() = tasks.count { it.active }

    private fun save() {
        val snap = tasks.toList()
        scope.launch {
            synchronized(this@DownloadEngine) {
                runCatching {
                    val a = JSONArray(); snap.forEach { a.put(it.toJson()) }
                    val tmp = File(file.parentFile, file.name + ".tmp"); tmp.writeText(a.toString()); tmp.renameTo(file)
                }
            }
        }
    }

    private fun update(id: Long, persist: Boolean = false, f: (DlTask) -> DlTask) {
        main.post {
            val i = tasks.indexOfFirst { it.id == id }
            if (i >= 0) { tasks[i] = f(tasks[i]); if (persist) save(); onChange?.invoke() }
        }
    }

    fun get(id: Long) = tasks.firstOrNull { it.id == id }

    fun enqueue(ctx: Context, t: DlTask) {
        init(ctx)
        tasks.add(0, t.copy(state = DlState.QUEUED))
        save()
        ensureService(ctx)
        schedule()
    }

    fun pause(id: Long) {
        jobs.remove(id)?.cancel()
        update(id, true) { if (it.active) it.copy(state = DlState.PAUSED, speed = 0) else it }
        main.post { schedule() }
    }

    fun resume(ctx: Context, id: Long) {
        update(id, true) { it.copy(state = DlState.QUEUED, error = null) }
        ensureService(ctx)
        main.post { schedule() }
    }

    fun cancel(id: Long) {
        jobs.remove(id)?.cancel()
        update(id, true) { it.copy(state = DlState.CANCELED, speed = 0) }
        scope.launch { workDir(id).deleteRecursively() }
        main.post { schedule() }
    }

    fun delete(id: Long, deleteFile: Boolean) {
        jobs.remove(id)?.cancel()
        val t = get(id)
        main.post {
            tasks.removeAll { it.id == id }; save(); onChange?.invoke(); schedule()
        }
        scope.launch {
            workDir(id).deleteRecursively()
            if (deleteFile && t?.output != null && !t.toPlaylist) runCatching {
                val o = t.output
                if (o.startsWith("content:")) app.contentResolver.delete(Uri.parse(o), null, null) else File(o).delete()
            }
        }
    }

    private fun ensureService(ctx: Context) {
        runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, DownloadService::class.java)) }
    }

    /** Starts queued tasks up to the concurrency limit. Main thread. */
    fun schedule() {
        val running = jobs.keys.size
        if (running >= maxConcurrent) return
        tasks.filter { it.state == DlState.QUEUED && !jobs.containsKey(it.id) }.reversed().take(maxConcurrent - running).forEach { t ->
            jobs[t.id] = scope.launch {
                update(t.id) { it.copy(state = DlState.RUNNING, error = null) }
                try {
                    if (t.hls) runHls(t) else runFile(t)
                } catch (e: Throwable) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    update(t.id, true) { it.copy(state = DlState.FAILED, error = e.message ?: e.javaClass.simpleName, speed = 0) }
                } finally {
                    main.post { if (jobs[t.id]?.isActive != true) jobs.remove(t.id); schedule(); onChange?.invoke() }
                }
            }
        }
    }

    private fun workDir(id: Long) = File(app.getExternalFilesDir(null) ?: app.filesDir, "dl/$id").apply { mkdirs() }

    private fun req(t: DlTask, url: String): Request.Builder {
        val b = Request.Builder().url(url)
        b.header("User-Agent", t.ua ?: "Mozilla/5.0 (Linux; Android) NymBrows")
        t.referer?.let { b.header("Referer", it) }
        t.cookie?.let { b.header("Cookie", it) }
        return b
    }

    private const val BUF = 256 * 1024
    private const val MIN_PART = 1L shl 20 // parts of at least 1 MB
    @Volatile private var dlBase: okhttp3.OkHttpClient? = null
    @Volatile private var dlClient: okhttp3.OkHttpClient? = null

    /** One shared client for all media downloads: HTTP/2 + a pooled set of keep-alive connections. */
    private fun http(): okhttp3.OkHttpClient {
        val base = Net.get(app)
        dlClient?.let { if (dlBase === base) return it }
        return synchronized(this) {
            dlClient?.takeIf { dlBase === base } ?: base.newBuilder()
                .readTimeout(40, java.util.concurrent.TimeUnit.SECONDS)
                .connectionPool(okhttp3.ConnectionPool(24, 5, java.util.concurrent.TimeUnit.MINUTES))
                .protocols(listOf(okhttp3.Protocol.HTTP_2, okhttp3.Protocol.HTTP_1_1))
                .cache(null)
                .build().also { dlClient = it; dlBase = base }
        }
    }

    // ------------------------------------------------------------------ direct file

    private suspend fun runFile(t: DlTask) {
        val dir = workDir(t.id)
        val part = File(dir, "data.part")
        val state = File(dir, "segs.json")
        val legacy = part.exists() && part.length() > 0 && !state.exists()
        if (legacy) singleConnection(t, part) // a v1.5.2 partial file: continue it as it was
        else {
            val total = if (state.exists()) -2L else probeRanges(t)
            if (total == -1L) singleConnection(t, part)
            else if (!segmented(t, part, state, total)) singleConnection(t, part, fresh = true)
        }
        // Split streams (Instagram / Facebook DASH): fetch the audio-only file and mux both into one MP4.
        val audioUrl = t.audioUrl?.takeIf { it.startsWith("http") && it != t.url }
        if (audioUrl != null) {
            val aPart = File(dir, "audio.part")
            update(t.id) { it.copy(error = "Downloading audio…") }
            var aHave = if (aPart.exists()) aPart.length() else 0L
            val arb = req(t, audioUrl)
            if (aHave > 0) arb.header("Range", "bytes=$aHave-")
            val audioOk = runCatching {
                http().newCall(arb.build()).execute().use { r ->
                    if (r.code == 416 && aHave > 0) return@use
                    if (!r.isSuccessful) throw Exception("Audio HTTP ${r.code}")
                    val append = r.code == 206 && aHave > 0
                    if (!append) aHave = 0
                    FileOutputStream(aPart, append).use { out -> r.body!!.byteStream().copyTo(out, BUF) }
                }
                true
            }.getOrElse { e -> if (e is kotlinx.coroutines.CancellationException) throw e; false }
            coroutineContext.ensureActive()
            if (audioOk && aPart.length() > 0) {
                update(t.id) { it.copy(error = "Merging…") }
                val vIn = File(dir, "video.mp4"); part.renameTo(vIn)
                val aIn = File(dir, "audio.mp4"); aPart.renameTo(aIn)
                val mp4 = File(dir, "merged.mp4")
                val cur = get(t.id) ?: t
                val base = cur.fileName.substringBeforeLast('.')
                if (Remux.toMp4(listOf(vIn, aIn), mp4)) {
                    finish(cur.copy(mime = "video/mp4"), mp4, "$base.mp4")
                } else {
                    // Could not mux (unsupported codec): keep the video file rather than nothing.
                    mp4.delete(); finish(cur, vIn, cur.fileName)
                }
                return
            }
        }
        val cur = get(t.id) ?: t
        finish(cur, part, cur.fileName)
    }

    /** Total size when the server serves byte ranges (206 with a Content-Range total), else -1. */
    private fun probeRanges(t: DlTask): Long = runCatching {
        http().newCall(req(t, t.url).header("Range", "bytes=0-0").build()).execute().use { r ->
            if (r.code != 206) return@use -1L
            r.header("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull()?.takeIf { it > 0 } ?: -1L
        }
    }.getOrDefault(-1L)

    private class Seg(val start: Long, val end: Long, @Volatile var done: Long) { val left get() = end - start + 1 - done }
    private class ParallelRefused(code: Int) : Exception("HTTP $code")

    /**
     * Multi-connection download (v1.5.3): the file is split by HTTP Range into up to
     * Settings.fileConnections parts that download in parallel straight into one pre-sized file
     * (positional FileChannel writes, 256 KB buffers). Progress of every part is kept in segs.json, so
     * pause / resume continue each part. Returns false when the server refuses parallel requests
     * (429 / 403 / no 206): the caller then downloads with a single connection.
     */
    private suspend fun segmented(t: DlTask, part: File, state: File, probed: Long): Boolean {
        val segs = ArrayList<Seg>()
        var total = probed
        if (probed == -2L) runCatching {
            val o = JSONObject(state.readText()); total = o.getLong("total")
            val a = o.getJSONArray("segs")
            for (i in 0 until a.length()) a.getJSONArray(i).let { segs.add(Seg(it.getLong(0), it.getLong(1), it.getLong(2))) }
        }
        if (total <= 0 || segs.isEmpty()) {
            total = if (total > 0) total else probeRanges(t)
            if (total <= 0) return false
            val conns = NymApp.get(app).settings.fileConnections.coerceIn(1, 16)
            val n = (total / MIN_PART).coerceIn(1, conns.toLong()).toInt()
            val size = total / n
            segs.clear()
            for (i in 0 until n) segs.add(Seg(i * size, if (i == n - 1) total - 1 else (i + 1) * size - 1, 0))
            part.delete()
        }
        val raf = java.io.RandomAccessFile(part, "rw")
        if (raf.length() != total) raf.setLength(total)
        val ch = raf.channel
        val have = AtomicLong(segs.sumOf { it.done })
        fun save() = runCatching {
            val a = JSONArray(); segs.forEach { s -> a.put(JSONArray().put(s.start).put(s.end).put(s.done)) }
            val tmp = File(state.parentFile, "segs.tmp"); tmp.writeText(JSONObject().put("total", total).put("segs", a).toString()); tmp.renameTo(state)
        }
        save()
        val mime0 = AtomicLong(0)
        var refused = false
        try {
            kotlinx.coroutines.coroutineScope {
                val ticker = launch {
                    var lastT = System.currentTimeMillis(); var lastB = have.get(); var saved = lastT
                    while (isActive) {
                        kotlinx.coroutines.delay(250)
                        val now = System.currentTimeMillis(); val b = have.get()
                        val sp = (b - lastB) * 1000 / (now - lastT).coerceAtLeast(1)
                        lastT = now; lastB = b
                        update(t.id) { it.copy(total = total, done = b, speed = sp) }
                        if (now - saved > 2000) { saved = now; save() }
                    }
                }
                segs.filter { it.left > 0 }.map { s ->
                    async(Dispatchers.IO) {
                        var attempt = 0
                        while (s.left > 0) {
                            coroutineContext.ensureActive()
                            try {
                                val from = s.start + s.done
                                http().newCall(req(t, t.url).header("Range", "bytes=$from-${s.end}").build()).execute().use { r ->
                                    if (r.code == 429 || r.code == 403 || r.code == 200) throw ParallelRefused(r.code)
                                    if (r.code != 206) throw Exception("HTTP ${r.code}")
                                    if (mime0.compareAndSet(0, 1)) r.body?.contentType()?.let { ct ->
                                        val m = "${ct.type}/${ct.subtype}"
                                        if (m.startsWith("video") || m.startsWith("audio")) update(t.id) { it.copy(mime = m) }
                                    }
                                    val src = r.body!!.byteStream()
                                    val buf = ByteArray(BUF)
                                    var pos = from
                                    while (s.left > 0) {
                                        coroutineContext.ensureActive()
                                        val want = minOf(buf.size.toLong(), s.left).toInt()
                                        val n = src.read(buf, 0, want); if (n < 0) break
                                        val bb = java.nio.ByteBuffer.wrap(buf, 0, n)
                                        while (bb.hasRemaining()) pos += ch.write(bb, pos)
                                        s.done += n; have.addAndGet(n.toLong())
                                    }
                                }
                                if (s.left > 0 && ++attempt >= 5) throw Exception("Connection closed early")
                            } catch (e: ParallelRefused) { throw e
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e
                            } catch (e: Exception) {
                                if (++attempt >= 5) throw e
                                kotlinx.coroutines.delay(700L * attempt)
                            }
                        }
                    }
                }.awaitAll()
                ticker.cancel()
            }
        } catch (e: ParallelRefused) {
            refused = true
        } finally {
            if (!refused) save()
            runCatching { ch.force(false) }; runCatching { ch.close() }; runCatching { raf.close() }
        }
        if (refused) { state.delete(); part.delete(); return false }
        update(t.id) { it.copy(total = total, done = total) }
        state.delete()
        return true
    }

    /** One connection; resumes with a Range request when the server allows it. */
    private suspend fun singleConnection(t: DlTask, part: File, fresh: Boolean = false) {
        if (fresh) part.delete()
        var have = if (part.exists()) part.length() else 0L
        val rb = req(t, t.url)
        if (have > 0) rb.header("Range", "bytes=$have-")
        http().newCall(rb.build()).execute().use { r ->
            if (r.code == 416 && have > 0) return
            if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
            val body = r.body ?: throw Exception("Empty response")
            val append = r.code == 206 && have > 0
            if (!append) have = 0
            val len = body.contentLength()
            val total = if (len > 0) len + have else -1
            val mime = body.contentType()?.let { "${it.type}/${it.subtype}" }
            update(t.id) { it.copy(total = total, done = have, mime = mime?.takeIf { m -> m.startsWith("video") || m.startsWith("audio") } ?: it.mime) }
            FileOutputStream(part, append).use { out ->
                val input = body.byteStream()
                val buf = ByteArray(BUF)
                var done = have
                var lastT = System.currentTimeMillis(); var lastB = done
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    val now = System.currentTimeMillis()
                    if (now - lastT >= 250) {
                        val sp = (done - lastB) * 1000 / (now - lastT)
                        val d = done
                        update(t.id) { it.copy(done = d, speed = sp) }
                        lastT = now; lastB = done
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ HLS

    private fun fetchText(t: DlTask, url: String): String =
        http().newCall(req(t, url).build()).execute().use { r -> if (!r.isSuccessful) throw Exception("Playlist HTTP ${r.code}"); r.body?.string() ?: "" }

    private suspend fun runHls(t: DlTask) {
        var url = t.url
        var audio = t.audioUrl
        var text = fetchText(t, url)
        if (Hls.isMaster(text)) {
            val v = Hls.parseMaster(text, url).firstOrNull() ?: throw Exception("No playable stream")
            url = v.url; if (audio == null) audio = v.audioUrl
            text = fetchText(t, url)
        }
        val video = Hls.parseMedia(text, url)
        if (video.drm) throw Exception("This stream is DRM-protected and can't be downloaded")
        if (video.segments.isEmpty()) throw Exception("Empty stream")
        if (video.live) throw Exception("Live streams can't be downloaded")
        val audioMedia = audio?.let { a -> Hls.parseMedia(fetchText(t, a), a).takeIf { !it.drm && it.segments.isNotEmpty() } }
        val dir = workDir(t.id)
        val totalSegs = video.segments.size + (audioMedia?.segments?.size ?: 0)
        update(t.id) { it.copy(segTotal = totalSegs) }
        val doneSegs = java.util.concurrent.atomic.AtomicInteger(0)
        val bytes = AtomicLong(0)
        val vDir = File(dir, "v").apply { mkdirs() }
        val aDir = File(dir, "a").apply { mkdirs() }
        val par = NymApp.get(app).settings.hlsParallel.coerceIn(1, 16)
        var lastT = System.currentTimeMillis(); var lastB = 0L
        val tick = {
            val now = System.currentTimeMillis()
            if (now - lastT >= 250) {
                val b = bytes.get(); val sp = (b - lastB) * 1000 / (now - lastT).coerceAtLeast(1)
                lastT = now; lastB = b
                val sd = doneSegs.get()
                // Size estimate from the average segment size so far.
                val est = if (sd > 0) b * totalSegs / sd else -1
                update(t.id) { it.copy(segDone = sd, done = b, total = est, speed = sp) }
            }
        }
        suspend fun grab(m: Hls.Media, into: File) {
            val keys = HashMap<String, ByteArray>()
            m.segments.forEachIndexed { i, s -> val f = File(into, "%05d.seg".format(i)); if (f.exists() && f.length() > 0) { doneSegs.incrementAndGet(); bytes.addAndGet(f.length()) } }
            val sem = Semaphore(par)
            kotlinx.coroutines.coroutineScope {
                m.segments.mapIndexed { i, s ->
                    async {
                        val f = File(into, "%05d.seg".format(i))
                        if (f.exists() && f.length() > 0) return@async
                        sem.withPermit {
                            coroutineContext.ensureActive()
                            var attempt = 0
                            while (true) {
                                try {
                                    val rb = req(t, s.url)
                                    if (s.rangeLen > 0) rb.header("Range", "bytes=${s.rangeOff}-${s.rangeOff + s.rangeLen - 1}")
                                    var data = http().newCall(rb.build()).execute().use { r -> if (!r.isSuccessful) throw Exception("Segment HTTP ${r.code}"); r.body!!.bytes() }
                                    val k = s.key
                                    if (k != null && k.method == "AES-128" && k.uri != null) {
                                        val keyBytes = synchronized(keys) { keys[k.uri] } ?: http().newCall(req(t, k.uri).build()).execute().use { r ->
                                            if (!r.isSuccessful) throw Exception("Key HTTP ${r.code}"); r.body!!.bytes() }.also { kb -> synchronized(keys) { keys[k.uri] = kb } }
                                        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
                                        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(k.iv ?: Hls.ivFor(s.seq)))
                                        data = c.doFinal(data)
                                    }
                                    val tmp = File(into, "%05d.tmp".format(i))
                                    tmp.writeBytes(data); tmp.renameTo(f)
                                    bytes.addAndGet(data.size.toLong()); doneSegs.incrementAndGet(); tick()
                                    break
                                } catch (e: Exception) {
                                    if (e is kotlinx.coroutines.CancellationException) throw e
                                    if (++attempt >= 4) throw e
                                    kotlinx.coroutines.delay(800L * attempt)
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
        }
        grab(video, vDir)
        if (audioMedia != null) grab(audioMedia, aDir)
        update(t.id) { it.copy(segDone = totalSegs, error = "Merging…") }
        val fmp4 = video.mapUrl != null
        fun concat(m: Hls.Media, d: File, out: File) {
            FileOutputStream(out).use { o ->
                m.mapUrl?.let { mu ->
                    val rb = req(t, mu); m.mapRange?.let { (len, off) -> rb.header("Range", "bytes=$off-${off + len - 1}") }
                    http().newCall(rb.build()).execute().use { r -> if (!r.isSuccessful) throw Exception("Init HTTP ${r.code}"); o.write(r.body!!.bytes()) }
                }
                m.segments.indices.forEach { i -> File(d, "%05d.seg".format(i)).inputStream().use { it.copyTo(o, 256 * 1024) } }
            }
        }
        val vOut = File(dir, if (fmp4) "video.m4s" else "video.ts")
        concat(video, vDir, vOut)
        val inputs = arrayListOf(vOut)
        if (audioMedia != null) { val aOut = File(dir, if (audioMedia.mapUrl != null) "audio.m4s" else "audio.ts"); concat(audioMedia, aDir, aOut); inputs.add(aOut) }
        val mp4 = File(dir, "video.mp4")
        val base = t.fileName.substringBeforeLast('.')
        val (result, name) = if (Remux.toMp4(inputs, mp4)) mp4 to "$base.mp4"
            else { mp4.delete(); if (fmp4) vOut to "$base.mp4" else vOut to "$base.ts" }
        vDir.deleteRecursively(); aDir.deleteRecursively()
        val cur = get(t.id) ?: t
        finish(cur.copy(mime = if (name.endsWith(".ts")) "video/mp2t" else "video/mp4"), result, name)
    }

    // ------------------------------------------------------------------ finish

    private fun finish(t: DlTask, src: File, name0: String) {
        val name = safeName(name0)
        val out: String
        if (t.toPlaylist) {
            val dir = File(app.getExternalFilesDir(null) ?: app.filesDir, "Playlist/${safeName(t.folder)}").apply { mkdirs() }
            var dst = File(dir, name); var n = 1
            while (dst.exists()) dst = File(dir, name.substringBeforeLast('.') + " ($n)." + name.substringAfterLast('.', "mp4")).also { n++ }
            if (!src.renameTo(dst)) { src.copyTo(dst, true); src.delete() }
            out = dst.path
            main.post { PlaylistStore.get(app).add(PlaylistEntry(System.nanoTime(), t.title.ifBlank { name }, dst.path, t.folder, t.page ?: t.url, System.currentTimeMillis())) }
        } else {
            out = t.treeUri?.let { tree -> runCatching { exportToTree(src, name, t.mime, tree) }.getOrNull() } ?: exportToDownloads(src, name, t.mime)
            src.delete()
            if (t.alsoPlaylist) main.post {
                PlaylistStore.get(app).add(PlaylistEntry(System.nanoTime(), t.title.ifBlank { name }, out, t.folder, t.page ?: t.url, System.currentTimeMillis()))
            }
        }
        workDir(t.id).deleteRecursively()
        update(t.id, true) { it.copy(state = DlState.DONE, output = out, fileName = name, error = null, speed = 0, done = if (out.startsWith("content:")) it.done.coerceAtLeast(it.total) else File(out).takeIf { f -> f.exists() }?.length() ?: it.done) }
    }

    private fun safeName(n: String) = n.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "_").trim().take(120).ifBlank { "video.mp4" }

    /** Writes into a folder the user picked with the system folder picker. */
    private fun exportToTree(src: File, name: String, mime: String, tree: String): String {
        val t = Uri.parse(tree)
        val parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(t, android.provider.DocumentsContract.getTreeDocumentId(t))
        val doc = android.provider.DocumentsContract.createDocument(app.contentResolver, parent, mime, name) ?: throw Exception("Can't create the file in the chosen folder")
        app.contentResolver.openOutputStream(doc)!!.use { o -> src.inputStream().use { it.copyTo(o, BUF) } }
        return doc.toString()
    }

    private fun exportToDownloads(src: File, name: String, mime: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/NymBrows")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val r = app.contentResolver
            val uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: throw Exception("Can't create file in Downloads")
            r.openOutputStream(uri)!!.use { o -> src.inputStream().use { it.copyTo(o, 256 * 1024) } }
            cv.clear(); cv.put(MediaStore.Downloads.IS_PENDING, 0); r.update(uri, cv, null, null)
            return uri.toString()
        }
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "NymBrows").apply { mkdirs() }
        var dst = File(dir, name); var n = 1
        while (dst.exists()) dst = File(dir, name.substringBeforeLast('.') + " ($n)." + name.substringAfterLast('.', "mp4")).also { n++ }
        src.copyTo(dst, true)
        return dst.path
    }

    /** A Uri other apps (and the player) can read for a finished task. */
    fun uriFor(ctx: Context, t: DlTask): Uri? {
        val o = t.output ?: return null
        if (o.startsWith("content:")) return Uri.parse(o)
        val f = File(o); if (!f.exists()) return null
        return runCatching { FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f) }.getOrNull() ?: Uri.fromFile(f)
    }

    fun mimeOf(name: String, fallback: String) =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: fallback
}
