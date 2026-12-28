package com.nymbrows.browser.ui

import android.app.DownloadManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nymbrows.browser.browser.BrowserController
import com.nymbrows.browser.browser.BrowserTab
import com.nymbrows.browser.browser.MediaItem
import com.nymbrows.browser.core.GlassStyle
import com.nymbrows.browser.core.MediaProbe
import com.nymbrows.browser.core.UrlUtil
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt

private fun MediaItem.fileName(): String =
    url.substringBefore('?').substringBefore('#').substringAfterLast('/').ifBlank { title }.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }

private fun MediaItem.qualityLabel(): String = quality.ifBlank { MediaProbe.qualityFromUrl(url) }

/** "720p · 24.5 MB · MP4" style details for a detected media file. */
fun mediaDetails(tab: BrowserTab, m: MediaItem): String {
    val meta = tab.mediaMeta[m.url]
    val ext = m.url.substringBefore('?').substringAfterLast('.', "").uppercase().takeIf { it.length in 2..4 }
    return listOfNotNull(
        m.qualityLabel().ifBlank { null },
        meta?.size?.takeIf { it > 0 }?.let { MediaProbe.fmtSize(it) },
        ext,
        if (meta != null && !meta.done) "checking size…" else null,
    ).joinToString(" · ").ifBlank { if (m.kind == "audio") "Audio" else "Video" }
}

/** Other qualities of the same page media, for the player's quality menu (label to url). */
fun mediaSources(tab: BrowserTab, kind: String): List<Pair<String, String>> =
    tab.media.filter { it.kind == kind }.mapIndexed { i, m -> (m.qualityLabel().ifBlank { "Source ${i + 1}" }) to m.url }

/**
 * Floating glass pill just above the bottom toolbar: appears when the page has direct media files,
 * and shows the progress of a media download started from it. Moves with the toolbar (placement
 * offset only), so it never resizes the page.
 */
@Composable
fun MediaBar(c: BrowserController, haze: HazeState, top: Boolean, shown: State<Float>, onOpenSheet: () -> Unit) {
    val tab = c.current ?: return
    val dl = c.barDownload
    val hasMedia = !tab.showHome && tab.media.isNotEmpty() && tab.mediaBarClosedFor != tab.url && c.settings.mediaDetection &&
        // Once a video played, its own pill handles it; split audio tracks of Instagram / Facebook videos are not "audio files".
        (!tab.sawVideo || tab.media.any { it.kind == "audio" && !it.url.contains("fbcdn.net") && !it.url.contains("cdninstagram.com") })
    if (dl == null && !hasMedia) return
    val cs = MaterialTheme.colorScheme
    val clear = LocalGlass.current.style == GlassStyle.CLEAR
    val barH = PieceSize + 20.dp
    CompositionLocalProvider(LocalGlassLegibility provides clear) {
        Box(Modifier.fillMaxSize()) {
            Row(
                Modifier.align(Alignment.BottomCenter)
                    .offset { IntOffset(0, -(shown.value * barH.toPx()).roundToInt()) }
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 6.dp)
                    .widthIn(max = 460.dp).fillMaxWidth().height(50.dp)
                    .glass(haze, RoundedCornerShape(50), 1.1f, kind = GlassKind.BAR)
                    .clickable { onOpenSheet() }
                    .padding(start = 6.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val audio = (dl?.kind ?: tab.media.firstOrNull()?.kind) == "audio"
                Box(Modifier.size(38.dp).clip(CircleShape).background(cs.primary.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                    GlassIcon(if (audio) Icons.Rounded.MusicNote else Icons.Rounded.Movie, null, tint = cs.primary, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    if (dl != null) {
                        val pct = if (dl.total > 0) (dl.done * 100 / dl.total).toInt() else -1
                        val status = when (dl.status) {
                            DownloadManager.STATUS_SUCCESSFUL -> "Downloaded"
                            DownloadManager.STATUS_FAILED -> "Download failed"
                            DownloadManager.STATUS_PAUSED -> "Paused · waiting for network"
                            DownloadManager.STATUS_PENDING -> "Starting…"
                            else -> buildString {
                                if (pct >= 0) append("$pct% · ")
                                append(MediaProbe.fmtSize(dl.done).ifBlank { "0 B" })
                                if (dl.total > 0) append(" of ${MediaProbe.fmtSize(dl.total)}")
                            }
                        }
                        Text(dl.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, style = legibleText())
                        Text(status, fontSize = 11.sp, color = cs.onSurfaceVariant, maxLines = 1, style = legibleText())
                        if (dl.status == DownloadManager.STATUS_RUNNING || dl.status == DownloadManager.STATUS_PENDING) {
                            Spacer(Modifier.height(3.dp))
                            if (pct >= 0) LinearProgressIndicator(progress = { pct / 100f }, Modifier.fillMaxWidth().height(2.dp).clip(RoundedCornerShape(1.dp)), trackColor = cs.onSurface.copy(alpha = 0.12f))
                            else LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp).clip(RoundedCornerShape(1.dp)), trackColor = cs.onSurface.copy(alpha = 0.12f))
                        }
                    } else {
                        val n = tab.media.size
                        val kind = if (tab.media.all { it.kind == "audio" }) "audio file" else "video"
                        Text(if (n == 1) "1 $kind found" else "$n ${kind}s found", fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, style = legibleText())
                        Text(if (n == 1) mediaDetails(tab, tab.media[0]) else "Tap to choose quality", fontSize = 11.sp, color = cs.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = legibleText())
                    }
                }
                if (dl != null) {
                    if (dl.status == DownloadManager.STATUS_SUCCESSFUL && dl.kind != "image") {
                        FilledTonalButton(onClick = { c.playDownload(dl.dmId, dl.name); c.dismissBarDownload() }, contentPadding = PaddingValues(horizontal = 14.dp), modifier = Modifier.height(36.dp)) {
                            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Play", fontSize = 13.sp)
                        }
                    }
                    BarIcon(Icons.Rounded.Close, "Hide") { c.dismissBarDownload() }
                } else {
                    FilledTonalButton(
                        onClick = { onOpenSheet() },
                        contentPadding = PaddingValues(horizontal = 14.dp), modifier = Modifier.height(36.dp),
                    ) {
                        Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Download", fontSize = 13.sp)
                    }
                    BarIcon(Icons.Rounded.Close, "Hide") { tab.mediaBarClosedFor = tab.url }
                }
            }
        }
    }
}

