@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.nymbrows.browser.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.PermissionRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.AddToHomeScreen
import androidx.compose.material.icons.automirrored.rounded.ChromeReaderMode
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.nymbrows.browser.NymApp
import com.nymbrows.browser.browser.BrowserController
import com.nymbrows.browser.browser.ReaderContent
import com.nymbrows.browser.browser.SitePermission
import com.nymbrows.browser.core.Scripts
import com.nymbrows.browser.core.UrlUtil

@Composable
fun MainMenu(c: BrowserController, app: NymApp, onClose: () -> Unit, onNavigate: (Screen) -> Unit, onMedia: () -> Unit, onTranslate: () -> Unit) {
    val tab = c.current
    val onPage = tab != null && !tab.showHome && tab.url != null
    val bookmarked = onPage && app.bookmarks.isBookmarked(tab?.url)
    val cs = MaterialTheme.colorScheme
    fun act(f: () -> Unit) = { onClose(); f() }

    // quick row
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        BarIcon(Icons.AutoMirrored.Rounded.ArrowForward, "Forward", enabled = tab?.canGoForward == true) { c.goForward(); onClose() }
        BarIcon(if (bookmarked) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Bookmark", enabled = onPage,
            tint = if (bookmarked) cs.primary else Color.Unspecified) { tab?.let { app.bookmarks.toggle(it.title, it.url ?: return@let) } }
        BarIcon(Icons.Rounded.Refresh, "Reload", enabled = onPage) { c.reload(); onClose() }
        BarIcon(Icons.Rounded.Share, "Share", enabled = onPage) { c.share(); onClose() }
        BarIcon(Icons.Rounded.Home, "Home") { c.goHome(); onClose() }
    }
    if (onPage) {
        Text(tab?.title ?: "", Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp), fontSize = 12.sp,
            color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = cs.outlineVariant.copy(alpha = 0.5f))

    val items = buildList {
        add(MenuItem(Icons.Rounded.Add, "New tab") { act { c.newTab() }() })
        add(MenuItem(Icons.Rounded.VisibilityOff, "Incognito tab") { act { c.newTab(incognito = true) }() })
        add(MenuItem(Icons.Rounded.Bookmarks, "Bookmarks") { onNavigate(Screen.BOOKMARKS) })
        add(MenuItem(Icons.Rounded.History, "History") { onNavigate(Screen.HISTORY) })
        val running = com.nymbrows.browser.download.DownloadEngine.tasks.count { it.active }
        add(MenuItem(Icons.Rounded.Download, if (running > 0) "Downloads ($running)" else "Downloads", active = running > 0) { onNavigate(Screen.DOWNLOADS) })
        add(MenuItem(Icons.Rounded.VideoLibrary, "Playlist") { onNavigate(Screen.PLAYLIST) })
        add(MenuItem(Icons.Rounded.FindInPage, "Find in page", enabled = onPage) { act { c.startFind() }() })
        add(MenuItem(Icons.Rounded.DesktopWindows, "Desktop site", enabled = onPage, active = tab?.desktopMode == true) { act { c.toggleDesktop() }() })
        add(MenuItem(Icons.AutoMirrored.Rounded.ChromeReaderMode, "Reader", enabled = onPage) { act { c.openReader() }() })
        add(MenuItem(Icons.Rounded.DarkMode, "Night pages", active = app.settings.webNightMode) { c.toggleNight() })
        if (app.settings.pureBlackWeb) {
            val h = tab?.pageHost?.lowercase()?.removePrefix("www.")
            val on = h != null && app.settings.pureBlackExceptions.none { h == it || h.endsWith(".$it") }
            add(MenuItem(Icons.Rounded.Contrast, "Pure black on this site", enabled = onPage, active = on) { act { c.togglePureBlackSite() }() })
        }
        val tr = tab?.trPhase ?: com.nymbrows.browser.browser.TrPhase.NONE
        val trLabel = when {
            tr == com.nymbrows.browser.browser.TrPhase.NONE -> "Translate to " + com.nymbrows.browser.core.Langs.name(app.settings.translateTarget)
            tab?.trShowingOriginal == true -> "Show translation"
            else -> "Show original"
        }
        add(MenuItem(Icons.Rounded.Translate, trLabel, enabled = onPage, active = tr != com.nymbrows.browser.browser.TrPhase.NONE, onLong = onTranslate) {
            act {
                if (tr == com.nymbrows.browser.browser.TrPhase.NONE) c.translatePage() else c.showOriginal(tab, tab?.trShowingOriginal != true)
            }()
        })
        add(MenuItem(Icons.Rounded.GTranslate, "Translate options", enabled = onPage) { onTranslate() })
        if (pipAvailable) add(MenuItem(Icons.Rounded.PictureInPictureAlt, "Float video", enabled = onPage) { act { c.floatVideo() }() })
        add(MenuItem(Icons.Rounded.Movie, "Media" + (tab?.media?.size?.takeIf { it > 0 }?.let { " ($it)" } ?: ""), enabled = onPage) { c.scanMedia(); onMedia() })
        add(MenuItem(Icons.Rounded.Deselect, "Block element", enabled = onPage) { act { c.startPicker() }() })
        add(MenuItem(Icons.Rounded.Print, "Print / PDF", enabled = onPage) { act { c.print() }() })
        add(MenuItem(Icons.AutoMirrored.Rounded.AddToHomeScreen, "Add to Home", enabled = onPage) { act { c.addToHomeScreen() }() })
        add(MenuItem(Icons.Rounded.ContentCopy, "Copy link", enabled = onPage) { act { tab?.url?.let { c.copy(it) } }() })
        add(MenuItem(Icons.Rounded.VerticalAlignBottom, "Hide bars") { act { c.hideBars(); c.show("Bars hidden · tap the edge handle to bring them back") }() })
        add(MenuItem(Icons.Rounded.Settings, "Settings") { onNavigate(Screen.SETTINGS) })
    }
    val cols = 4
    Column(Modifier.padding(horizontal = 8.dp)) {
        items.chunked(cols).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { m -> MenuTile(m, Modifier.weight(1f)) }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

data class MenuItem(val icon: ImageVector, val label: String, val enabled: Boolean = true, val active: Boolean = false, val onLong: (() -> Unit)? = null, val onClick: () -> Unit)

@Composable
private fun MenuTile(m: MenuItem, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.padding(4.dp).clip(RoundedCornerShape(18.dp)).combinedClickable(enabled = m.enabled, onLongClick = m.onLong) { m.onClick() }.padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(46.dp).clip(CircleShape).background(if (m.active) cs.primary else cs.onSurface.copy(alpha = 0.07f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(m.icon, m.label, tint = (if (m.active) cs.onPrimary else cs.onSurface).copy(alpha = if (m.enabled) 1f else 0.35f), modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(m.label, fontSize = 11.5.sp, maxLines = 2, lineHeight = 13.sp, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            color = cs.onSurface.copy(alpha = if (m.enabled) 1f else 0.4f))
    }
}

@Composable
fun ShieldPanel(c: BrowserController, app: NymApp, onPrivacySettings: () -> Unit, onBlockElement: () -> Unit = {}) {
    val tab = c.current ?: return
    val cs = MaterialTheme.colorScheme
    val host = tab.pageHost ?: UrlUtil.host(tab.url) ?: "this site"
    val on = app.settings.isShieldOn(host)
    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (on) Icons.Rounded.Shield else Icons.Rounded.RemoveModerator, null, tint = if (on) cs.primary else cs.onSurfaceVariant, modifier = Modifier.size(34.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("NymShield", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(host, color = cs.onSurfaceVariant, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Switch(checked = on, onCheckedChange = { c.toggleShield() })
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatBox("${tab.blockedAds}", "Ads blocked", Modifier.weight(1f))
            StatBox("${tab.blockedTrackers}", "Trackers blocked", Modifier.weight(1f))
            StatBox("${app.settings.totalBlocked}", "All time", Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        Text(
            if (on) "Ads, trackers and cookie banners from known lists are blocked on this site. Turn the shield off if the site looks broken."
            else "Shield is off for this site. Ads and trackers are allowed here.",
            fontSize = 13.sp, color = cs.onSurfaceVariant,
        )
        if (on && app.settings.adBlock && !c.isYouTubeTab(tab)) {
            Spacer(Modifier.height(8.dp))
            val skip = app.settings.isVideoAdSkipOn(host)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(cs.onSurface.copy(alpha = 0.05f)).padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.SmartDisplay, null, tint = if (skip) cs.primary else cs.onSurfaceVariant, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Skip video ads", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("Blocks pre-roll ad requests and skips ads that still play on this site", fontSize = 11.sp, color = cs.onSurfaceVariant)
                }
                Switch(checked = skip, onCheckedChange = { c.toggleVideoAdSkip() })
            }
        }
        Spacer(Modifier.height(6.dp))
        BlockLog(tab)
        Row {
            TextButton(onClick = onBlockElement) { Icon(Icons.Rounded.Deselect, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Block element") }
            TextButton(onClick = onPrivacySettings) { Text("Privacy settings") }
        }
    }
}

@Composable
private fun StatBox(value: String, label: String, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(cs.onSurface.copy(alpha = 0.06f)).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = cs.primary)
        Text(label, fontSize = 11.sp, color = cs.onSurfaceVariant)
    }
}

// ------------------------------------------------------------------ dialogs

@Composable
fun Dialogs(c: BrowserController, app: NymApp) {
    val cs = MaterialTheme.colorScheme
    c.linkMenu?.let { m ->
        val tab = c.current
        val dismiss = { c.linkMenu = null }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(m.linkUrl ?: m.imageUrl ?: (if (m.video != null) "Video" else ""), maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp) },
            text = {
                Column {
                    val link = m.linkUrl
                    val img = m.imageUrl
                    if (link != null) {
                        CtxItem(Icons.AutoMirrored.Rounded.OpenInNew, "Open in new tab") { c.newTab(link, tab?.incognito == true, true, tab?.id); dismiss() }
                        CtxItem(Icons.Rounded.Tab, "Open in background tab") { c.newTab(link, tab?.incognito == true, false, tab?.id); c.show("Opened in background"); dismiss() }
                        CtxItem(Icons.Rounded.VisibilityOff, "Open in incognito tab") { c.newTab(link, true, true); dismiss() }
                        CtxItem(Icons.Rounded.ContentCopy, "Copy link") { c.copy(link); dismiss() }
                        CtxItem(Icons.Rounded.Share, "Share link") {
                            c.activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), "Share link")); dismiss()
                        }
                        CtxItem(Icons.Rounded.Download, "Download link") { c.startDownload(link, null, null, null, tab); dismiss() }
                        if (Regex("\\.(mp4|webm|m4v|mov|mkv|3gp|mp3|m4a|aac|oga|ogg|opus|flac|wav|m3u8)(\\?|#|$)", RegexOption.IGNORE_CASE).containsMatchIn(link))
                            CtxItem(Icons.Rounded.PlayCircle, "Play in NymBrows player") { c.openPlayer(link, m.linkText ?: tab?.title, tab = tab); dismiss() }
                    }
                    m.video?.let { v ->
                        val yt = c.isYouTubeTab(tab)
                        CtxItem(Icons.Rounded.Fullscreen, "Play in NymBrows player") { dismiss(); tab?.playingVideo = tab?.playingVideo ?: v; c.videoToPlayer(pip = false) }
                        if (pipAvailable) CtxItem(Icons.Rounded.PictureInPictureAlt, "Floating video") { dismiss(); tab?.playingVideo = tab?.playingVideo ?: v; c.videoToPlayer(pip = true) }
                        if (!yt) {
                            CtxItem(Icons.Rounded.Download, "Download video") { dismiss(); tab?.playingVideo = tab?.playingVideo ?: v; c.openQualitySheet(false) }
                            CtxItem(Icons.Rounded.LibraryAdd, "Save to Playlist") { dismiss(); tab?.playingVideo = tab?.playingVideo ?: v; c.openQualitySheet(true) }
                        }
                        if (v.src.startsWith("http")) CtxItem(Icons.Rounded.ContentCopy, "Copy video link") { c.copy(v.src); dismiss() }
                    }
                    if (img != null) {
                        if (link != null) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        CtxItem(Icons.Rounded.Image, "Open image in new tab") { c.newTab(img, tab?.incognito == true, true, tab?.id); dismiss() }
                        CtxItem(Icons.Rounded.Download, "Download image") { c.startDownload(img, null, null, null, tab); dismiss() }
                        CtxItem(Icons.Rounded.ContentCopy, "Copy image link") { c.copy(img); dismiss() }
                        CtxItem(Icons.Rounded.ImageSearch, "Search image with Google Lens") {
                            c.newTab("https://lens.google.com/uploadbyurl?url=" + Uri.encode(img), tab?.incognito == true, true, tab?.id); dismiss()
                        }
                    }
                    if (tab?.shieldOn == true) CtxItem(Icons.Rounded.Deselect, "Block element") { dismiss(); c.startPicker() }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = dismiss) { Text("Close") } },
        )
    }

    c.permissionPrompt?.let { p ->
        val host = Uri.parse(p.origin).host ?: p.origin
        val (what, perms) = when (p) {
            is SitePermission.Geo -> "your location" to arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            is SitePermission.Media -> {
                val res = p.request.resources
                val cam = PermissionRequest.RESOURCE_VIDEO_CAPTURE in res
                val mic = PermissionRequest.RESOURCE_AUDIO_CAPTURE in res
                val label = listOfNotNull(if (cam) "camera" else null, if (mic) "microphone" else null).joinToString(" and ").ifBlank { "protected media" }
                "your $label" to listOfNotNull(if (cam) Manifest.permission.CAMERA else null, if (mic) Manifest.permission.RECORD_AUDIO else null).toTypedArray()
            }
        }
        fun answer(allow: Boolean) {
            c.permissionPrompt = null
            val finish = { granted: Boolean ->
                when (p) {
                    is SitePermission.Geo -> p.callback.invoke(p.origin, granted, false)
                    is SitePermission.Media -> if (granted) {
                        val allowed = p.request.resources.filter {
                            it == PermissionRequest.RESOURCE_VIDEO_CAPTURE || it == PermissionRequest.RESOURCE_AUDIO_CAPTURE ||
                                it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
                        }.toTypedArray()
                        if (allowed.isEmpty()) p.request.deny() else p.request.grant(allowed)
                    } else p.request.deny()
                }
            }
            if (!allow) finish(false)
            else if (perms.isEmpty()) finish(true)
            else c.activity.requestPermissions(perms) { finish(it) }
        }
        AlertDialog(
            onDismissRequest = { answer(false) },
            icon = { Icon(when (p) { is SitePermission.Geo -> Icons.Rounded.LocationOn; else -> Icons.Rounded.Videocam }, null) },
            title = { Text("Allow $host to use $what?") },
            confirmButton = { TextButton(onClick = { answer(true) }) { Text("Allow") } },
            dismissButton = { TextButton(onClick = { answer(false) }) { Text("Block") } },
        )
    }
}

