package com.nymbrows.browser.core

import com.nymbrows.browser.browser.MediaMeta
import java.net.HttpURLConnection
import java.net.URL

/** Finds out a media file's size and type without downloading it. */
object MediaProbe {
    fun probe(url: String, ua: String, cookie: String?, referer: String?): MediaMeta {
        head(url, ua, cookie, referer, "HEAD")?.let { if (it.size > 0) return it }
        return head(url, ua, cookie, referer, "GET") ?: MediaMeta(done = true)
    }

    private fun head(url: String, ua: String, cookie: String?, referer: String?, method: String): MediaMeta? = runCatching {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 7000; readTimeout = 7000; instanceFollowRedirects = true
            setRequestProperty("User-Agent", ua)
            cookie?.let { setRequestProperty("Cookie", it) }
            referer?.let { setRequestProperty("Referer", it) }
            if (method == "GET") setRequestProperty("Range", "bytes=0-0")
        }
        try {
            val code = c.responseCode
            if (code !in 200..299) return@runCatching null
            val type = c.contentType?.substringBefore(';')?.trim()
            val size = if (code == 206) c.getHeaderField("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: -1
            else c.getHeaderField("Content-Length")?.toLongOrNull() ?: -1
            MediaMeta(size, type, true)
        } finally { c.disconnect() }
    }.getOrNull()

    private val RES = Regex("(?<![0-9])(2160|1440|1080|720|540|480|360|240|144)[pP](?![a-z])")
    private val WXH = Regex("(?<![0-9])([0-9]{3,4})x([0-9]{3,4})(?![0-9])")

    /** Best-effort quality label for a media URL ("1080p"), or "". */
    fun qualityFromUrl(url: String): String {
        val path = url.substringBefore('?')
        RES.find(path)?.let { return it.groupValues[1] + "p" }
        WXH.find(path)?.let { m -> val h = minOf(m.groupValues[1].toInt(), m.groupValues[2].toInt()); if (h in 100..4320) return "${h}p" }
        return ""
    }

    fun fmtSize(b: Long): String = when {
        b <= 0 -> ""
        b < 1024 -> "$b B"
        b < 1024 * 1024 -> "%.0f KB".format(b / 1024.0)
        b < 1024L * 1024 * 1024 -> "%.1f MB".format(b / 1048576.0)
        else -> "%.2f GB".format(b / 1073741824.0)
    }
}