/** Sheet listing each detected media file with size/quality and Play / Download. */
@Composable
fun MediaPanel(c: BrowserController, onClose: () -> Unit) {
    val tab = c.current ?: return
    val cs = MaterialTheme.colorScheme
    LaunchedEffect(Unit) { c.scanMedia() }
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Media on this page", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
            if (pipAvailable) FilledTonalButton(onClick = { onClose(); c.floatVideo() }) {
                Icon(Icons.Rounded.PictureInPictureAlt, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Float")
            }
        }
        Spacer(Modifier.height(8.dp))
        if (tab.media.isEmpty()) {
            Text("No downloadable video or audio files detected yet. Start playing the media and check again. Streaming-protected (DRM) and YouTube videos aren't supported.",
                color = cs.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(vertical = 12.dp))
        } else {
            LazyColumn(Modifier.heightIn(max = 440.dp)) {
                items(tab.media, key = { it.url }) { m ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp))
                            .background(cs.onSurface.copy(alpha = 0.05f)).padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (m.kind == "audio") Icons.Rounded.MusicNote else Icons.Rounded.Movie, null, tint = cs.primary)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(m.fileName(), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(mediaDetails(tab, m), fontSize = 12.sp, color = cs.primary, maxLines = 1)
                            Text(UrlUtil.host(m.url) ?: "", fontSize = 11.sp, color = cs.onSurfaceVariant, maxLines = 1)
                        }
                        IconButton(onClick = { c.copy(m.url) }) { Icon(Icons.Rounded.ContentCopy, "Copy link", Modifier.size(20.dp)) }
                        IconButton(onClick = { onClose(); c.openPlayer(m.url, tab.title, mediaSources(tab, m.kind), tab) }) {
                            Icon(Icons.Rounded.PlayCircle, "Play in NymBrows player")
                        }
                        FilledIconButton(onClick = { c.downloadMedia(m, tab); onClose() }) { Icon(Icons.Rounded.Download, "Download") }
                    }
                }
            }
        }
    }
}
