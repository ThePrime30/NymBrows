@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.nymbrows.browser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nymbrows.browser.NymApp
import com.nymbrows.browser.browser.BrowserController
import com.nymbrows.browser.core.SearchEngines
import com.nymbrows.browser.core.UrlUtil
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import com.nymbrows.browser.core.GlassStyle
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Floating toolbars. They always overlay the page (the WebView never changes size because of them);
 * showing/hiding only moves them by placement offset + alpha, driven by [shown] (0 = hidden, 1 = shown),
 * which is read only inside layout/draw lambdas so the animation never recomposes anything.
 */
@Composable
fun Toolbars(
    c: BrowserController, haze: HazeState, top: Boolean, shown: State<Float>,
    onEdit: () -> Unit, onTabs: () -> Unit, onMenu: () -> Unit, onShield: () -> Unit, onMedia: () -> Unit,
) {
    val tab = c.current ?: return
    // Recompose only when crossing fully-hidden, so hidden bars stop drawing (and stop blurring).
    val present by remember { derivedStateOf { shown.value > 0.001f } }
    if (!present) return
    val clear = LocalGlass.current.style == GlassStyle.CLEAR
    CompositionLocalProvider(LocalGlassLegibility provides clear) {
        Box(Modifier.fillMaxSize()) {
            if (top) {
                // Top mode: a floating address pill at the top, separate round buttons at the bottom.
                Box(Modifier.align(Alignment.TopCenter).barSlide(shown, -1)) {
                    Box(Modifier.safeTopPadding().padding(horizontal = 12.dp, vertical = 6.dp)) {
                        AddressPill(c, haze, Modifier.fillMaxWidth().height(PieceSize), onEdit, onShield, onMedia, onTabs, showReload = true)
                    }
                }
                Box(Modifier.align(Alignment.BottomCenter).barSlide(shown, 1)) {
                    Row(
                        Modifier.navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp).fillMaxWidth().height(PieceSize),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        GlassCircleButton(haze, Icons.AutoMirrored.Rounded.ArrowBack, "Back", enabled = tab.canGoBack || !tab.showHome, onLong = { c.goForward() }) { c.goBack() }
                        GlassCircleButton(haze, Icons.AutoMirrored.Rounded.ArrowForward, "Forward", enabled = tab.canGoForward) { c.goForward() }
                        GlassCircleButton(haze, Icons.Rounded.Home, "Home") { c.goHome() }
                        GlassPiece(haze, CircleShape, Modifier.size(PieceSize), onClick = onTabs, onLong = { c.newTab() }) { TabCountBadge(c) }
                        Box { GlassCircleButton(haze, Icons.Rounded.MoreHoriz, "Menu") { onMenu() }; DownloadRing(Modifier.matchParentSize()) }
                    }
                }
            } else {
                // Bottom mode (liquid-glass style): round Back | address pill with tab badge | round More.
                Box(Modifier.align(Alignment.BottomCenter).barSlide(shown, 1)) {
                    Row(
                        Modifier.navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp).fillMaxWidth().height(PieceSize),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        GlassCircleButton(haze, Icons.AutoMirrored.Rounded.ArrowBack, "Back (long-press: Forward)", enabled = tab.canGoBack || !tab.showHome,
                            onLong = { c.goForward() }) { c.goBack() }
                        AddressPill(c, haze, Modifier.weight(1f).fillMaxHeight(), onEdit, onShield, onMedia, onTabs, showReload = false)
                        Box { GlassCircleButton(haze, Icons.Rounded.MoreHoriz, "Menu") { onMenu() }; DownloadRing(Modifier.matchParentSize()) }
                    }
                }
            }
        }
    }
}

/** Height of every floating glass piece (round buttons and the address pill). */
val PieceSize = 56.dp

/**
 * One floating "liquid glass" piece: the user's glass style (Clear / Light frost / Frosted), a 1dp light
 * rim, a soft shadow and a press-scale animation. Scale is applied in the draw layer only (no relayout).
 */
