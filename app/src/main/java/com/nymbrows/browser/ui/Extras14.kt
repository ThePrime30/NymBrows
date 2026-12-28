@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.nymbrows.browser.ui

import androidx.compose.ui.draw.shadow

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nymbrows.browser.NymApp
import com.nymbrows.browser.browser.BrowserController
import com.nymbrows.browser.browser.BrowserTab
import com.nymbrows.browser.browser.MediaItem
import com.nymbrows.browser.browser.TrPhase
import com.nymbrows.browser.core.GlassStyle
import com.nymbrows.browser.core.Langs
import com.nymbrows.browser.core.MediaProbe
import com.nymbrows.browser.core.TrProvider
import com.nymbrows.browser.core.Translator
import com.nymbrows.browser.core.UrlUtil
import com.nymbrows.browser.download.DlState
import com.nymbrows.browser.download.DlTask
import com.nymbrows.browser.download.DownloadEngine
import com.nymbrows.browser.download.PlaylistEntry
import com.nymbrows.browser.download.PlaylistStore
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Perceived brightness 0..1 of an ARGB colour. */
fun luminance(c: Int): Float {
    val r = (c shr 16 and 0xff) / 255f; val g = (c shr 8 and 0xff) / 255f; val b = (c and 0xff) / 255f
    return 0.2126f * r + 0.7152f * g + 0.0722f * b
}

// ------------------------------------------------------------------ video toolbar (Quetta-style)

/**
 * Compact dark glass pill shown while a page video plays: [Save to Playlist] [Download] [Float (PiP)]
 * [Fullscreen in NymBrows player] [Hide]. By default it sits at the right, high enough to clear a site's
 * own bottom navigation (Instagram, Facebook, YouTube). Long-press and drag moves it anywhere; the spot is
 * remembered (as fractions of the screen, so it also fits after rotation) and can be reset in Settings.
 * On YouTube only Float / Fullscreen are offered and the pill docks top-right; on Instagram / Facebook
 * reels it is compact and sits right, above the like / comment column. The full-size box around it is
 * layout only (no pointer input), so only the pill itself takes touches; everything else reaches the page.
 */
