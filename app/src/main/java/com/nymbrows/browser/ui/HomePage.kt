@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.nymbrows.browser.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nymbrows.browser.NymApp
import com.nymbrows.browser.browser.BrowserController
import com.nymbrows.browser.core.Favicons
import com.nymbrows.browser.core.SearchEngines
import com.nymbrows.browser.core.SpeedDial
import com.nymbrows.browser.core.UrlUtil

@Composable
fun HomePage(c: BrowserController, app: NymApp, onSearchClick: () -> Unit, bottomInset: Dp, topPad: Dp = 0.dp) {
    val cs = MaterialTheme.colorScheme
    val incognito = c.current?.incognito == true
    var editing by remember { mutableStateOf<SpeedDial?>(null) }
    var adding by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(cs.background).background(auroraBrush())) {
        // soft orbs for the glass to refract
        Box(Modifier.offset((-80).dp, 40.dp).size(260.dp).clip(CircleShape)
            .background(Brush.radialGradient(listOf(cs.primary.copy(alpha = 0.35f), Color.Transparent))))
        Box(Modifier.align(Alignment.BottomEnd).offset(60.dp, (-120).dp).size(300.dp).clip(CircleShape)
            .background(Brush.radialGradient(listOf(cs.tertiary.copy(alpha = 0.28f), Color.Transparent))))

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).safeTopPadding().padding(top = topPad).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = bottomInset),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(64.dp))
            if (incognito) {
                Icon(Icons.Rounded.VisibilityOff, null, tint = cs.primary, modifier = Modifier.size(44.dp))
                Spacer(Modifier.height(10.dp))
                Text("Incognito tab", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (c.incognitoIsolated) "Pages you visit here won't be saved to history. Cookies and site data live in a separate profile and are erased when you close all incognito tabs."
                    else "Pages you visit here won't be saved to history, cache is disabled and third-party cookies are blocked. This device's WebView doesn't support isolated profiles, so first-party cookies are shared with normal tabs.",
                    textAlign = TextAlign.Center, color = cs.onSurfaceVariant, fontSize = 14.sp,
                )
            } else if (app.settings.showHomeLogo) {
                if (app.settings.showHomeMark) {
                    NymMark(64.dp)
                    Spacer(Modifier.height(14.dp))
                }
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.Light)) { append("Nym") }
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = cs.primary)) { append("Brows") }
                    },
                    fontSize = 40.sp, letterSpacing = (-1).sp,
                )
            }
            Spacer(Modifier.height(28.dp))
            Row(
                Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(50))
                    .background(cs.surfaceContainerHigh.copy(alpha = 0.75f))
                    .clickable { onSearchClick() }.padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, null, tint = cs.primary)
                Spacer(Modifier.width(12.dp))
                Text("Search ${SearchEngines.current(app.settings).name} or type URL", color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(30.dp))

            // speed dial grid (4 per row)
            val tiles = app.speedDial.items
            val rows = (tiles.size + 1 + 3) / 4
            for (r in 0 until rows) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    for (col in 0 until 4) {
                        val idx = r * 4 + col
                        Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                            when {
                                idx < tiles.size -> {
                                    val t = tiles[idx]
                                    DialTile(t.title, onClick = { c.submit(t.url) }, onLong = { editing = t }) { SiteIcon(t.url, t.title.ifBlank { t.url }, 52.dp, app.settings.showSiteLogos) }
                                }
                                idx == tiles.size -> DialTile("Add", onClick = { adding = true }, onLong = {}) {
                                    Box(Modifier.size(52.dp).clip(CircleShape).background(cs.onSurface.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Rounded.Add, "Add shortcut", tint = cs.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }

            if (!incognito) {
                Spacer(Modifier.height(10.dp))
                val total = app.settings.totalBlocked
                Row(
                    Modifier.clip(RoundedCornerShape(50)).background(cs.primary.copy(alpha = 0.12f)).padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Shield, null, tint = cs.primary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("$total ads & trackers blocked", fontSize = 13.sp, color = cs.onSurface)
                }
                val recent = app.history.items.distinctBy { Favicons.key(it.url) ?: it.url }.take(4)
                if (recent.isNotEmpty()) {
                    Spacer(Modifier.height(26.dp))
                    Text("Recently visited", style = MaterialTheme.typography.titleSmall, color = cs.onSurfaceVariant, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    recent.forEach { h ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { c.submit(h.url) }.padding(vertical = 10.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SiteIcon(h.url, h.title, 28.dp, app.settings.showSiteLogos)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(h.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                                Text(UrlUtil.host(h.url) ?: "", maxLines = 1, fontSize = 12.sp, color = cs.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (adding || editing != null) {
        val e = editing
        SpeedDialDialog(
            initialTitle = e?.title ?: "", initialUrl = e?.url ?: "",
            isEdit = e != null,
            onDismiss = { adding = false; editing = null },
            onDelete = { e?.let { app.speedDial.remove(it) }; editing = null },
            onSave = { t, u ->
                val url = if (u.startsWith("http")) u else "https://$u"
                if (e != null) app.speedDial.update(e.copy(title = t.ifBlank { UrlUtil.host(url) ?: url }, url = url))
                else app.speedDial.add(t.ifBlank { UrlUtil.host(url) ?: url }, url)
                adding = false; editing = null
            },
        )
    }
}

@Composable
private fun DialTile(label: String, onClick: () -> Unit, onLong: () -> Unit, icon: @Composable () -> Unit) {
    Column(
        Modifier.width(76.dp).clip(RoundedCornerShape(16.dp)).combinedClickable(onClick = onClick, onLongClick = onLong).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        icon()
        Spacer(Modifier.height(6.dp))
        Text(label, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
fun SpeedDialDialog(
    initialTitle: String, initialUrl: String, isEdit: Boolean,
    onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (String, String) -> Unit,
) {
    var title by remember { mutableStateOf(initialTitle) }
    var url by remember { mutableStateOf(initialUrl) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isEdit) "Edit shortcut" else "Add shortcut") },
        text = {
            Column {
                OutlinedTextField(title, { title = it }, label = { Text("Name") }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(url, { url = it }, label = { Text("URL") }, singleLine = true)
            }
        },
        confirmButton = { TextButton(enabled = url.isNotBlank(), onClick = { onSave(title.trim(), url.trim()) }) { Text("Save") } },
        dismissButton = {
            Row {
                if (isEdit) TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/**
 * Site logo in a circle on a neutral surface. Uses bundled / cached / fetched-once icons from [Favicons];
 * falls back to a letter circle (based on the site's real name, e.g. "Y" for m.youtube.com) while loading,
 * offline, or when logos are turned off.
 */
@Composable
fun SiteIcon(url: String, title: String, size: Dp, showLogos: Boolean) {
    val key = remember(url) { Favicons.key(url) }
    if (showLogos && key != null) {
        LaunchedEffect(key) { Favicons.request(url) }
        val img = Favicons.peek(key)
        if (img != null) {
            val fullBleed = remember(img) { opaqueCorners(img) }
            val cs = MaterialTheme.colorScheme
            val dark = LocalGlass.current.dark
            Box(
                Modifier.size(size).clip(CircleShape)
                    .background(if (dark) Color(0xFFF2F2F5) else Color.White)
                    .border(0.8.dp, cs.outlineVariant.copy(alpha = if (dark) 0.25f else 0.6f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    img, null,
                    Modifier.size(if (fullBleed) size else size * 0.62f).clip(if (fullBleed) CircleShape else RoundedCornerShape(size * 0.12f)),
                    contentScale = ContentScale.Crop, filterQuality = FilterQuality.High,
                )
            }
            return
        }
    }
    LetterIcon(Favicons.label(url, title.ifBlank { url }).replaceFirstChar { it.uppercaseChar() }, size)
}

/** Icons whose corners are opaque (square app-style logos) are drawn edge-to-edge inside the circle. */
private fun opaqueCorners(img: ImageBitmap): Boolean = runCatching {
    val b = img.asAndroidBitmap()
    val w = b.width - 1; val h = b.height - 1
    val inset = (b.width * 0.04f).toInt()
    listOf(b.getPixel(inset, inset), b.getPixel(w - inset, inset), b.getPixel(inset, h - inset), b.getPixel(w - inset, h - inset))
        .all { (it ushr 24) > 200 }
}.getOrDefault(false)
