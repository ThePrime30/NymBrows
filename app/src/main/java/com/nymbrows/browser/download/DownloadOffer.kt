package com.nymbrows.browser.download

import android.content.Context
import com.nymbrows.browser.NymApp
import com.nymbrows.browser.core.DlOption
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * What the download sheet offers (v1.5.3): ONE video, the one on screen, with its renditions. Built by
 * the browser from the tapped page video, or by the player from what it is playing, and passed between
 * them as JSON.
 */
data class DlOffer(
    val title: String,
    /** Local JPEG of a frame / the poster, or null. */
    val thumb: String?,
    val duration: Double,
    val options: List<DlOption>,
    val page: String?,
    val ua: String?,
    val referer: String?,
    val cookie: String?,
    val site: String = "",
    /** Opened from "Save to Playlist": Private is preselected. */
    val preferPrivate: Boolean = false,
) {
    fun toJson(): String = JSONObject().put("title", title).put("thumb", thumb ?: "").put("duration", duration)
        .put("page", page ?: "").put("ua", ua ?: "").put("referer", referer ?: "").put("cookie", cookie ?: "").put("site", site)
        .put("options", JSONArray().apply {
            options.forEach { o ->
                put(JSONObject().put("url", o.url).put("height", o.height).put("width", o.width).put("bitrate", o.bitrate).put("codec", o.codec)
                    .put("audioUrl", o.audioUrl ?: "").put("hls", o.hls).put("combined", o.combined).put("audioOnly", o.audioOnly).put("size", o.size))
            }
        }).toString()

    companion object {
        fun fromJson(s: String?): DlOffer? = runCatching {
            val o = JSONObject(s ?: return null)
            val a = o.getJSONArray("options")
            DlOffer(o.optString("title"), o.optString("thumb").ifBlank { null }, o.optDouble("duration", 0.0),
                (0 until a.length()).map { i ->
                    val x = a.getJSONObject(i)
                    DlOption(x.getString("url"), x.optInt("height"), x.optInt("width"), x.optLong("bitrate"), x.optString("codec"),
                        x.optString("audioUrl").ifBlank { null }, x.optBoolean("hls"), x.optBoolean("combined", true), x.optBoolean("audioOnly"), x.optLong("size", -1))
                },
                o.optString("page").ifBlank { null }, o.optString("ua").ifBlank { null }, o.optString("referer").ifBlank { null },
                o.optString("cookie").ifBlank { null }, o.optString("site"))
        }.getOrNull()
    }
}

object MediaSave {
    fun safeTitle(s: String): String =
        s.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), " ").replace(Regex("[#@]"), "").replace(Regex("\\s+"), " ").trim().take(80).ifBlank { "video" }

    /**
     * Queues the chosen option. [private] saves into NymBrows' own Playlist storage (behind the Data
     * Vault when it is on); otherwise into the Files location (Download/NymBrows or the picked folder),
     * optionally also listed in the Playlist.
     */
    fun start(ctx: Context, offer: DlOffer, opt: DlOption, title: String, private: Boolean, addToPlaylist: Boolean, folder: String): DlTask {
        val s = NymApp.get(ctx).settings
        val base = safeTitle(title)
        val ext = when {
            opt.audioOnly -> "m4a"
            opt.hls || opt.audioUrl != null -> "mp4"
            else -> opt.url.substringBefore('?').substringAfterLast('.', "mp4").lowercase().takeIf { it in setOf("mp4", "webm", "m4v", "mov", "mkv", "3gp") } ?: "mp4"
        }
        val q = if (opt.audioOnly) "audio" else opt.label.takeIf { opt.height > 0 } ?: ""
        val task = DlTask(
            System.nanoTime(), opt.url, title.ifBlank { base }, "$base.$ext", opt.hls, q, opt.audioUrl, private, folder.ifBlank { "Saved" },
            offer.ua, offer.referer, offer.cookie, offer.page,
            mime = when (ext) { "webm" -> "video/webm"; "m4a" -> "audio/mp4"; else -> "video/mp4" },
            treeUri = if (private) null else s.downloadTreeUri.ifBlank { null },
            alsoPlaylist = !private && addToPlaylist,
        )
        DownloadEngine.enqueue(ctx, task)
        return task
    }

    /** "Download/NymBrows" or a readable form of the picked folder. */
    fun locationLabel(tree: String): String {
        if (tree.isBlank()) return "Download/NymBrows"
        return runCatching {
            val id = android.provider.DocumentsContract.getTreeDocumentId(android.net.Uri.parse(tree))
            val vol = id.substringBefore(':'); val path = id.substringAfter(':', "")
            (if (vol == "primary") "Internal storage" else "SD card") + if (path.isNotEmpty()) "/$path" else ""
        }.getOrDefault("Chosen folder")
    }

    /** Saves a data: URL (JPEG frame) into the cache and returns its path. */
    fun saveThumb(ctx: Context, dataUrl: String): String? = runCatching {
        val b64 = dataUrl.substringAfter("base64,", "").ifEmpty { return null }
        val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
        if (bytes.size < 200) return null
        val dir = File(ctx.cacheDir, "thumbs").apply { mkdirs() }
        dir.listFiles()?.sortedBy { it.lastModified() }?.dropLast(20)?.forEach { it.delete() }
        File(dir, "t${System.nanoTime()}.jpg").apply { writeBytes(bytes) }.path
    }.getOrNull()

    /** Downloads an image URL (poster / og:image) into the cache (call off the main thread). */
    fun fetchThumb(ctx: Context, url: String, ua: String?, referer: String?): String? = runCatching {
        val r = okhttp3.Request.Builder().url(url).header("User-Agent", ua ?: "Mozilla/5.0").apply { referer?.let { header("Referer", it) } }.build()
        com.nymbrows.browser.core.Net.get(ctx).newCall(r).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val bytes = resp.body?.bytes() ?: return null
            if (bytes.size < 200 || bytes.size > 4_000_000) return null
            val dir = File(ctx.cacheDir, "thumbs").apply { mkdirs() }
            File(dir, "p${System.nanoTime()}.jpg").apply { writeBytes(bytes) }.path
        }
    }.getOrNull()
}