@Composable
fun VideoToolbar(c: BrowserController, haze: HazeState, shown: State<Float>) {
    val tab = c.current ?: return
    val v = tab.playingVideo
    val s = c.settings
    val visible = v != null && !tab.showHome && s.videoToolbar && tab.videoBarDismissedFor != tab.url && c.customView == null
    val yt = c.isYouTubeTab(tab)
    // Instagram / Facebook / Threads reels: a compact pill that sits right, above the like / comment column.
    val social = !yt && tab.pageHost?.let { h -> listOf("instagram.com", "facebook.com", "fb.com", "threads.net", "threads.com", "tiktok.com").any { h == it || h.endsWith(".$it") } } == true
    val compact = yt || social
    val topBar = s.toolbarPosition == com.nymbrows.browser.core.ToolbarPosition.TOP
    val barH = PieceSize + 20.dp
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val maxW = constraints.maxWidth.toFloat(); val maxH = constraints.maxHeight.toFloat()
        var pill by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
        var drag by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
        val density = androidx.compose.ui.platform.LocalDensity.current
        val margin = with(density) { 16.dp.toPx() }
        // Default spot clears a typical 56 dp site bottom bar plus our own controls when they are shown.
        val lift = with(density) { 72.dp.toPx() }
        val barPx = with(density) { barH.toPx() }
        fun freeW() = (maxW - pill.width).coerceAtLeast(0f)
        fun freeH() = (maxH - pill.height).coerceAtLeast(0f)
        // YouTube: docked top-right below the site's header (never over the centre of the video).
        val ytTop = with(density) { ((if (topBar) PieceSize + 12.dp else 0.dp) + 60.dp).toPx() }
        // Social reels: clear of the bottom nav (~56 dp) and the like / comment / share column (~300 dp).
        val socialLift = with(density) { 372.dp.toPx() }
        val sx = if (yt) s.ytPillX else s.videoPillX
        val sy = if (yt) s.ytPillY else s.videoPillY
        fun pos(): androidx.compose.ui.geometry.Offset {
            drag?.let { return it }
            return when {
                sx >= 0f && sy >= 0f -> androidx.compose.ui.geometry.Offset(sx * freeW(), sy * freeH())
                yt -> androidx.compose.ui.geometry.Offset(freeW() - margin * 0.5f, ytTop)
                social -> androidx.compose.ui.geometry.Offset(freeW() - margin * 0.5f, (freeH() - socialLift).coerceAtLeast(maxH * 0.3f))
                else -> androidx.compose.ui.geometry.Offset(freeW() - margin, freeH() - lift - shown.value * barPx)
            }
        }
        AnimatedVisibility(
            visible,
            modifier = Modifier
                .offset {
                    val p = pos()
                    IntOffset(p.x.coerceIn(0f, freeW()).roundToInt(), p.y.coerceIn(0f, freeH()).roundToInt())
                }
                .onSizeChanged { pill = it },
            enter = fadeIn() + scaleIn(initialScale = 0.85f), exit = fadeOut() + scaleOut(targetScale = 0.85f),
        ) {
            val shape = RoundedCornerShape(50)
            Row(
                Modifier.height(if (compact) 42.dp else 48.dp)
                    .shadow(if (drag != null) 18.dp else 10.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.3f))
                    .smokeGlass(haze, shape)
                    .pointerInput(maxW, maxH) {
                        // Long-press then drag (seen before the buttons, so a drag never triggers one).
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            val slop = viewConfiguration.touchSlop
                            val released = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                var done = false
                                while (!done) {
                                    val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                    val ch = ev.changes.firstOrNull { it.id == down.id }
                                    if (ch == null || !ch.pressed || (ch.position - down.position).getDistance() > slop) done = true
                                }
                                true
                            }
                            if (released != null) return@awaitEachGesture
                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            drag = pos()
                            while (true) {
                                val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) { ch.consume(); break }
                                val d = ch.position - ch.previousPosition
                                drag = (drag ?: pos()).let { o -> androidx.compose.ui.geometry.Offset((o.x + d.x).coerceIn(0f, freeW()), (o.y + d.y).coerceIn(0f, freeH())) }
                                ch.consume()
                            }
                            drag?.let { o ->
                                val fx = if (freeW() > 0f) (o.x / freeW()).coerceIn(0f, 1f) else 1f
                                val fy = if (freeH() > 0f) (o.y / freeH()).coerceIn(0f, 1f) else 1f
                                if (yt) { s.ytPillX = fx; s.ytPillY = fy } else { s.videoPillX = fx; s.videoPillY = fy }
                            }
                            drag = null
                        }
                    }
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // YouTube: Float and Fullscreen only (the page's own player; never downloaded or played natively).
                if (!yt) {
                    VtIcon(Icons.Rounded.LibraryAdd, "Save to Playlist", compact) { c.openQualitySheet(playlist = true) }
                    VtIcon(Icons.Rounded.Download, "Download video", compact) { c.openQualitySheet(playlist = false) }
                }
                if (pipAvailable) VtIcon(Icons.Rounded.PictureInPictureAlt, "Floating video", compact) { c.videoToPlayer(pip = true) }
                VtIcon(Icons.Rounded.Fullscreen, if (yt) "Fullscreen" else "Open in NymBrows player", compact) { c.videoToPlayer(pip = false) }
                Box(Modifier.size(if (compact) 26.dp else 30.dp).clip(CircleShape).clickable {
                    tab.videoBarDismissedFor = tab.url; c.show("Video pill hidden on this page")
                }, contentAlignment = Alignment.Center) { ShadowIcon(Icons.Rounded.Close, "Hide on this page", Modifier.size(16.dp)) }
            }
        }
    }
}

@Composable
private fun VtIcon(icon: ImageVector, desc: String, compact: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.size(if (compact) 38.dp else 44.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        ShadowIcon(icon, desc, Modifier.size(if (compact) 20.dp else 23.dp))
    }
}

// ------------------------------------------------------------------ quality sheet

private data class QualityRow(val label: String, val detail: String, val url: String, val hls: Boolean, val audioUrl: String?, val kind: String, val playUrl: String = url)