@Composable
fun GlassPiece(
    haze: HazeState, shape: Shape, modifier: Modifier = Modifier,
    enabled: Boolean = true, onLong: (() -> Unit)? = null, onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) 0.92f else 1f, spring(dampingRatio = 0.55f, stiffness = 600f), label = "press")
    val dark = LocalGlass.current.dark
    val rim = if (dark) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.85f)
    Box(
        modifier
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .shadow(8.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.18f), spotColor = Color.Black.copy(alpha = 0.22f))
            .glass(haze, shape, 1.3f, kind = GlassKind.BAR)
            .border(1.dp, Brush.verticalGradient(listOf(rim, rim.copy(alpha = rim.alpha * 0.25f))), shape)
            .then(
                if (onClick != null) Modifier.combinedClickable(interactionSource = interaction, indication = ripple(), enabled = enabled, onLongClick = onLong, onClick = onClick)
                else Modifier
            ),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@Composable
private fun GlassCircleButton(haze: HazeState, icon: ImageVector, desc: String, enabled: Boolean = true, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    GlassPiece(haze, CircleShape, Modifier.size(PieceSize), enabled = enabled, onLong = onLong, onClick = onClick) {
        GlassIcon(icon, desc, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.35f), modifier = Modifier.size(26.dp))
    }
}

/** Slides a bar off-screen (dir -1 = up, 1 = down) by placement offset only; no measure, no recomposition. */
private fun Modifier.barSlide(shown: State<Float>, dir: Int): Modifier = this
    .offset { IntOffset(0, (dir * (1f - shown.value) * 170.dp.toPx()).roundToInt()) }
    .graphicsLayer { alpha = (shown.value * 1.4f).coerceIn(0f, 1f) }

@Composable
fun BarIcon(icon: ImageVector, desc: String, enabled: Boolean = true, tint: Color = Color.Unspecified, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val col = if (tint != Color.Unspecified) tint else MaterialTheme.colorScheme.onSurface
    Box(
        Modifier.size(46.dp).clip(CircleShape)
            .combinedClickable(enabled = enabled, onLongClick = onLong, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        GlassIcon(icon, desc, tint = col.copy(alpha = if (enabled) 1f else 0.35f), modifier = Modifier.size(24.dp))
    }
}

@Composable
fun AddressPill(
    c: BrowserController, haze: HazeState?, modifier: Modifier,
    onEdit: () -> Unit, onShield: () -> Unit, onMedia: () -> Unit, onTabs: () -> Unit, showReload: Boolean,
) {
    val tab = c.current ?: return
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    val inner: @Composable BoxScope.() -> Unit = {
        Row(Modifier.fillMaxSize().padding(start = 4.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            // Left: shield (with blocked count) on a web page, a search icon otherwise.
            if (!tab.showHome) ShieldButton(c, onShield)
            else Box(Modifier.size(42.dp).clip(CircleShape).clickable { onEdit() }, contentAlignment = Alignment.Center) {
                GlassIcon(Icons.Rounded.Search, "Search", tint = cs.onSurfaceVariant, modifier = Modifier.size(22.dp))
            }
            Row(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(50)).clickable { onEdit() }.padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (tab.incognito) {
                    GlassIcon(Icons.Rounded.VisibilityOff, null, tint = cs.primary, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                }
                if (!tab.showHome && tab.isSecure) {
                    GlassIcon(Icons.Rounded.Lock, null, tint = if (LocalGlassLegibility.current) cs.onSurface else cs.onSurfaceVariant, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    if (tab.showHome) "Search or type URL" else (UrlUtil.host(tab.url) ?: UrlUtil.display(tab.url)),
                    color = if (tab.showHome) cs.onSurfaceVariant else cs.onSurface,
                    style = legibleText(),
                    fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (tab.showHome) FontWeight.Normal else FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
            }
            if (!tab.showHome && tab.media.isNotEmpty()) {
                BadgedBox(badge = { Badge(containerColor = cs.tertiary) { Text("${tab.media.size}") } }, modifier = Modifier.padding(end = 6.dp)) {
                    Icon(Icons.Rounded.Download, "Media on page", Modifier.size(22.dp).clip(CircleShape).clickable { onMedia() }, tint = cs.tertiary)
                }
            }
            if (showReload && !tab.showHome) {
                if (tab.loading) BarIcon(Icons.Rounded.Close, "Stop") { c.stop() }
                else BarIcon(Icons.Rounded.Refresh, "Reload") { c.reload() }
            }
            if (!showReload) {
                // Tab count badge: tap = tab switcher, long-press = new tab.
                Box(
                    Modifier.size(42.dp).clip(CircleShape).combinedClickable(onLongClick = { c.newTab() }, onClick = onTabs),
                    contentAlignment = Alignment.Center,
                ) { TabCountBadge(c) }
            }
        }
        if (tab.loading && !tab.showHome) {
            LinearProgressIndicator(
                progress = { tab.progress / 100f },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 22.dp).height(2.dp).clip(RoundedCornerShape(1.dp)),
                trackColor = Color.Transparent,
            )
        }
    }
    if (haze != null) GlassPiece(haze, shape, modifier, content = inner)
    else Box(modifier.clip(shape).background(cs.onSurface.copy(alpha = 0.07f)), content = inner)
}

/** Small rounded-square badge with the number of open tabs (accent tint in incognito). */
@Composable
private fun TabCountBadge(c: BrowserController) {
    val count = c.tabs.size
    val inc = c.current?.incognito == true
    val clearBar = LocalGlassLegibility.current
    val stroke = if (inc) Color(0xFFB69CFF) else if (clearBar) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f) else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        Modifier.size(26.dp).clip(RoundedCornerShape(8.dp))
            .background(if (inc) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else Color.Transparent),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
            drawRoundRect(
                color = stroke,
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(8.dp.toPx()),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()),
            )
        }
        Text(if (count > 99) ":D" else "$count", fontSize = 12.sp, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface, style = legibleText())
    }
}

