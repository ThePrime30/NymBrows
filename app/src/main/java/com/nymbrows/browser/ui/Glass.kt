package com.nymbrows.browser.ui

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Icon
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import com.nymbrows.browser.core.GlassStyle
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild

val blurSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** BAR = toolbars that float over the page (follow the Glass style setting). PANEL = sheets/editors that hold lots of text. */
enum class GlassKind { BAR, PANEL }

/** True while the live blur is paused (page scrolling with "Pause blur while scrolling" on): glass draws a tint instead. */
val LocalBlurPaused = compositionLocalOf<androidx.compose.runtime.State<Boolean>> { androidx.compose.runtime.mutableStateOf(false) }

/** True inside bars rendered in the Clear glass style: text and icons get a soft contrast halo. */
val LocalGlassLegibility = compositionLocalOf { false }

/**
 * Glass surface. Toolbars follow the user's Glass style:
 *  - CLEAR: no blur at all, a tiny tint and a thin specular rim, so the page shows through as through clear glass.
 *  - LIGHT: light backdrop blur, low tint.
 *  - FROSTED: the original heavy frosted look.
 * Panels (menus, editors) never go below a light frost so their text stays readable.
 * Real blur uses RenderEffect via Haze on Android 12+; older versions get a translucent tint instead.
 */
@Composable
fun Modifier.glass(state: HazeState, shape: Shape, strength: Float = 1f, kind: GlassKind = GlassKind.PANEL): Modifier {
    val g = LocalGlass.current
    val cs = MaterialTheme.colorScheme
    val i = (g.intensity * strength).coerceIn(0f, 1f)
    val base = cs.surfaceContainer
    val style = if (kind == GlassKind.PANEL && g.style == GlassStyle.CLEAR) GlassStyle.LIGHT else g.style

    val rimTop = if (g.dark) Color.White.copy(alpha = 0.16f + 0.10f * i) else Color.White.copy(alpha = 0.70f + 0.2f * i)
    val rimLow = if (g.dark) Color.White.copy(alpha = 0.04f) else Color.Black.copy(alpha = 0.08f)

    if (style == GlassStyle.CLEAR) {
        // Clear glass: page fully visible, only a whisper of tint + a highlight edge.
        val tint = base.copy(alpha = (if (g.dark) 0.10f else 0.08f) + 0.22f * i)
        val sheen = Color.White.copy(alpha = if (g.dark) 0.05f + 0.05f * i else 0.12f + 0.10f * i)
        return this
            .clip(shape)
            .background(tint, shape)
            .background(Brush.verticalGradient(listOf(sheen, Color.Transparent, Color.Transparent)), shape)
            .border(0.8.dp, Brush.verticalGradient(listOf(rimTop, rimLow)), shape)
    }

    val light = style == GlassStyle.LIGHT
    val panel = kind == GlassKind.PANEL
    val tintAlpha = when {
        light && panel -> if (blurSupported) 0.42f + 0.28f * i else 0.82f + 0.1f * i
        light -> if (blurSupported) 0.10f + 0.22f * i else 0.45f + 0.30f * i
        else -> if (blurSupported) 0.30f + 0.35f * (1f - i) else 0.80f + 0.12f * (1f - i)
    }
    val blur = when {
        light && panel -> 10f + 16f * i
        light -> 3f + 9f * i
        else -> 8f + 32f * i
    }
    val hz = HazeStyle(
        backgroundColor = cs.surface,
        tint = HazeTint(base.copy(alpha = tintAlpha)),
        blurRadius = blur.dp,
        noiseFactor = if (light) 0f else 0.08f * i,
        fallbackTint = HazeTint(base.copy(alpha = if (light && !panel) 0.6f + 0.25f * i else 0.90f)),
    )
    val sheen = if (g.dark) Color.White.copy(alpha = 0.06f * (0.5f + i)) else Color.White.copy(alpha = (if (light) 0.15f else 0.25f) * (0.5f + i))
    val paused = LocalBlurPaused.current.value
    return this
        .clip(shape)
        .then(if (paused || !blurSupported) Modifier.background(base.copy(alpha = if (light && !panel) 0.6f + 0.25f * i else 0.90f), shape) else Modifier.hazeChild(state, hz))
        .background(Brush.verticalGradient(listOf(sheen, Color.Transparent)), shape)
        .border(0.8.dp, Brush.verticalGradient(listOf(rimTop, rimLow)), shape)
}

/** Colour of the halo drawn behind bar text/icons in Clear mode (opposite of the content colour). */
@Composable
fun legibilityHalo(): Color = if (LocalGlass.current.dark) Color.Black.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.9f)

/** Text style with a soft shadow when the bar is clear glass, so text reads on light and dark pages. */
@Composable
fun legibleText(): TextStyle =
    if (LocalGlassLegibility.current) TextStyle(shadow = Shadow(legibilityHalo(), Offset(0f, 1f), 6f)) else TextStyle.Default

/** Icon that gets a blurred contrasting halo behind it when the bar is clear glass. */
@Composable
fun GlassIcon(icon: ImageVector, desc: String?, tint: Color, modifier: Modifier = Modifier) {
    if (!LocalGlassLegibility.current) {
        Icon(icon, desc, modifier, tint = tint)
        return
    }
    val halo = legibilityHalo()
    Box(modifier, contentAlignment = Alignment.Center) {
        Icon(
            icon, null,
            Modifier.matchParentSize().then(
                if (blurSupported) Modifier.blur(2.5.dp, BlurredEdgeTreatment.Unbounded) else Modifier.offset(y = 0.7.dp)
            ),
            tint = halo,
        )
        Icon(icon, desc, Modifier.matchParentSize(), tint = tint)
    }
}

@Composable
fun glassShape(scale: Float = 1f): RoundedCornerShape = RoundedCornerShape((LocalGlass.current.radius * scale).dp)

/** Bottom sheet drawn in-window so it can blur the page behind it. */
@Composable
fun GlassSheet(
    visible: Boolean,
    hazeState: HazeState,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible, enter = fadeIn(tween(220)), exit = fadeOut(tween(180))) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f))
                    .clickable(remember { MutableInteractionSource() }, null) { onDismiss() }
            )
        }
        AnimatedVisibility(
            visible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(320)) { it } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(240)) { it } + fadeOut(tween(200)),
        ) {
            val r = LocalGlass.current.radius
            val shape = RoundedCornerShape((r + 8).dp)
            // Landscape-safe: never wider than 640 dp (centred), never taller than the space below the status bar,
            // and clear of a side notch / navigation bar.
            val maxH = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.92f).dp.coerceAtMost(640.dp)
            Column(
                Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                    .padding(horizontal = 10.dp)
                    .navigationBarsPadding()
                    .padding(bottom = 10.dp)
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .heightIn(max = maxH)
                    .glass(hazeState, shape, 1.2f)
                    .clickable(remember { MutableInteractionSource() }, null) {}
                    .padding(top = 10.dp, bottom = 12.dp)
            ) {
                Box(
                    Modifier.align(Alignment.CenterHorizontally).width(36.dp).padding(bottom = 6.dp)
                        .size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                )
                content()
            }
        }
    }
}
