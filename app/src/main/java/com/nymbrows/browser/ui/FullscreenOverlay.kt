package com.nymbrows.browser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.nymbrows.browser.browser.BrowserController
import kotlinx.coroutines.delay

/**
 * Small controls over a page video in fullscreen (the WebView's custom view): Lock, Rotate and Float,
 * in the video pill's dark glass. They show when fullscreen starts and on every tap on the video, and
 * hide again after 3 s. Lock blocks every touch on the video (the container swallows them) except the
 * small unlock handle, which appears on a tap. The full-size box is layout only (no pointer input), so
 * only the pill / handle themselves take touches; everything else reaches the site's own player.
 */
@Composable
fun FullscreenOverlay(c: BrowserController) {
    var visible by remember { mutableStateOf(true) }
    val tick = c.fsTouchTick
    LaunchedEffect(tick) { visible = true; delay(3000); visible = false }
    val locked = c.fsLocked
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp), contentAlignment = if (locked) Alignment.CenterStart else Alignment.TopCenter) {
        AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
            if (locked) {
                Box(
                    Modifier.size(46.dp).shadow(10.dp, CircleShape, clip = false).fsGlass(CircleShape)
                        .clickable { c.fsLocked = false; c.onFsTouch() },
                    contentAlignment = Alignment.Center,
                ) { ShadowIcon(Icons.Rounded.Lock, "Unlock screen", Modifier.size(22.dp)) }
            } else {
                val shape = RoundedCornerShape(50)
                Row(
                    Modifier.height(42.dp).shadow(10.dp, shape, clip = false).fsGlass(shape).padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FsIcon(Icons.Rounded.Lock, "Lock screen") { c.fsLocked = true; c.onFsTouch(); c.show("Screen locked. Tap the video, then the lock, to unlock") }
                    FsIcon(Icons.Rounded.ScreenRotation, "Rotate") { c.fsRotate(); c.onFsTouch() }
                    if (pipAvailable) FsIcon(Icons.Rounded.PictureInPictureAlt, "Floating video") { c.activity.enterPip() }
                }
            }
        }
    }
}

@Composable
private fun FsIcon(icon: ImageVector, desc: String, onClick: () -> Unit) {
    Box(Modifier.size(38.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        ShadowIcon(icon, desc, Modifier.size(20.dp))
    }
}

/**
 * The video pill's smoke glass without blur (the fullscreen view is not part of the blurred page layer):
 * a dark translucent body, a soft top sheen and a thin light rim.
 */
private fun Modifier.fsGlass(shape: Shape): Modifier {
    val rim = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.05f)))
    val sheen = Brush.verticalGradient(0f to Color.White.copy(alpha = 0.16f), 0.45f to Color.White.copy(alpha = 0.03f), 1f to Color.Transparent)
    return this.clip(shape).background(Color.Black.copy(alpha = 0.5f), shape).background(sheen, shape).border(0.8.dp, rim, shape)
}