@Composable
private fun ShieldButton(c: BrowserController, onShield: () -> Unit) {
    val tab = c.current ?: return
    val cs = MaterialTheme.colorScheme
    val on = tab.shieldOn && (c.settings.adBlock || c.settings.trackerBlock)
    Box(Modifier.size(42.dp).clip(CircleShape).clickable { onShield() }, contentAlignment = Alignment.Center) {
        BadgedBox(badge = {
            if (on && tab.blockedTotal > 0) Badge(containerColor = cs.primary, contentColor = cs.onPrimary) {
                Text(if (tab.blockedTotal > 99) "99+" else "${tab.blockedTotal}", fontSize = 9.sp)
            }
        }) {
            GlassIcon(if (on) Icons.Rounded.Shield else Icons.Rounded.RemoveModerator, "Shield",
                tint = if (on) cs.primary else cs.onSurfaceVariant, modifier = Modifier.size(22.dp))
        }
    }
}

// ------------------------------------------------------------------ address editor

private data class Suggestion(val text: String, val url: String?, val kind: Int) // 0 search, 1 history, 2 bookmark, 3 clipboard

@Composable
fun AddressEditor(c: BrowserController, app: NymApp, haze: HazeState, top: Boolean, onDone: () -> Unit) {
    val tab = c.current
    val initial = if (tab == null || tab.showHome) "" else tab.url ?: ""
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    val cs = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val clip = remember { clipboard.getText()?.text?.takeIf { it.length in 4..2000 } }
    var remote by remember { mutableStateOf<List<String>>(emptyList()) }
    val q = value.text.trim()
    val typed = q != initial

    LaunchedEffect(Unit) { delay(60); runCatching { focus.requestFocus() } }
    LaunchedEffect(q) {
        if (!app.settings.searchSuggestions || q.length < 2 || !typed || tab?.incognito == true) { remote = emptyList(); return@LaunchedEffect }
        delay(180)
        remote = withContext(Dispatchers.IO) { SearchEngines.suggestions(app.settings, q) }
    }

    val local = remember(q) {
        if (q.isBlank() || !typed) emptyList() else {
            val lq = q.lowercase()
            val b = app.bookmarks.items.asSequence().filter { it.title.lowercase().contains(lq) || it.url.lowercase().contains(lq) }
                .take(3).map { Suggestion(it.title, it.url, 2) }
            val h = app.history.items.asSequence().filter { it.title.lowercase().contains(lq) || it.url.lowercase().contains(lq) }
                .distinctBy { it.url }.take(4).map { Suggestion(it.title, it.url, 1) }
            (b + h).distinctBy { it.url }.toList()
        }
    }
    val items = buildList {
        if (!typed && clip != null) add(Suggestion(clip, null, 3))
        addAll(local)
        remote.forEach { add(Suggestion(it, null, 0)) }
    }

    fun go(text: String) { c.submit(text); onDone() }

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)).clickable(interactionSource = null, indication = null) { onDone() }) {
        Column(
            Modifier.align(if (top) Alignment.TopCenter else Alignment.BottomCenter)
                .then(if (top) Modifier.safeTopPadding() else Modifier.navigationBarsPadding().imePadding())
                .padding(10.dp).fillMaxWidth()
                .glass(haze, glassShape(1.2f), 1.3f)
                .clickable(interactionSource = null, indication = null) {}
                .padding(8.dp),
        ) {
            val list = @Composable {
                LazyColumn(Modifier.heightIn(max = 380.dp), reverseLayout = !top) {
                    items(items) { sgg ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .clickable { go(sgg.url ?: sgg.text) }.padding(horizontal = 10.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                when (sgg.kind) { 1 -> Icons.Rounded.History; 2 -> Icons.Rounded.Bookmark; 3 -> Icons.Rounded.ContentPaste; else -> Icons.Rounded.Search },
                                null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(if (sgg.kind == 3) "Paste and go" else sgg.text, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
                                if (sgg.url != null || sgg.kind == 3) Text(UrlUtil.display(sgg.url ?: sgg.text), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    fontSize = 12.sp, color = cs.onSurfaceVariant)
                            }
                            if (sgg.kind == 0) Icon(Icons.Rounded.NorthWest, "Fill", tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(32.dp).clip(CircleShape).clickable {
                                    value = TextFieldValue(sgg.text + " ", TextRange(sgg.text.length + 1))
                                }.padding(6.dp))
                        }
                    }
                }
            }
            if (!top) list()
            Row(
                Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(50)).background(cs.onSurface.copy(alpha = 0.08f)).padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, null, tint = cs.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                BasicTextField(
                    value = value, onValueChange = { value = it }, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
                    cursorBrush = SolidColor(cs.primary),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onGo = { if (q.isNotEmpty()) go(q) }),
                    modifier = Modifier.weight(1f).focusRequester(focus),
                    decorationBox = { inner ->
                        if (value.text.isEmpty()) Text("Search with ${SearchEngines.current(app.settings).name} or type URL", color = cs.onSurfaceVariant, maxLines = 1)
                        inner()
                    },
                )
                if (value.text.isNotEmpty()) BarIcon(Icons.Rounded.Close, "Clear") { value = TextFieldValue("") }
            }
            if (top) list()
        }
    }
}

