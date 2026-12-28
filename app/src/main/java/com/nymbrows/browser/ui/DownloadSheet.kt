package com.nymbrows.browser.ui

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nymbrows.browser.NymApp
import com.nymbrows.browser.core.DlOption
import com.nymbrows.browser.core.MediaProbe
import com.nymbrows.browser.download.DlOffer
import com.nymbrows.browser.download.MediaSave
import com.nymbrows.browser.download.PlaylistStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * NymBrows download sheet (v1.5.3), shared by the browser and the player: one video (the one on
 * screen) with its frame, duration and editable title, the qualities as radio rows (video + audio first),
 * where to save it (Files: Download/NymBrows or a picked folder, optionally listed in the Playlist;
 * Private: NymBrows' own storage behind the Data Vault) and one Download button.
 * [ensurePermission] asks for storage access on Android 9 and older (true = go ahead now).
 */
@Composable
fun DownloadSheetContent(
    offer: DlOffer,
    onClose: () -> Unit,
    ensurePermission: (retry: () -> Unit) -> Boolean,
    onQueued: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val s = NymApp.get(ctx).settings
    val cs = MaterialTheme.colorScheme
    val store = remember { PlaylistStore.get(ctx) }
    var title by remember(offer.title) { mutableStateOf(MediaSave.safeTitle(offer.title).let { if (it == "video") offer.title.take(80) else it }) }
    var editing by remember { mutableStateOf(false) }
    var selected by remember(offer) { mutableIntStateOf(0) }
    var private by remember(offer) { mutableStateOf(offer.preferPrivate || s.downloadPrivate) }
    var addPl by remember { mutableStateOf(s.downloadAddToPlaylist) }
    var folder by remember { mutableStateOf("Saved") }
    val sizes = remember(offer) { mutableStateMapOf<String, Long>() }
    val thumb = remember(offer.thumb) { offer.thumb?.let { p -> runCatching { BitmapFactory.decodeFile(p)?.asImageBitmap() }.getOrNull() } }

    // Exact sizes from the server (video + its audio for split streams).
    LaunchedEffect(offer) {
        val ua = offer.ua ?: "Mozilla/5.0"
        withContext(Dispatchers.IO) {
            (offer.options.flatMap { listOfNotNull(it.url.takeIf { u -> !it.hls }, it.audioUrl) }).distinct().take(12).forEach { u ->
                if (!u.startsWith("http")) return@forEach
                val m = runCatching { MediaProbe.probe(u, ua, offer.cookie, offer.referer) }.getOrNull()
                if (m != null && m.size > 0) withContext(Dispatchers.Main) { sizes[u] = m.size }
            }
        }
    }
    fun sizeOf(o: DlOption): Long {
        val v = if (o.size > 0) o.size else sizes[o.url] ?: -1
        val a = o.audioUrl?.let { sizes[it] } ?: 0
        if (v > 0) return v + a
        return if (o.bitrate > 0 && offer.duration > 0) (o.bitrate * offer.duration / 8).toLong() else -1
    }
    val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            s.downloadTreeUri = uri.toString()
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
        // ---- header
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.DownloadForOffline, null, tint = cs.primary, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text("Save video", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            if (offer.site.isNotBlank()) Text(offer.site, fontSize = 12.sp, color = cs.onSurfaceVariant, maxLines = 1)
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close") }
        }
        Spacer(Modifier.height(6.dp))
        // ---- the video: frame + duration, editable title
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(width = 108.dp, height = 132.dp).clip(RoundedCornerShape(18.dp)).background(cs.onSurface.copy(alpha = 0.08f))) {
                if (thumb != null) Image(thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Icon(Icons.Rounded.Movie, null, Modifier.align(Alignment.Center).size(36.dp), tint = cs.onSurfaceVariant)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)), startY = 160f)))
                if (offer.duration > 0) Text(fmtClock(offer.duration), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 6.dp, vertical = 2.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("File name", fontSize = 11.sp, color = cs.onSurfaceVariant, letterSpacing = 0.6.sp)
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .border(BorderStroke(1.dp, if (editing) cs.primary else cs.outline.copy(alpha = 0.25f)), RoundedCornerShape(14.dp))
                        .clickable { editing = true }.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (editing) BasicTextField(title, { title = it.take(120) }, Modifier.weight(1f), textStyle = TextStyle(color = cs.onSurface, fontSize = 15.sp),
                        cursorBrush = SolidColor(cs.primary), maxLines = 3, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { editing = false }))
                    else Text(title.ifBlank { "video" }, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(6.dp))
                    Icon(if (editing) Icons.Rounded.Check else Icons.Rounded.Edit, if (editing) "Done" else "Rename", Modifier.size(18.dp).clickable { editing = !editing },
                        tint = if (editing) cs.primary else cs.onSurfaceVariant)
                }
                Spacer(Modifier.height(8.dp))
                val o = offer.options.getOrNull(selected)
                Text(if (o == null) "" else ".${ext(o)} · " + if (o.audioOnly) "audio only" else if (o.combined) "video + audio" else "video only",
                    fontSize = 12.sp, color = cs.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(16.dp))
        // ---- quality
        Text("Quality", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(cs.onSurface.copy(alpha = 0.05f)).padding(vertical = 4.dp)) {
            offer.options.forEachIndexed { i, o ->
                val on = i == selected
                val bg by animateColorAsState(if (on) cs.primary.copy(alpha = 0.12f) else Color.Transparent, label = "q")
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp).clip(RoundedCornerShape(16.dp)).background(bg)
                        .clickable { selected = i }.padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(on, { selected = i })
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(o.label, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(8.dp))
                            Tag(when { o.audioOnly -> "Audio"; o.hls -> "Stream"; o.combined -> "Video + audio"; else -> "Video only" },
                                if (o.combined || o.audioOnly) cs.primary else cs.onSurfaceVariant)
                        }
                        val sz = sizeOf(o)
                        Text(listOfNotNull(
                            if (sz > 0) (if (o.size > 0 || sizes.containsKey(o.url)) "" else "≈ ") + MediaProbe.fmtSize(sz) else null,
                            if (o.width > 0 && o.height > 0) "${o.width}×${o.height}" else null,
                            if (o.bitrate > 0) fmtRate(o.bitrate) else null,
                            o.codec.ifBlank { null },
                        ).joinToString("  ·  ").ifBlank { if (o.hls) "Size known after download" else "Checking size…" },
                            fontSize = 12.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        // ---- where
        Text("Save to", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(cs.onSurface.copy(alpha = 0.05f)).padding(4.dp)) {
            Segment(Icons.Rounded.FolderOpen, "Files", !private, Modifier.weight(1f)) { private = false }
            Segment(Icons.Rounded.Lock, "Private", private, Modifier.weight(1f)) { private = true }
        }
        Spacer(Modifier.height(8.dp))
        if (!private) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { runCatching { treeLauncher.launch(null) } }.padding(horizontal = 6.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Folder, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(MediaSave.locationLabel(s.downloadTreeUri), Modifier.weight(1f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (s.downloadTreeUri.isNotBlank()) TextButton(onClick = { s.downloadTreeUri = "" }) { Text("Default") }
                Text("Change", color = cs.primary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Icon(Icons.Rounded.ChevronRight, null, tint = cs.primary, modifier = Modifier.size(18.dp))
            }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { addPl = !addPl }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(addPl, { addPl = it })
                Text("Add to Playlist", fontSize = 14.sp, modifier = Modifier.weight(1f))
                if (addPl) FolderPicker(store.folders, folder) { folder = it }
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Shield, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(if (s.dataVault) "Kept inside NymBrows, in the Playlist, locked by the Data Vault" else "Kept inside NymBrows, in the Playlist (turn on the Data Vault to lock it)",
                    fontSize = 13.sp, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
                FolderPicker(store.folders, folder) { folder = it }
            }
        }
        Spacer(Modifier.height(12.dp))
        val o = offer.options.getOrNull(selected)
        Button(
            onClick = {
                val opt = o ?: return@Button
                val go = {
                    s.downloadPrivate = private; s.downloadAddToPlaylist = addPl
                    val t = MediaSave.start(ctx, offer, opt, title, private, addPl, folder)
                    onQueued(if (private) "Saving to Playlist…" else "Downloading ${t.fileName}")
                    onClose()
                }
                if (private || s.downloadTreeUri.isNotBlank() || ensurePermission { go() }) go()
            },
            enabled = o != null,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(18.dp),
        ) {
            Icon(Icons.Rounded.Download, null); Spacer(Modifier.width(10.dp))
            val sz = o?.let { sizeOf(it) } ?: -1
            Text("Download" + if (sz > 0) "  ·  ${MediaProbe.fmtSize(sz)}" else "", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun Tag(text: String, color: Color) {
    Text(text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = color,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 2.dp))
}

@Composable
private fun Segment(icon: ImageVector, label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (on) cs.primary else Color.Transparent, label = "seg")
    Row(modifier.clip(RoundedCornerShape(12.dp)).background(bg).clickable(onClick = onClick).padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(18.dp), tint = if (on) cs.onPrimary else cs.onSurfaceVariant)
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (on) cs.onPrimary else cs.onSurfaceVariant)
    }
}

@Composable
private fun FolderPicker(folders: List<String>, folder: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf<String?>(null) }
    Box {
        AssistChip(onClick = { open = true }, label = { Text(folder) }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, null, Modifier.size(16.dp)) })
        DropdownMenu(open, { open = false }) {
            folders.forEach { f -> DropdownMenuItem(text = { Text(f) }, onClick = { onPick(f); open = false }) }
            DropdownMenuItem(text = { Text("New folder…") }, leadingIcon = { Icon(Icons.Rounded.CreateNewFolder, null) }, onClick = { open = false; newName = "" })
        }
    }
    newName?.let { n ->
        AlertDialog(onDismissRequest = { newName = null }, title = { Text("New Playlist folder") },
            text = { OutlinedTextField(n, { newName = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { if (n.isNotBlank()) onPick(n.trim()); newName = null }) { Text("Create") } },
            dismissButton = { TextButton(onClick = { newName = null }) { Text("Cancel") } })
    }
}

private fun ext(o: DlOption) = when { o.audioOnly -> "m4a"; o.hls || o.audioUrl != null -> "mp4"
    else -> o.url.substringBefore('?').substringAfterLast('.', "mp4").lowercase().takeIf { it.length in 2..4 } ?: "mp4" }

private fun fmtRate(bps: Long): String = if (bps >= 1_000_000) "%.1f Mbps".format(bps / 1_000_000.0) else "${(bps / 1000.0).roundToInt()} kbps"

fun fmtClock(sec: Double): String {
    val t = sec.roundToInt(); val h = t / 3600; val m = t % 3600 / 60; val s = t % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
