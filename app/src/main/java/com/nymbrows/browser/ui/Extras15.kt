package com.nymbrows.browser.ui

import android.view.Choreographer
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nymbrows.browser.R
import com.nymbrows.browser.browser.BrowserController
import com.nymbrows.browser.core.DisplayRate
import com.nymbrows.browser.core.GlassStyle
import com.nymbrows.browser.core.Settings
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild
import kotlin.math.abs
import kotlin.math.roundToInt

/** Picture-in-picture needs Android 8.0 (API 26): the Float buttons are hidden below that. */
val pipAvailable: Boolean get() = android.os.Build.VERSION.SDK_INT >= 26

/** WebResourceRequest.isRedirect exists from API 24. */
fun android.webkit.WebResourceRequest.isRedirectCompat(): Boolean = android.os.Build.VERSION.SDK_INT >= 24 && isRedirect

// ------------------------------------------------------------------ liquid glass for media pills

/**
 * Dark "liquid glass" for pills that carry white icons over video (video toolbar, media pills).
 * Follows the Glass style: Clear = no blur, a whisper of smoke; Light frost = gentle blur; Frosted =
 * strong blur. Real blur (RenderEffect via Haze) on Android 12+, a translucent smoke tint otherwise
 * or while blur is paused for scrolling. Always a thin light rim with a brighter top highlight.
 */
@Composable
fun Modifier.smokeGlass(state: HazeState, shape: Shape): Modifier {
    val g = LocalGlass.current
    val i = g.intensity
    val paused = LocalBlurPaused.current.value
    val rim = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.05f)))
    val sheen = Brush.verticalGradient(0f to Color.White.copy(alpha = 0.16f), 0.45f to Color.White.copy(alpha = 0.03f), 1f to Color.Transparent)
    val base = this.clip(shape)
    val body = when {
        g.style == GlassStyle.CLEAR -> base.background(Color.Black.copy(alpha = 0.14f + 0.14f * i), shape)
        blurSupported && !paused -> {
            val light = g.style == GlassStyle.LIGHT
            base.hazeChild(state, HazeStyle(
                backgroundColor = Color.Black,
                tint = HazeTint(Color.Black.copy(alpha = if (light) 0.18f + 0.12f * i else 0.30f + 0.18f * i)),
                blurRadius = (if (light) 6f + 8f * i else 16f + 18f * i).dp,
                noiseFactor = 0f,
                fallbackTint = HazeTint(Color.Black.copy(alpha = 0.5f)),
            ))
        }
        else -> base.background(Color.Black.copy(alpha = if (g.style == GlassStyle.LIGHT) 0.38f + 0.12f * i else 0.52f + 0.14f * i), shape)
    }
    return body.background(sheen, shape).border(0.8.dp, rim, shape)
}

/** White icon with a soft dark shadow so it reads on any video frame through clear glass. */
@Composable
fun ShadowIcon(icon: ImageVector, desc: String?, modifier: Modifier = Modifier, tint: Color = Color.White) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Icon(icon, null,
            Modifier.matchParentSize().graphicsLayer { translationY = 1.2f * density }
                .then(if (blurSupported) Modifier.blur(2.dp, BlurredEdgeTreatment.Unbounded) else Modifier),
            tint = Color.Black.copy(alpha = 0.45f))
        Icon(icon, desc, Modifier.matchParentSize(), tint = tint)
    }
}

// ------------------------------------------------------------------ Google sign-in fallback

