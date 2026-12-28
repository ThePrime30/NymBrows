package com.nymbrows.browser.download

import android.content.Context
import com.nymbrows.browser.core.JsonListStore
import org.json.JSONObject
import java.io.File

/** A video saved for offline playback (file lives in the app's own storage, under Playlist/<folder>). */
data class PlaylistEntry(val id: Long, val title: String, val path: String, val folder: String, val source: String, val added: Long)

class PlaylistStore private constructor(ctx: Context) : JsonListStore<PlaylistEntry>(ctx, "playlist.json") {
    init {
        load()
        // Drop entries whose file was removed outside the app.
        if (items.removeAll { !File(it.path).exists() }) save()
    }
    override fun toJson(t: PlaylistEntry) = JSONObject().put("id", t.id).put("title", t.title).put("path", t.path)
        .put("folder", t.folder).put("source", t.source).put("added", t.added)
    override fun fromJson(o: JSONObject) = PlaylistEntry(o.getLong("id"), o.optString("title"), o.getString("path"),
        o.optString("folder", "Saved"), o.optString("source"), o.optLong("added"))

    fun add(e: PlaylistEntry) { items.add(0, e); save() }
    fun remove(e: PlaylistEntry) { items.remove(e); runCatching { File(e.path).delete() }; save() }
    fun move(e: PlaylistEntry, folder: String) {
        val i = items.indexOfFirst { it.id == e.id }; if (i < 0) return
        items[i] = e.copy(folder = folder.ifBlank { "Saved" }); save()
    }
    fun rename(e: PlaylistEntry, title: String) {
        val i = items.indexOfFirst { it.id == e.id }; if (i < 0) return
        items[i] = e.copy(title = title); save()
    }
    val folders: List<String> get() = (listOf("Saved") + items.map { it.folder }).distinct()

    companion object {
        @Volatile private var inst: PlaylistStore? = null
        fun get(ctx: Context): PlaylistStore = inst ?: synchronized(this) { inst ?: PlaylistStore(ctx.applicationContext).also { inst = it } }
    }
}