// ------------------------------------------------------------------ find in page

@Composable
fun FindBar(c: BrowserController, haze: HazeState) {
    var q by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(60); runCatching { focus.requestFocus() } }
    Row(
        Modifier.safeTopPadding().padding(10.dp).fillMaxWidth().height(56.dp).glass(haze, glassShape(1.3f), 1.3f).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = q, onValueChange = { q = it; c.find(it) }, singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { c.findNext(true) }),
            modifier = Modifier.weight(1f).focusRequester(focus),
            decorationBox = { inner -> if (q.isEmpty()) Text("Find in page", color = MaterialTheme.colorScheme.onSurfaceVariant); inner() },
        )
        if (q.isNotEmpty()) Text(if (c.findMatches == 0) "0/0" else "${c.findOrdinal + 1}/${c.findMatches}",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        BarIcon(Icons.Rounded.KeyboardArrowUp, "Previous") { c.findNext(false) }
        BarIcon(Icons.Rounded.KeyboardArrowDown, "Next") { c.findNext(true) }
        BarIcon(Icons.Rounded.Close, "Close") { c.closeFind() }
    }
}

@Composable
fun Favicon(bitmap: androidx.compose.ui.graphics.ImageBitmap?, label: String, size: androidx.compose.ui.unit.Dp = 20.dp) {
    if (bitmap != null) {
        Image(bitmap, null, Modifier.size(size).clip(RoundedCornerShape(5.dp)))
    } else LetterIcon(label, size)
}

@Composable
fun LetterIcon(label: String, size: androidx.compose.ui.unit.Dp) {
    val letter = label.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar() ?: '•'
    val hue = (label.hashCode() and 0x7fffffff) % 360
    val col = Color.hsv(hue.toFloat(), 0.55f, 0.85f)
    Box(Modifier.size(size).clip(CircleShape).background(col.copy(alpha = 0.9f)), contentAlignment = Alignment.Center) {
        Text(letter.toString(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.45f).sp)
    }
}