@Composable
fun GoogleBlockedBanner(modifier: Modifier = Modifier, onSystem: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.widthIn(max = 520.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(cs.surfaceContainerHigh).border(0.8.dp, cs.outlineVariant, RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Text("Google blocked sign-in in this browser", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Text("Google refuses some embedded browser engines. You can finish signing in with your phone's own browser.",
            fontSize = 12.sp, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        FilledTonalButton(onClick = onSystem, modifier = Modifier.align(Alignment.End)) {
            Icon(Icons.Rounded.Shield, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Sign in with Google via the system")
        }
    }
}

// ------------------------------------------------------------------ FPS overlay

/**
 * Frames per second, counted with Choreographer callbacks (the frames the display delivers to the app;
 * main-thread stalls show up as drops). Updates twice a second; only this tiny label recomposes.
 */
@Composable
fun FpsOverlay(modifier: Modifier = Modifier) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var fps by remember { mutableIntStateOf(0) }
    var hz by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val ch = Choreographer.getInstance()
        var frames = 0
        var start = 0L
        var active = true
        val cb = object : Choreographer.FrameCallback {
            override fun doFrame(t: Long) {
                if (!active) return
                if (start == 0L) start = t
                frames++
                val el = t - start
                if (el >= 500_000_000L) {
                    fps = (frames * 1_000_000_000.0 / el).roundToInt()
                    hz = (ctx as? android.app.Activity)?.let { DisplayRate.currentHz(it) } ?: 0
                    frames = 0; start = t
                }
                ch.postFrameCallback(this)
            }
        }
        ch.postFrameCallback(cb)
        onDispose { active = false; ch.removeFrameCallback(cb) }
    }
    Text(
        "$fps fps · $hz Hz",
        modifier.clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 7.dp, vertical = 3.dp),
        color = if (hz > 0 && fps < hz * 0.85f) Color(0xFFFFB347) else Color(0xFF7CFFA0),
        fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium,
    )
}

// ------------------------------------------------------------------ edge handle (Hide bars)

/**
 * Small glass tab on the screen edge while the bars are hidden. Tap it or swipe it inward to bring the
 * bars back; drag it up/down to move it (position remembered). It is an overlay: the page never moves.
 * Its track stops well above the bottom so it never sits on the video pill or the media bar.
 */
@Composable
fun EdgeHandle(s: Settings, onRestore: () -> Unit) {
    val right = s.handleRight
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        val handleH = 64.dp
        val topGap = 72.dp
        val bottomGap = 168.dp
        val track = (maxHeight - topGap - bottomGap - handleH).coerceAtLeast(0.dp)
        val trackPx = with(density) { track.toPx() }
        val inwardMax = with(density) { 28.dp.toPx() }
        var y by remember { mutableFloatStateOf(s.handleY.coerceIn(0f, 1f)) }
        var pull by remember { mutableFloatStateOf(0f) }
        Box(
            Modifier.align(if (right) Alignment.TopEnd else Alignment.TopStart)
                .offset { IntOffset(((if (right) -1 else 1) * pull).roundToInt(), (topGap.toPx() + trackPx * y).roundToInt()) }
                .size(34.dp, handleH)
                .pointerInput(right) { detectTapGestures { onRestore() } }
                .pointerInput(right, trackPx) {
                    var dx = 0f
                    var vertical: Boolean? = null
                    detectDragGestures(
                        onDragStart = { dx = 0f; vertical = null },
                        onDragEnd = {
                            if (vertical == false && pull >= inwardMax * 0.8f) onRestore()
                            else s.handleY = y
                            pull = 0f
                        },
                        onDragCancel = { pull = 0f; s.handleY = y },
                    ) { change, d ->
                        change.consume()
                        dx += d.x
                        if (vertical == null && (abs(d.x) > 1f || abs(d.y) > 1f)) vertical = abs(d.y) > abs(d.x)
                        if (vertical == true) {
                            if (trackPx > 0f) y = (y + d.y / trackPx).coerceIn(0f, 1f)
                        } else {
                            val inward = if (right) -dx else dx
                            pull = inward.coerceIn(0f, inwardMax * 1.4f)
                        }
                    }
                },
            contentAlignment = if (right) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            val shape = if (right) RoundedCornerShape(topStart = 50f, bottomStart = 50f) else RoundedCornerShape(topEnd = 50f, bottomEnd = 50f)
            Box(
                Modifier.alpha(s.handleOpacity.coerceIn(0.15f, 1f))
                    .size(14.dp, 52.dp)
                    .clip(shape)
                    .background(Color.Black.copy(alpha = 0.22f), shape)
                    .background(Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.10f))), shape)
                    .border(0.8.dp, Color.White.copy(alpha = 0.45f), shape),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(2.5.dp, 18.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.85f)))
            }
        }
    }
}

// ------------------------------------------------------------------ Settings › Display

