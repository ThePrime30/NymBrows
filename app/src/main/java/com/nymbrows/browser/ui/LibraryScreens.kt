@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.nymbrows.browser.ui

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nymbrows.browser.NymApp
import com.nymbrows.browser.core.Bookmark
import com.nymbrows.browser.core.DownloadRecord
import com.nymbrows.browser.core.UrlUtil
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

@Composable
internal fun LibraryScaffold(
    title: String, onBack: () -> Unit, query: String?, onQuery: ((String) -> Unit)?,
    actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().background(auroraBrush()).navigationBarsPadding()) {
        TopAppBar(
            title = { Text(title, fontWeight = FontWeight.SemiBold) },
            windowInsets = topBarInsets(),
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            actions = actions,
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        )
        if (onQuery != null) {
            OutlinedTextField(
                query ?: "", onQuery, singleLine = true, placeholder = { Text("Search") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                shape = RoundedCornerShape(50),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
            )
        }
        content()
    }
}

@Composable
internal fun EmptyState(icon: ImageVector, text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, Modifier.size(52.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
            Spacer(Modifier.height(10.dp))
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun EntryRow(title: String, subtitle: String, onClick: () -> Unit, onLong: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLong).padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LetterIcon(UrlUtil.host(subtitle) ?: title, 34.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
            Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

// ------------------------------------------------------------------ bookmarks

@Composable
fun BookmarksScreen(app: NymApp, open: (String) -> Unit, onBack: () -> Unit) {
    var q by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Bookmark?>(null) }
    val all = app.bookmarks.items
    val list = all.filter { (folder == null || it.folder == folder) && (q.isBlank() || it.title.contains(q, true) || it.url.contains(q, true)) }
    LibraryScaffold("Bookmarks", onBack, q, { q = it }) {
        val folders = app.bookmarks.folders
        if (folders.isNotEmpty()) {
            LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(folder == null, { folder = null }, { Text("All") }) }
                items(folders) { f -> FilterChip(folder == f, { folder = f }, { Text(f) }, leadingIcon = { Icon(Icons.Rounded.Folder, null, Modifier.size(16.dp)) }) }
            }
        }
        if (list.isEmpty()) EmptyState(Icons.Rounded.BookmarkBorder, if (all.isEmpty()) "No bookmarks yet. Tap ☆ in the menu to add one." else "No matches")
        else LazyColumn(contentPadding = PaddingValues(vertical = 6.dp)) {
            items(list, key = { it.id }) { b ->
                EntryRow(b.title, b.url, onClick = { open(b.url) }, onLong = { editing = b }) {
                    IconButton(onClick = { editing = b }) { Icon(Icons.Rounded.Edit, "Edit", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
    editing?.let { b ->
        var title by remember(b) { mutableStateOf(b.title) }
        var url by remember(b) { mutableStateOf(b.url) }
        var fold by remember(b) { mutableStateOf(b.folder) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Edit bookmark") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it }, label = { Text("Title") }, singleLine = true)
                    OutlinedTextField(url, { url = it }, label = { Text("URL") }, singleLine = true)
                    OutlinedTextField(fold, { fold = it }, label = { Text("Folder (optional)") }, singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = { app.bookmarks.update(b.copy(title = title, url = url, folder = fold.trim())); editing = null }) { Text("Save") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { app.bookmarks.remove(b); editing = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { editing = null }) { Text("Cancel") }
                }
            },
        )
    }
}

// ------------------------------------------------------------------ history

@Composable
fun HistoryScreen(app: NymApp, open: (String) -> Unit, onBack: () -> Unit) {
    var q by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    val list = app.history.items.filter { q.isBlank() || it.title.contains(q, true) || it.url.contains(q, true) }.take(1500)
    LibraryScaffold("History", onBack, q, { q = it }, actions = {
        IconButton(onClick = { confirm = true }, enabled = app.history.items.isNotEmpty()) { Icon(Icons.Rounded.DeleteSweep, "Clear history") }
    }) {
        if (list.isEmpty()) EmptyState(Icons.Rounded.History, if (q.isBlank()) "No history" else "No matches")
        else LazyColumn(contentPadding = PaddingValues(vertical = 6.dp)) {
            var lastDay = ""
            list.forEach { h ->
                val day = dayLabel(h.time)
                if (day != lastDay) {
                    lastDay = day
                    item(key = "d_${h.id}") {
                        Text(day, Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp), fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                    }
                }
                item(key = h.id) {
                    EntryRow(h.title, h.url, onClick = { open(h.url) }) {
                        IconButton(onClick = { app.history.remove(h) }) { Icon(Icons.Rounded.Close, "Remove", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Clear all history?") },
        confirmButton = { TextButton(onClick = { app.history.clear(); confirm = false }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
    )
}

private fun dayLabel(t: Long): String {
    val c = Calendar.getInstance().apply { timeInMillis = t }
    val now = Calendar.getInstance()
    val sameYear = c.get(Calendar.YEAR) == now.get(Calendar.YEAR)
    val dDay = now.get(Calendar.DAY_OF_YEAR) - c.get(Calendar.DAY_OF_YEAR)
    return when {
        sameYear && dDay == 0 -> "Today"
        sameYear && dDay == 1 -> "Yesterday"
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(t))
    }
}

// ------------------------------------------------------------------ downloads

private data class DlStatus(val status: Int, val done: Long, val total: Long)

@Composable
fun DownloadsScreen(app: NymApp, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val dm = remember { ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager }
    var statuses by remember { mutableStateOf<Map<Long, DlStatus>>(emptyMap()) }
    val list = app.downloads.items
    LaunchedEffect(list.size) {
        while (true) {
            statuses = queryStatuses(dm, list.map { it.dmId })
            delay(1000)
        }
    }
    LibraryScaffold("Downloads", onBack, null, null, actions = {
        IconButton(onClick = { runCatching { ctx.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }) {
            Icon(Icons.Rounded.FolderOpen, "Open Downloads folder")
        }
    }) {
        val ctrl = (ctx as? com.nymbrows.browser.MainActivity)?.controller
        val media = com.nymbrows.browser.download.DownloadEngine.tasks.filter { !it.toPlaylist || it.state != com.nymbrows.browser.download.DlState.DONE }
        if (list.isEmpty() && media.isEmpty()) EmptyState(Icons.Rounded.Download, "No downloads yet")
        else LazyColumn(contentPadding = PaddingValues(vertical = 6.dp)) {
            if (ctrl != null && media.isNotEmpty()) {
                item { Text("Videos", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) }
                items(media, key = { "m" + it.id }) { t -> MediaTaskRow(ctrl, t) }
                if (list.isNotEmpty()) item { Text("Files", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) }
            }
            items(list, key = { it.id }) { d ->
                val st = statuses[d.dmId]
                val playable = st?.status == DownloadManager.STATUS_SUCCESSFUL && (d.mime.startsWith("video") || d.mime.startsWith("audio") ||
                    Regex("\\.(mp4|webm|m4v|mov|mkv|3gp|mp3|m4a|aac|oga|ogg|opus|flac|wav)$", RegexOption.IGNORE_CASE).containsMatchIn(d.fileName))
                DownloadRow(d, st, onPlay = if (playable) ({ playDownload(ctx, d) }) else null, onOpen = { if (playable) playDownload(ctx, d) else openDownload(ctx, dm, d) }, onRemove = {
                    if (st != null && st.status != DownloadManager.STATUS_SUCCESSFUL) runCatching { dm.remove(d.dmId) }
                    app.downloads.remove(d)
                })
            }
        }
    }
}

@Composable
private fun DownloadRow(d: DownloadRecord, st: DlStatus?, onPlay: (() -> Unit)?, onOpen: () -> Unit, onRemove: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp).clip(RoundedCornerShape(16.dp))
            .background(cs.surfaceContainer.copy(alpha = 0.6f)).clickable { onOpen() }.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            when {
                d.mime.startsWith("video") -> Icons.Rounded.Movie
                d.mime.startsWith("audio") -> Icons.Rounded.MusicNote
                d.mime.startsWith("image") -> Icons.Rounded.Image
                d.mime.contains("pdf") -> Icons.Rounded.PictureAsPdf
                else -> Icons.AutoMirrored.Rounded.InsertDriveFile
            }, null, tint = cs.primary,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(d.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
            val label = when (st?.status) {
                null -> "Removed from device"
                DownloadManager.STATUS_SUCCESSFUL -> "Complete · ${fmtSize(st.total)}"
                DownloadManager.STATUS_FAILED -> "Failed"
                DownloadManager.STATUS_PAUSED -> "Paused · waiting for network"
                DownloadManager.STATUS_PENDING -> "Pending…"
                else -> "${fmtSize(st.done)} of ${if (st.total > 0) fmtSize(st.total) else "?"}"
            }
            Text(label, fontSize = 12.sp, color = cs.onSurfaceVariant)
            if (st?.status == DownloadManager.STATUS_RUNNING) {
                Spacer(Modifier.height(4.dp))
                if (st.total > 0) LinearProgressIndicator(progress = { st.done.toFloat() / st.total }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        if (onPlay != null) IconButton(onClick = onPlay) { Icon(Icons.Rounded.PlayCircle, "Play in NymBrows player", tint = cs.primary) }
        IconButton(onClick = onRemove) { Icon(Icons.Rounded.Close, "Remove") }
    }
}

private fun playDownload(ctx: Context, d: DownloadRecord) {
    val act = ctx as? com.nymbrows.browser.MainActivity
    if (act != null) act.controller.playDownload(d.dmId, d.fileName)
    else android.widget.Toast.makeText(ctx, "Can't open the player", android.widget.Toast.LENGTH_SHORT).show()
}

private fun queryStatuses(dm: DownloadManager, ids: List<Long>): Map<Long, DlStatus> {
    if (ids.isEmpty()) return emptyMap()
    val out = HashMap<Long, DlStatus>()
    runCatching {
        dm.query(DownloadManager.Query().setFilterById(*ids.toLongArray()))?.use { cur ->
            val iId = cur.getColumnIndex(DownloadManager.COLUMN_ID)
            val iSt = cur.getColumnIndex(DownloadManager.COLUMN_STATUS)
            val iDone = cur.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val iTot = cur.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            while (cur.moveToNext()) out[cur.getLong(iId)] = DlStatus(cur.getInt(iSt), cur.getLong(iDone), cur.getLong(iTot))
        }
    }
    return out
}

private fun openDownload(ctx: Context, dm: DownloadManager, d: DownloadRecord) {
    runCatching {
        val uri = dm.getUriForDownloadedFile(d.dmId) ?: error("not ready")
        val mime = dm.getMimeTypeForDownloadedFile(d.dmId) ?: d.mime.ifBlank { "*/*" }
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure {
        android.widget.Toast.makeText(ctx, "Can't open this file yet", android.widget.Toast.LENGTH_SHORT).show()
    }
}

private fun fmtSize(b: Long): String = when {
    b <= 0 -> "0 B"
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> "%.1f KB".format(b / 1024.0)
    b < 1024L * 1024 * 1024 -> "%.1f MB".format(b / 1048576.0)
    else -> "%.2f GB".format(b / 1073741824.0)
}
