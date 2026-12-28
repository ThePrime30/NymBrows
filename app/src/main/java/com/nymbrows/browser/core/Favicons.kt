package com.nymbrows.browser.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.nymbrows.browser.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Site logos for the home page.
 *
 * Order of preference for a host:
 *  1. a logo bundled in the APK (the 8 default shortcuts — instant and offline),
 *  2. an icon cached on disk (a high-res icon fetched earlier, or a big-enough favicon captured by the WebView),
 *  3. a one-time network fetch (Google s2 favicon service at 128px, then the site's apple-touch-icon),
 *     written to disk; failures are remembered for the session so nothing is re-fetched on recomposition.
 * Callers fall back to a letter circle while nothing is available.
 */
object Favicons {
    private lateinit var dir: File
    private lateinit var appCtx: Context
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val netLimit = Semaphore(3)

    /** Loaded icons, observable from Compose. A key present with null = looked up, nothing available. */
    private val icons = mutableStateMapOf<String, ImageBitmap?>()
    private val inFlight = java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val diskSize = ConcurrentHashMap<String, Int>()

    private const val MIN_CAPTURED = 48 // WebView favicons smaller than this look blurry in a 52dp tile
    private const val GOOD_SIZE = 96

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        dir = File(appCtx.cacheDir, "favicons").apply { mkdirs() }
    }

    /** Canonical host used as the cache key: m.youtube.com -> youtube.com, en.m.wikipedia.org -> en.wikipedia.org. */
    fun key(url: String?): String? {
        var h = UrlUtil.host(url)?.lowercase() ?: return null
        for (p in listOf("www.", "m.", "mobile.", "touch.")) if (h.startsWith(p) && h.count { it == '.' } >= 2) h = h.removePrefix(p)
        h = h.replace(".m.", ".")
        return h.ifBlank { null }
    }

    /** A readable label for letter fallbacks: "youtube.com" -> "youtube". */
    fun label(url: String?, fallback: String): String = key(url)?.let { k ->
        val parts = k.split('.')
        if (parts.size >= 2) parts[parts.size - 2] else k
    } ?: fallback

    private fun bundled(k: String): Int? = when {
        k == "news.google.com" -> R.drawable.logo_gnews
        k == "maps.google.com" -> R.drawable.logo_gmaps
        k == "google.com" || k.matches(Regex("google\\.[a-z.]+")) -> R.drawable.logo_google
        k == "youtube.com" || k == "youtu.be" || k == "music.youtube.com" -> R.drawable.logo_youtube
        k == "wikipedia.org" || k.endsWith(".wikipedia.org") -> R.drawable.logo_wikipedia
        k == "reddit.com" || k.endsWith(".reddit.com") -> R.drawable.logo_reddit
        k == "github.com" -> R.drawable.logo_github
        k == "x.com" || k == "twitter.com" -> R.drawable.logo_x
        else -> null
    }

    private fun file(k: String) = File(dir, k.replace(Regex("[^a-z0-9._-]"), "_") + ".png")

    /** The loaded icon for a cache key, or null. Reading it from Compose subscribes to the load finishing. */
    fun peek(k: String?): ImageBitmap? = k?.let { icons[it] }

    /** Starts a one-time background load for [url] unless it is already loaded or loading. Call from a LaunchedEffect. */
    fun request(url: String?, allowNetwork: Boolean = true) {
        val k = key(url) ?: return
        if (icons.containsKey(k)) return
        if (!::dir.isInitialized || !inFlight.add(k)) return
        io.launch {
            try {
                var bmp: Bitmap? = bundled(k)?.let { BitmapFactory.decodeResource(appCtx.resources, it) }
                if (bmp == null) {
                    val f = file(k)
                    if (f.exists()) bmp = BitmapFactory.decodeFile(f.path)?.also { diskSize[k] = it.width }
                    if ((bmp == null || bmp.width < GOOD_SIZE) && allowNetwork) {
                        val net = netLimit.withPermit { fetch(k) }
                        if (net != null && net.width > (bmp?.width ?: 0)) { bmp = net; save(k, net) }
                    }
                }
                val img = bmp?.asImageBitmap()
                launchMain { icons[k] = img }
            } finally { inFlight.remove(k) }
        }
    }

    /** Called with the favicon the WebView received for a page; kept if it's big enough and better than what's cached. */
    fun storeCaptured(url: String?, icon: Bitmap) {
        val k = key(url) ?: return
        if (!::dir.isInitialized || bundled(k) != null || icon.width < MIN_CAPTURED) return
        val copy = runCatching { icon.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return
        io.launch {
            val cur = diskSize[k] ?: file(k).takeIf { it.exists() }?.let { f ->
                BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(f.path, it) }.outWidth
            } ?: 0
            if (copy.width > cur) {
                save(k, copy)
                launchMain { icons[k] = copy.asImageBitmap() }
            }
        }
    }

    private fun save(k: String, b: Bitmap) {
        runCatching {
            val f = file(k); val tmp = File(dir, f.name + ".tmp")
            FileOutputStream(tmp).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            tmp.renameTo(f); diskSize[k] = b.width
        }
    }

    private fun fetch(k: String): Bitmap? {
        val s2 = download("https://www.google.com/s2/favicons?domain=$k&sz=128")
        if (s2 != null && s2.width >= GOOD_SIZE) return s2
        val touch = download("https://$k/apple-touch-icon.png")
        return listOfNotNull(s2, touch).maxByOrNull { it.width }?.takeIf { it.width >= 24 }
    }

    private fun download(u: String): Bitmap? = runCatching {
        var url = URL(u)
        var conn: HttpURLConnection
        var hops = 0
        while (true) {
            conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000; readTimeout = 8000; instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) NymBrows")
            }
            val code = conn.responseCode
            if (code in 300..399 && hops++ < 4) {
                val loc = conn.getHeaderField("Location") ?: return@runCatching null
                conn.disconnect(); url = URL(url, loc); continue
            }
            if (code != 200) { conn.disconnect(); return@runCatching null }
            break
        }
        val type = conn.contentType ?: ""
        if (type.isNotEmpty() && !type.startsWith("image")) { conn.disconnect(); return@runCatching null }
        val bytes = conn.inputStream.use { it.readBytes() }
        conn.disconnect()
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private fun launchMain(block: () -> Unit) { mainHandler.post(block) }
}