@Composable
fun DisplaySettings(c: BrowserController, s: Settings) {
    val cs = MaterialTheme.colorScheme
    val rates = remember { DisplayRate.rates(c.activity) }
    var custom by remember { mutableStateOf(false) }
    Text("Refresh rate", fontSize = 13.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
    val apply: (String) -> Unit = { v -> s.refreshRate = v; c.activity.applyRefreshRate() }
    val cur = s.refreshRate
    RateRow("Auto (system)", "The system picks the rate (saves battery)", cur == "auto") { apply("auto") }
    RateRow("Max available", rates.maxOrNull()?.let { "$it Hz on this screen" }, cur == "max") { apply("max") }
    rates.forEach { r -> RateRow("$r Hz", null, cur.toFloatOrNull()?.roundToInt() == r && rates.contains(cur.toFloatOrNull()?.roundToInt())) { apply(r.toString()) } }
    val customVal = cur.toFloatOrNull()?.roundToInt()?.takeIf { it !in rates }
    RateRow("Custom…", customVal?.let { v ->
        val snapped = DisplayRate.nearest(c.activity, v.toFloat())?.rate?.roundToInt()
        "$v Hz requested · runs at $snapped Hz"
    } ?: "Type a rate; it snaps to the nearest mode", customVal != null) { custom = true }
    Text("Supported by this screen: ${rates.joinToString(" · ") { "$it Hz" }.ifBlank { "unknown" }}. The screen can only run modes it supports; some phones also cap apps below their top rate (battery saver, OEM limits).",
        fontSize = 12.sp, color = cs.onSurfaceVariant)
    SwitchRow("Show FPS", "Small frame-rate counter in the corner, to check smoothness", s.showFps) { s.showFps = it }
    SwitchRow("Pause blur while scrolling", "Bars switch to a tint while the home page scrolls. On web pages bars always use the tint, for stability", s.pauseBlurOnScroll) { s.pauseBlurOnScroll = it; c.applyScrollSettingsAll() }

    if (custom) {
        var text by remember { mutableStateOf(customVal?.toString() ?: "") }
        val v = text.toFloatOrNull()
        val snapped = v?.let { DisplayRate.nearest(c.activity, it)?.rate?.roundToInt() }
        AlertDialog(
            onDismissRequest = { custom = false },
            title = { Text("Custom refresh rate") },
            text = {
                Column {
                    OutlinedTextField(text, { t -> text = t.filter { it.isDigit() || it == '.' }.take(6) }, singleLine = true,
                        label = { Text("Hz") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    Spacer(Modifier.height(8.dp))
                    Text(if (snapped != null) "This screen will run at $snapped Hz (nearest supported mode)." else "Supported: ${rates.joinToString(", ")} Hz",
                        fontSize = 12.sp, color = cs.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(enabled = v != null && v > 0f, onClick = { apply(text.trim()); custom = false }) { Text("Apply") } },
            dismissButton = { TextButton(onClick = { custom = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun RateRow(title: String, sub: String?, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onClick() }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp)
            if (sub != null) Text(sub, fontSize = 12.sp, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
fun EdgeHandleSettings(s: Settings) {
    val cs = MaterialTheme.colorScheme
    Text("Edge handle (⋯ › Hide bars)", fontSize = 13.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf("Left edge", "Right edge").forEachIndexed { i, l ->
            SegmentedButton(selected = (i == 1) == s.handleRight, onClick = { s.handleRight = i == 1 }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(l) }
        }
    }
    Text("Handle opacity · ${(s.handleOpacity * 100).roundToInt()}%", fontSize = 13.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
    Slider(s.handleOpacity, { s.handleOpacity = it }, valueRange = 0.15f..1f)
    Text("Tap the handle or swipe it inward to bring the bars back. Drag it up or down to move it.", fontSize = 12.sp, color = cs.onSurfaceVariant)
}

// ------------------------------------------------------------------ logo

/** The NymBrows mark (same artwork as the launcher icon). */
@Composable
fun NymMark(size: Dp, modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.nym_mark), "NymBrows", modifier.size(size).clip(RoundedCornerShape(size * 0.28f)))
}

// ------------------------------------------------------------------ Settings › Appearance › App icon

@Composable
fun AppIconPicker() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val cs = MaterialTheme.colorScheme
    var cur by remember { mutableStateOf(com.nymbrows.browser.core.AppIcons.current(ctx).id) }
    Text("App icon", fontSize = 13.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
    val all = com.nymbrows.browser.core.AppIcons.ALL
    all.chunked(4).forEach { row ->
        Row(Modifier.fillMaxWidth()) {
            row.forEach { ic ->
                val sel = ic.id == cur
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                        .clickable {
                            if (!sel && com.nymbrows.browser.core.AppIcons.set(ctx, ic.id)) {
                                cur = ic.id
                                android.widget.Toast.makeText(ctx, "${ic.name} icon set · your launcher may take a moment to update", android.widget.Toast.LENGTH_LONG).show()
                            }
                        }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(contentAlignment = Alignment.BottomEnd) {
                        Image(painterResource(ic.preview), ic.name,
                            Modifier.size(56.dp).clip(RoundedCornerShape(16.dp))
                                .border(if (sel) 2.dp else 0.dp, if (sel) cs.primary else Color.Transparent, RoundedCornerShape(16.dp)))
                        if (sel) Box(Modifier.size(18.dp).clip(RoundedCornerShape(50)).background(cs.primary), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Check, null, tint = cs.onPrimary, modifier = Modifier.size(12.dp))
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(ic.name, fontSize = 12.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal)
                    if (ic.recommended) Text("Recommended", fontSize = 9.sp, color = cs.primary)
                }
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    val info = all.firstOrNull { it.id == cur }
    if (info != null) Text(info.blurb, fontSize = 12.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    Text("Your launcher may take a moment to show the new icon. Home-screen shortcuts made with the old icon may need to be added again.",
        fontSize = 12.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
}

// ------------------------------------------------------------------ first-run welcome

@Composable
fun WelcomeSheet(onJoin: () -> Unit, onShare: () -> Unit, onLater: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        NymMark(56.dp)
        Spacer(Modifier.height(14.dp))
        Text("Welcome to NymBrows", fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
        Spacer(Modifier.height(6.dp))
        Text("Private, fast and beautiful. Want to share ideas, report a problem or see what's coming next? Join the NymBrows community on Telegram.",
            fontSize = 14.sp, color = cs.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(18.dp))
        Button(onClick = onJoin, modifier = Modifier.fillMaxWidth().height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2AABEE), contentColor = Color.White)) {
            Image(painterResource(R.drawable.ic_telegram), null, Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text("Join", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onShare, modifier = Modifier.fillMaxWidth().height(46.dp)) { Text("Share my experience") }
        TextButton(onClick = onLater, modifier = Modifier.fillMaxWidth()) { Text("Maybe later") }
        Text("Optional. Nothing is sent from your device; you can join any time from Settings › About.",
            fontSize = 11.sp, color = cs.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

// ------------------------------------------------------------------ share my experience

/** Prefilled starter the user may copy (only if they tap Copy); pasting it is up to them. */
fun experienceText(): String =
    "NymBrows v${com.nymbrows.browser.BuildConfig.VERSION_NAME} on ${android.os.Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}: "

/**
 * "Share my experience": opens the Telegram group. Optionally copies a starter line with the app version
 * and phone model to the clipboard so the user can paste it. Nothing is sent by NymBrows.
 */
@Composable
fun ShareExperienceDialog(c: BrowserController, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val text = remember { experienceText() }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Image(painterResource(R.drawable.ic_telegram), null, Modifier.size(36.dp)) },
        title = { Text("Share my experience") },
        text = {
            Column {
                Text("This opens the NymBrows Telegram group. If you like, copy this starter line and paste it into your message:",
                    fontSize = 14.sp, color = cs.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                Text(text, fontSize = 13.sp, fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(cs.surfaceContainerHighest).padding(10.dp))
                Spacer(Modifier.height(8.dp))
                Text("Nothing is sent automatically. Your phone model is only copied if you tap “Copy & open”.", fontSize = 11.sp, color = cs.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = { c.copy(text); onDismiss(); openTelegram(c) {} }) { Text("Copy & open") }
        },
        dismissButton = {
            TextButton(onClick = { onDismiss(); openTelegram(c) {} }) { Text("Just open") }
        },
    )
}