@Composable
private fun CtxItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onClick() }.padding(vertical = 11.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(14.dp))
        Text(label, fontSize = 15.sp)
    }
}

// ------------------------------------------------------------------ reader mode

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ReaderView(content: ReaderContent, onClose: () -> Unit) {
    val dark = LocalGlass.current.dark
    var night by remember { mutableStateOf(dark) }
    var zoom by remember { mutableIntStateOf(100) }
    var sans by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    val accentHex = String.format("#%06X", 0xFFFFFF and accent.toArgb())
    val html = remember(content, night, sans) { Scripts.readerHtml(content.title, content.site, content.html, night, accentHex, sans) }
    val bg = if (night) Color(0xFF121214) else Color(0xFFFAF8F3)
    Box(Modifier.fillMaxSize().background(bg)) {
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = false
                    webViewClient = com.nymbrows.browser.browser.RendererSafeClient()
                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                }
            },
            // v1.5.3: the reader's WebView is destroyed when the reader closes (it used to stay alive).
            onRelease = { wv -> runCatching { (wv.parent as? android.view.ViewGroup)?.removeView(wv); wv.destroy() } },
            update = { wv ->
                if (wv.tag != html) { wv.tag = html; wv.loadDataWithBaseURL(content.baseUrl, html, "text/html", "utf-8", null) }
                wv.settings.textZoom = zoom
            },
            modifier = Modifier.fillMaxSize().safeTopPadding(),
        )
        Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp)
                .clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.95f)).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BarIcon(Icons.Rounded.Close, "Close reader") { onClose() }
            BarIcon(Icons.Rounded.TextDecrease, "Smaller text") { zoom = (zoom - 10).coerceAtLeast(70) }
            BarIcon(Icons.Rounded.TextIncrease, "Larger text") { zoom = (zoom + 10).coerceAtMost(200) }
            BarIcon(if (night) Icons.Rounded.LightMode else Icons.Rounded.DarkMode, "Theme") { night = !night }
            BarIcon(Icons.Rounded.FontDownload, if (sans) "Serif font" else "Sans-serif font") { sans = !sans }
        }
    }
}