private fun rowsFor(c: BrowserController, tab: BrowserTab): List<QualityRow> {
    val items = LinkedHashMap<String, MediaItem>()
    var pairedAudio: String? = null
    // v1.5.3: this list is only used for pages without a video on screen (links to media files);
    // a playing video always gets the download sheet for that one video.
    tab.media.forEach { if (!items.containsKey(it.url)) items[it.url] = it }
    val rows = ArrayList<QualityRow>()
    for (m in items.values) {
        if (m.kind == "hls") {
            val vs = tab.hlsVariants[m.url]
            val dur = tab.hlsDuration[m.url] ?: 0.0
            if (vs.isNullOrEmpty()) {
                val meta = tab.mediaMeta[m.url]
                rows.add(QualityRow("Stream (HLS)", buildString {
                    append("M3U8")
                    if (dur > 0) append(" · ${fmtDur(dur)}")
                    if (meta?.done != true) append(" · checking…")
                }, m.url, true, null, "video"))
            } else vs.forEach { v ->
                val est = if (v.bandwidth > 0 && dur > 0) (v.bandwidth * dur / 8).toLong() else -1
                rows.add(QualityRow(v.label, listOfNotNull(
                    if (est > 0) "≈ " + MediaProbe.fmtSize(est) else null,
                    if (dur > 0) fmtDur(dur) else null,
                    v.codecs?.substringBefore(',')?.substringBefore('.')?.uppercase(),
                    "HLS",
                ).joinToString(" · "), v.url, true, v.audioUrl, "video", playUrl = m.url))
            }
        } else {
            val audio = if (m.kind == "video") pairedAudio else null
            val q = m.quality.ifBlank { MediaProbe.qualityFromUrl(m.url) }.ifBlank { tab.lastVideo?.height?.takeIf { it > 0 }?.let { "${it}p" } ?: "" }
            rows.add(QualityRow(q.ifBlank { if (m.kind == "audio") "Audio" else "Video" },
                mediaDetails(tab, m) + if (audio != null) " · video + audio" else "", m.url, false, audio, m.kind))
        }
    }
    return rows
}

