package com.nymbrows.browser.core

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Bookmark(val id: Long, val title: String, val url: String, val folder: String = "", val created: Long = System.currentTimeMillis())
data class HistoryEntry(val id: Long, val title: String, val url: String, val time: Long)
data class SpeedDial(val id: Long, val title: String, val url: String)
data class DownloadRecord(val id: Long, val dmId: Long, val fileName: String, val url: String, val mime: String, val time: Long)

/** Tiny JSON-file backed list store. Writes happen off the main thread. */
abstract class JsonListStore<T>(context: Context, fileName: String) {
    private val file = File(context.filesDir, fileName)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val items: SnapshotStateList<T> = mutableStateListOf()

    abstract fun toJson(t: T): JSONObject
    abstract fun fromJson(o: JSONObject): T

    protected fun load() {
        runCatching {
            if (file.exists()) {
                val arr = JSONArray(file.readText())
                val list = ArrayList<T>(arr.length())
                for (i in 0 until arr.length()) runCatching { list.add(fromJson(arr.getJSONObject(i))) }
                items.addAll(list)
            }
        }
    }

    fun save() {
        val snapshot = items.toList()
        io.launch {
            synchronized(file) {
                runCatching {
                    val arr = JSONArray()
                    snapshot.forEach { arr.put(toJson(it)) }
                    val tmp = File(file.parentFile, file.name + ".tmp")
                    tmp.writeText(arr.toString())
                    tmp.renameTo(file)
                }
            }
        }
    }

    fun clear() { items.clear(); save() }
}

class BookmarkStore(ctx: Context) : JsonListStore<Bookmark>(ctx, "bookmarks.json") {
    init { load() }
    override fun toJson(t: Bookmark) = JSONObject().put("id", t.id).put("title", t.title).put("url", t.url).put("folder", t.folder).put("created", t.created)
    override fun fromJson(o: JSONObject) = Bookmark(o.getLong("id"), o.optString("title"), o.getString("url"), o.optString("folder"), o.optLong("created"))
    fun isBookmarked(url: String?) = url != null && items.any { it.url == url }
    fun toggle(title: String, url: String) {
        val existing = items.firstOrNull { it.url == url }
        if (existing != null) items.remove(existing) else items.add(0, Bookmark(System.nanoTime(), title.ifBlank { url }, url))
        save()
    }
    fun update(b: Bookmark) {
        val i = items.indexOfFirst { it.id == b.id }
        if (i >= 0) { items[i] = b; save() }
    }
    fun remove(b: Bookmark) { items.remove(b); save() }
    val folders: List<String> get() = items.map { it.folder }.filter { it.isNotBlank() }.distinct().sorted()
}

class HistoryStore(ctx: Context) : JsonListStore<HistoryEntry>(ctx, "history.json") {
    init { load() }
    override fun toJson(t: HistoryEntry) = JSONObject().put("id", t.id).put("title", t.title).put("url", t.url).put("time", t.time)
    override fun fromJson(o: JSONObject) = HistoryEntry(o.getLong("id"), o.optString("title"), o.getString("url"), o.getLong("time"))
    fun record(title: String, url: String) {
        if (url.startsWith("about:") || url.startsWith("data:") || url.startsWith("javascript:")) return
        val now = System.currentTimeMillis()
        val top = items.firstOrNull()
        if (top != null && top.url == url) {
            items[0] = top.copy(title = title.ifBlank { top.title }, time = now)
        } else {
            items.add(0, HistoryEntry(System.nanoTime(), title.ifBlank { url }, url, now))
            while (items.size > 5000) items.removeAt(items.lastIndex)
        }
        save()
    }
    fun updateTitle(url: String, title: String) {
        val i = items.indexOfFirst { it.url == url }
        if (i in 0..3 && title.isNotBlank() && items[i].title != title) { items[i] = items[i].copy(title = title); save() }
    }
    fun remove(h: HistoryEntry) { items.remove(h); save() }
}

class SpeedDialStore(ctx: Context) : JsonListStore<SpeedDial>(ctx, "speeddial.json") {
    init {
        load()
        if (items.isEmpty() && !ctx.getSharedPreferences("nym_settings", 0).getBoolean("sd_seeded", false)) {
            var id = 1L
            listOf(
                "Google" to "https://www.google.com",
                "YouTube" to "https://m.youtube.com",
                "Wikipedia" to "https://en.m.wikipedia.org",
                "Reddit" to "https://www.reddit.com",
                "GitHub" to "https://github.com",
                "News" to "https://news.google.com",
                "Maps" to "https://maps.google.com",
                "X" to "https://x.com",
            ).forEach { (t, u) -> items.add(SpeedDial(id++, t, u)) }
            ctx.getSharedPreferences("nym_settings", 0).edit().putBoolean("sd_seeded", true).apply()
            save()
        }
    }
    override fun toJson(t: SpeedDial) = JSONObject().put("id", t.id).put("title", t.title).put("url", t.url)
    override fun fromJson(o: JSONObject) = SpeedDial(o.getLong("id"), o.optString("title"), o.getString("url"))
    fun add(title: String, url: String) { items.add(SpeedDial(System.nanoTime(), title, url)); save() }
    fun update(s: SpeedDial) { val i = items.indexOfFirst { it.id == s.id }; if (i >= 0) { items[i] = s; save() } }
    fun remove(s: SpeedDial) { items.remove(s); save() }
}

class DownloadStore(ctx: Context) : JsonListStore<DownloadRecord>(ctx, "downloads.json") {
    init { load() }
    override fun toJson(t: DownloadRecord) = JSONObject().put("id", t.id).put("dmId", t.dmId).put("name", t.fileName).put("url", t.url).put("mime", t.mime).put("time", t.time)
    override fun fromJson(o: JSONObject) = DownloadRecord(o.getLong("id"), o.getLong("dmId"), o.optString("name"), o.optString("url"), o.optString("mime"), o.optLong("time"))
    fun add(r: DownloadRecord) { items.add(0, r); save() }
    fun remove(r: DownloadRecord) { items.remove(r); save() }
}