private fun fmtDur(s: Double): String {
    val t = s.roundToInt(); val h = t / 3600; val m = t % 3600 / 60; val sec = t % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/** Bottom sheet listing every quality / format found for the page's video with size estimates. */
@Composable
fun QualitySheet(c: BrowserController, toPlaylist: Boolean, onClose: () -> Unit) {
    val tab = c.current ?: return
    val cs = MaterialTheme.colorScheme
    val store = remember { PlaylistStore.get(c.activity) }
    var folder by remember { mutableStateOf("Saved") }
    LaunchedEffect(Unit) { c.scanMedia() }
    LaunchedEffect(tab.media.size) { tab.media.filter { it.kind == "hls" }.forEach { c.loadHlsVariants(tab, it) } }
    val rows = rowsFor(c, tab)
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (toPlaylist) Icons.Rounded.LibraryAdd else Icons.Rounded.Download, null, tint = cs.primary)
            Spacer(Modifier.width(10.dp))
            Text(if (toPlaylist) "Save to Playlist" else "Download video", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
            if (pipAvailable) FilledTonalButton(onClick = { onClose(); c.videoToPlayer(pip = true) }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Icon(Icons.Rounded.PictureInPictureAlt, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Float")
            }
        }
        if (toPlaylist) {
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Folder:", fontSize = 13.sp, color = cs.onSurfaceVariant)
                Spacer(Modifier.width(6.dp))
                var open by remember { mutableStateOf(false) }
                var newName by remember { mutableStateOf<String?>(null) }
                Box {
                    AssistChip(onClick = { open = true }, label = { Text(folder) }, leadingIcon = { Icon(Icons.Rounded.Folder, null, Modifier.size(16.dp)) })
                    DropdownMenu(open, { open = false }) {
                        store.folders.forEach { f -> DropdownMenuItem(text = { Text(f) }, onClick = { folder = f; open = false }) }
                        DropdownMenuItem(text = { Text("New folder…") }, leadingIcon = { Icon(Icons.Rounded.CreateNewFolder, null) }, onClick = { open = false; newName = "" })
                    }
                }
                newName?.let { n ->
                    AlertDialog(onDismissRequest = { newName = null }, title = { Text("New folder") },
                        text = { OutlinedTextField(n, { newName = it }, singleLine = true) },
                        confirmButton = { TextButton(onClick = { if (n.isNotBlank()) folder = n.trim(); newName = null }) { Text("Create") } },
                        dismissButton = { TextButton(onClick = { newName = null }) { Text("Cancel") } })
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (rows.isEmpty()) {
            Text(
                "No downloadable source found for the video that is playing. Let it play for a moment and open this again. " +
                    "Videos protected with DRM and YouTube can't be downloaded; Float and Fullscreen still work.",
                color = cs.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(vertical = 12.dp),
            )
        } else {
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(rows) { r ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp))
                            .background(cs.onSurface.copy(alpha = 0.05f)).padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(cs.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                            Text(r.label.take(6), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = cs.primary, maxLines = 1)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(r.label, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                            Text(r.detail, fontSize = 12.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(UrlUtil.host(r.url) ?: "", fontSize = 11.sp, color = cs.onSurfaceVariant.copy(alpha = 0.7f), maxLines = 1)
                        }
                        IconButton(onClick = { onClose(); c.openPlayer(r.playUrl, tab.title, tab = tab, audioUrl = r.audioUrl.takeIf { !r.hls }) }) { Icon(Icons.Rounded.PlayCircle, "Play in NymBrows player") }
                        if (toPlaylist) {
                            IconButton(onClick = { c.enqueueMedia(tab, r.url, r.hls, r.label, r.audioUrl, false); onClose() }) { Icon(Icons.Rounded.Download, "Download") }
                            FilledIconButton(onClick = { c.enqueueMedia(tab, r.url, r.hls, r.label, r.audioUrl, true, folder); onClose() }) { Icon(Icons.Rounded.LibraryAdd, "Save to Playlist") }
                        } else {
                            IconButton(onClick = { c.enqueueMedia(tab, r.url, r.hls, r.label, r.audioUrl, true); onClose() }) { Icon(Icons.Rounded.LibraryAdd, "Save to Playlist") }
                            FilledIconButton(onClick = { c.enqueueMedia(tab, r.url, r.hls, r.label, r.audioUrl, false); onClose() }) { Icon(Icons.Rounded.Download, "Download") }
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ download indicator

/** Running media downloads: (count, overall fraction or -1). */
@Composable
fun activeDownloads(): Pair<Int, Float> {
    val active = DownloadEngine.tasks.filter { it.active }
    if (active.isEmpty()) return 0 to 0f
    val fr = active.map { it.fraction }.filter { it >= 0 }
    return active.size to (if (fr.isEmpty()) -1f else fr.average().toFloat())
}

/** A thin progress ring + count drawn over the ⋯ button while downloads run. */
@Composable
fun DownloadRing(modifier: Modifier = Modifier) {
    val (n, f) = activeDownloads()
    if (n == 0) return
    val cs = MaterialTheme.colorScheme
    Box(modifier, contentAlignment = Alignment.Center) {
        if (f >= 0) CircularProgressIndicator(progress = { f }, Modifier.fillMaxSize(), strokeWidth = 2.5.dp, color = cs.primary, trackColor = cs.primary.copy(alpha = 0.15f))
        else CircularProgressIndicator(Modifier.fillMaxSize(), strokeWidth = 2.5.dp, color = cs.primary)
        Box(Modifier.align(Alignment.TopEnd).size(17.dp).clip(CircleShape).background(cs.primary), contentAlignment = Alignment.Center) {
            Text("$n", fontSize = 10.sp, color = cs.onPrimary, fontWeight = FontWeight.Bold)
        }
    }
}

// ------------------------------------------------------------------ translate UI

/** Top floating pill: progress while translating, then "Show original" / language / close. */
@Composable
fun TranslateBar(c: BrowserController, haze: HazeState, top: Boolean) {
    val tab = c.current ?: return
    val cs = MaterialTheme.colorScheme
    val offer = tab.trPhase == TrPhase.NONE && !tab.trOfferDismissed && c.settings.translateOffer && !tab.showHome &&
        tab.pageLang != null && !tab.pageLang!!.substringBefore('-').equals(c.settings.translateTarget.substringBefore('-'), true) &&
        tab.pageHost !in c.settings.translateNeverSites && !tab.loading
    val active = tab.trPhase != TrPhase.NONE && !tab.trBarHidden && !tab.showHome
    LaunchedEffect(offer, tab.id, tab.url) { if (offer) { delay(9000); tab.trOfferDismissed = true } }
    LaunchedEffect(tab.trPhase) { if (tab.trPhase == TrPhase.DONE) { delay(6000); if (tab.trPhase == TrPhase.DONE) tab.trBarHidden = true } }
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(offer || active, modifier = Modifier.align(Alignment.TopCenter).safeTopPadding().padding(top = if (top) PieceSize + 14.dp else 8.dp),
            enter = fadeIn() + scaleIn(initialScale = 0.9f), exit = fadeOut() + scaleOut(targetScale = 0.9f)) {
            Row(
                Modifier.padding(horizontal = 16.dp).widthIn(max = 460.dp).height(44.dp)
                    .glass(haze, RoundedCornerShape(50), 1.2f).padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Translate, null, tint = cs.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                if (offer && !active) {
                    Text("${Langs.name(tab.pageLang)} → ${Langs.name(c.settings.translateTarget)}", fontSize = 13.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(6.dp))
                    TextButton(onClick = { c.translatePage() }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Translate") }
                    BarIcon(Icons.Rounded.Close, "Dismiss") { tab.trOfferDismissed = true }
                } else {
                    val label = when (tab.trPhase) {
                        TrPhase.TRANSLATING -> if (tab.trTotal > 0) "Translating… ${(tab.trDone * 100 / tab.trTotal.coerceAtLeast(1))}%" else "Translating…"
                        TrPhase.ERROR -> "Couldn't translate · ${tab.trError ?: ""}"
                        else -> if (tab.trShowingOriginal) "Original" else Langs.name(tab.trTarget) + (Translator.lastProvider?.let { " · ${it.label.substringBefore(' ')}" } ?: "")
                    }
                    if (tab.trPhase == TrPhase.TRANSLATING) { CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                    Text(label, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(4.dp))
                    if (tab.trPhase == TrPhase.ERROR) TextButton(onClick = { c.translatePage(tab, tab.trTarget) }) { Text("Retry") }
                    else TextButton(onClick = { c.showOriginal(tab, !tab.trShowingOriginal) }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text(if (tab.trShowingOriginal) "Translation" else "Original")
                    }
                    BarIcon(Icons.Rounded.Close, "Stop translating") { c.stopTranslate(tab) }
                }
            }
        }
    }
}

/** Sheet: target language, service, bilingual view and per-site / per-language automatic translation. */
@Composable
fun TranslateSheet(c: BrowserController, onClose: () -> Unit) {
    val tab = c.current
    val s = c.settings
    val cs = MaterialTheme.colorScheme
    var target by remember { mutableStateOf(s.translateTarget) }
    var pickLang by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 18.dp).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Translate, null, tint = cs.primary)
            Spacer(Modifier.width(10.dp))
            Text("Translate page", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { pickLang = true }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Translate to", fontSize = 12.sp, color = cs.onSurfaceVariant)
                Text("${Langs.name(target)} · ${Langs.english(target)}", fontSize = 16.sp, fontWeight = FontWeight.Medium)
            }
            Icon(Icons.Rounded.ExpandMore, null)
        }
        if (tab?.pageLang != null) Text("Page language: ${Langs.english(tab.pageLang)}", fontSize = 12.sp, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        Text("Service", fontSize = 12.sp, color = cs.onSurfaceVariant)
        var provOpen by remember { mutableStateOf(false) }
        val prov = runCatching { TrProvider.valueOf(s.translateProvider) }.getOrDefault(TrProvider.MICROSOFT)
        Box {
            OutlinedButton(onClick = { provOpen = true }, modifier = Modifier.fillMaxWidth()) { Text(prov.label, Modifier.weight(1f)); Icon(Icons.Rounded.ExpandMore, null) }
            DropdownMenu(provOpen, { provOpen = false }) {
                TrProvider.entries.forEach { p ->
                    DropdownMenuItem(text = { Column { Text(p.label); Text(p.note, fontSize = 11.sp, color = cs.onSurfaceVariant) } },
                        trailingIcon = { if (p == prov) Icon(Icons.Rounded.Check, null) }, onClick = { s.translateProvider = p.name; provOpen = false })
                }
            }
        }
        Text("If a service fails, the next one is tried automatically.", fontSize = 11.sp, color = cs.onSurfaceVariant)
        SwitchRow("Bilingual view", "Original and translation together, paragraph by paragraph", s.translateBilingual) { s.translateBilingual = it }
        val host = tab?.pageHost
        if (host != null) SwitchRow("Always translate $host", null, host in s.translateAutoSites) { c.setAutoTranslateSite(host, it) }
        val pl = tab?.pageLang
        if (pl != null && !pl.equals(target, true)) SwitchRow("Always translate ${Langs.english(pl)}", null, pl in s.translateAutoLangs) { c.setAutoTranslateLang(pl, it) }
        if (host != null) TextButton(onClick = { c.neverTranslateSite(host); onClose() }) { Text("Never offer on this site") }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (tab != null && tab.trPhase != TrPhase.NONE) {
                OutlinedButton(onClick = { c.stopTranslate(tab); onClose() }, modifier = Modifier.weight(1f)) { Text("Show original") }
            }
            Button(onClick = { s.translateTarget = target; c.translatePage(tab, target); onClose() }, modifier = Modifier.weight(1f), enabled = tab != null && !tab.showHome) {
                Text("Translate")
            }
        }
    }
    if (pickLang) LanguagePicker(target, onDismiss = { pickLang = false }) { target = it; s.translateTarget = it; pickLang = false }
}

@Composable
fun LanguagePicker(selected: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var q by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Language") },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, singleLine = true, placeholder = { Text("Search") }, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(Langs.all.filter { q.isBlank() || it.name.contains(q, true) || it.native.contains(q, true) || it.code.startsWith(q, true) }) { l ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(l.code) }.padding(vertical = 10.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text(l.native, fontSize = 15.sp); Text(l.name, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            if (l.code == selected) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** Small glass card with the translation of the text the user selected. */
@Composable
fun SelectionTranslatePopup(c: BrowserController, haze: HazeState) {
    val st = c.selectionTr
    val cs = MaterialTheme.colorScheme
    val clip = LocalClipboardManager.current
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(st != null, modifier = Modifier.align(Alignment.BottomCenter), enter = fadeIn() + scaleIn(initialScale = 0.92f), exit = fadeOut()) {
            var last by remember { mutableStateOf(st) }
            if (st != null) last = st
            val x = last ?: return@AnimatedVisibility
            Column(
                Modifier.navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = PieceSize + 26.dp).widthIn(max = 520.dp).fillMaxWidth()
                    .glass(haze, glassShape(1.1f), 1.3f).padding(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Translate, null, tint = cs.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(listOfNotNull(x.detected?.let { Langs.english(it) }, Langs.english(c.settings.translateTarget)).joinToString(" → "),
                        fontSize = 12.sp, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
                    BarIcon(Icons.Rounded.Close, "Close") { c.selectionTr = null }
                }
                Text(x.text, fontSize = 13.sp, color = cs.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                when {
                    x.error != null -> Text("Couldn't translate: ${x.error}", color = cs.error, fontSize = 14.sp)
                    x.result == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    else -> Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) { Text(x.result, fontSize = 16.sp) }
                }
                if (x.result != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(x.provider ?: "", fontSize = 11.sp, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
                    TextButton(onClick = { clip.setText(AnnotatedString(x.result)); c.show("Copied") }) { Text("Copy") }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ media download manager list

@Composable
fun MediaTaskRow(c: BrowserController, t: DlTask) {
    val cs = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp).clip(RoundedCornerShape(16.dp))
            .background(cs.surfaceContainer.copy(alpha = 0.6f)).clickable(enabled = t.state == DlState.DONE) { c.openMediaTask(t) }.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (t.toPlaylist) Icons.AutoMirrored.Rounded.PlaylistPlay else if (t.mime.startsWith("audio")) Icons.Rounded.MusicNote else Icons.Rounded.Movie, null, tint = cs.primary)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
            val f = t.fraction
            val label = when (t.state) {
                DlState.QUEUED -> "Waiting…"
                DlState.RUNNING -> t.error ?: buildString {
                    if (f >= 0) append("${(f * 100).toInt()}% · ")
                    append(MediaProbe.fmtSize(t.done).ifBlank { "0 B" })
                    if (t.total > 0) append(" of ${if (t.hls) "≈" else ""}${MediaProbe.fmtSize(t.total)}")
                    if (t.speed > 0) append(" · ${MediaProbe.fmtSize(t.speed)}/s")
                }
                DlState.PAUSED -> "Paused" + if (f >= 0) " · ${(f * 100).toInt()}%" else ""
                DlState.DONE -> (if (t.toPlaylist) "In Playlist · " else "Complete · ") + MediaProbe.fmtSize(t.done).ifBlank { "" }
                DlState.FAILED -> "Failed: ${t.error ?: "unknown error"}"
                DlState.CANCELED -> "Canceled"
            }
            Text(label, fontSize = 12.sp, color = if (t.state == DlState.FAILED) cs.error else cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (t.state == DlState.RUNNING || t.state == DlState.PAUSED) {
                Spacer(Modifier.height(4.dp))
                if (f >= 0) LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        when (t.state) {
            DlState.RUNNING, DlState.QUEUED -> IconButton(onClick = { DownloadEngine.pause(t.id) }) { Icon(Icons.Rounded.Pause, "Pause") }
            DlState.PAUSED -> IconButton(onClick = { DownloadEngine.resume(c.activity, t.id) }) { Icon(Icons.Rounded.PlayArrow, "Resume") }
            DlState.FAILED, DlState.CANCELED -> IconButton(onClick = { DownloadEngine.resume(c.activity, t.id) }) { Icon(Icons.Rounded.Refresh, "Retry") }
            DlState.DONE -> IconButton(onClick = { c.openMediaTask(t) }) { Icon(Icons.Rounded.PlayCircle, "Open in player", tint = cs.primary) }
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
            DropdownMenu(menu, { menu = false }) {
                if (t.state == DlState.DONE) {
                    DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Rounded.Share, null) }, onClick = { menu = false; c.shareMediaTask(t) })
                    if (!t.toPlaylist) DropdownMenuItem(text = { Text("Delete file") }, leadingIcon = { Icon(Icons.Rounded.Delete, null) }, onClick = { menu = false; DownloadEngine.delete(t.id, true) })
                }
                if (t.active || t.state == DlState.PAUSED) DropdownMenuItem(text = { Text("Cancel") }, leadingIcon = { Icon(Icons.Rounded.Close, null) }, onClick = { menu = false; DownloadEngine.cancel(t.id) })
                if (t.page != null) DropdownMenuItem(text = { Text("Open page") }, leadingIcon = { Icon(Icons.Rounded.Language, null) }, onClick = { menu = false; c.newTab(t.page) })
                DropdownMenuItem(text = { Text("Remove from list") }, leadingIcon = { Icon(Icons.Rounded.RemoveCircleOutline, null) }, onClick = { menu = false; DownloadEngine.delete(t.id, false) })
            }
        }
    }
}

// ------------------------------------------------------------------ playlist

@Composable
fun PlaylistScreen(c: BrowserController, onBack: () -> Unit) {
    val store = remember { PlaylistStore.get(c.activity) }
    val cs = MaterialTheme.colorScheme
    var folder by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<PlaylistEntry?>(null) }
    val all = store.items
    val folders = all.map { it.folder }.distinct()
    val list = all.filter { folder == null || it.folder == folder }
    val saving = DownloadEngine.tasks.filter { it.toPlaylist && (it.active || it.state == DlState.PAUSED || it.state == DlState.FAILED) }
    LibraryScaffold("Playlist", onBack, null, null) {
        if (folders.size > 1) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(folder == null, { folder = null }, label = { Text("All") })
                folders.forEach { f -> FilterChip(folder == f, { folder = f }, label = { Text(f) }) }
            }
        }
        if (list.isEmpty() && saving.isEmpty()) EmptyState(Icons.AutoMirrored.Rounded.PlaylistPlay, "Save videos with the ⊕ button on a playing video to watch them offline")
        else LazyColumn(contentPadding = PaddingValues(vertical = 6.dp)) {
            items(saving, key = { "t" + it.id }) { t -> MediaTaskRow(c, t) }
            items(list, key = { it.id }) { e ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp).clip(RoundedCornerShape(16.dp))
                        .background(cs.surfaceContainer.copy(alpha = 0.6f))
                        .combinedClickable(onLongClick = { editing = e }) {
                            val idx = list.indexOf(e)
                            val i = android.content.Intent(c.activity, com.nymbrows.browser.player.PlayerActivity::class.java)
                                .putExtra(com.nymbrows.browser.player.PlayerActivity.EXTRA_QUEUE_URLS, list.map { PlaylistStore.uriOf(it.path).toString() }.toTypedArray())
                                .putExtra(com.nymbrows.browser.player.PlayerActivity.EXTRA_QUEUE_TITLES, list.map { it.title }.toTypedArray())
                                .putExtra(com.nymbrows.browser.player.PlayerActivity.EXTRA_QUEUE_INDEX, idx)
                            runCatching { c.activity.startActivity(i) }
                        }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(cs.primary.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = cs.primary)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
                        val size = remember(e.path) { java.io.File(e.path).length() }
                        Text("${e.folder} · ${MediaProbe.fmtSize(size)}", fontSize = 12.sp, color = cs.onSurfaceVariant)
                    }
                    IconButton(onClick = { editing = e }) { Icon(Icons.Rounded.MoreVert, "Options") }
                }
            }
        }
    }
    editing?.let { e ->
        var title by remember(e.id) { mutableStateOf(e.title) }
        var fold by remember(e.id) { mutableStateOf(e.folder) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Video") },
            text = {
                Column {
                    OutlinedTextField(title, { title = it }, label = { Text("Title") }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(fold, { fold = it }, label = { Text("Folder") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = { c.newTab(e.source); editing = null; onBack() }) { Text("Open source page") }
                }
            },
            confirmButton = { TextButton(onClick = { store.rename(e, title.trim().ifBlank { e.title }); store.move(store.items.first { it.id == e.id }, fold.trim()); editing = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { store.remove(e); editing = null }) { Text("Delete", color = cs.error) } },
        )
    }
}

// ------------------------------------------------------------------ vault

@Composable
fun VaultLockOverlay(what: String, onUnlock: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().background(cs.background).clickable(enabled = true, onClick = onUnlock), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.Lock, null, tint = cs.primary, modifier = Modifier.size(52.dp))
            Spacer(Modifier.height(12.dp))
            Text("$what is locked", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Spacer(Modifier.height(12.dp))
            Button(onClick = onUnlock) { Icon(Icons.Rounded.Fingerprint, null); Spacer(Modifier.width(8.dp)); Text("Unlock") }
        }
    }
}

// ------------------------------------------------------------------ shield: block log

@Composable
fun BlockLog(tab: BrowserTab) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { open = !open }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Blocked on this page (${tab.blockLog.size})", fontSize = 14.sp, modifier = Modifier.weight(1f))
        Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
    }
    if (open) {
        if (tab.blockLog.isEmpty()) Text("Nothing blocked yet.", fontSize = 12.sp, color = cs.onSurfaceVariant)
        else LazyColumn(Modifier.heightIn(max = 220.dp)) {
            items(tab.blockLog) { e ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.clip(RoundedCornerShape(6.dp)).background((if (e.tracker) cs.tertiary else cs.primary).copy(alpha = 0.18f)).padding(horizontal = 5.dp, vertical = 1.dp)) {
                        Text(if (e.tracker) "Tracker" else "Ad", fontSize = 10.sp, color = if (e.tracker) cs.tertiary else cs.primary)
                    }
                    Spacer(Modifier.width(6.dp))
                    Column {
                        Text(UrlUtil.host(e.url) ?: e.url, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        Text(e.url.substringAfter("://").substringAfter('/', ""), fontSize = 10.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
