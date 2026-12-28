@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.nymbrows.browser.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nymbrows.browser.browser.BrowserController
import com.nymbrows.browser.browser.BrowserTab
import dev.chrisbanes.haze.HazeState

@Composable
fun TabSwitcher(c: BrowserController, haze: HazeState, onClose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var incognitoView by remember { mutableStateOf(c.current?.incognito == true) }
    var confirmCloseAll by remember { mutableStateOf(false) }
    val list = c.tabs.filter { it.incognito == incognitoView }

    Box(Modifier.fillMaxSize().glass(haze, RoundedCornerShape(0.dp), 1.4f)) {
        Column(Modifier.fillMaxSize().safeTopPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.clip(RoundedCornerShape(50)).background(cs.onSurface.copy(alpha = 0.08f)).padding(4.dp),
                ) {
                    SegChip("Tabs · ${c.tabs.count { !it.incognito }}", !incognitoView) { incognitoView = false }
                    SegChip("Incognito · ${c.tabs.count { it.incognito }}", incognitoView) { incognitoView = true }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Done", fontWeight = FontWeight.SemiBold) }
            }
            if (list.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(if (incognitoView) Icons.Rounded.VisibilityOff else Icons.Rounded.Tab, null, Modifier.size(48.dp), tint = cs.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        Text(if (incognitoView) "No incognito tabs" else "No tabs", color = cs.onSurfaceVariant)
                    }
                }
            } else {
                LazyVerticalGrid(
                    GridCells.Adaptive(150.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 110.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(list, key = { it.id }) { t ->
                        TabCard(t, selected = t.id == c.currentId,
                            modifier = Modifier.animateItem(),
                            onClick = { c.select(t.id); onClose() },
                            onCloseTab = { c.closeTab(t.id) })
                    }
                }
            }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp).fillMaxWidth()
                .height(62.dp).glass(haze, glassShape(1.3f), 1.2f).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { confirmCloseAll = true }, enabled = list.isNotEmpty()) {
                Icon(Icons.Rounded.DeleteSweep, null); Spacer(Modifier.width(6.dp)); Text("Close all")
            }
            Spacer(Modifier.weight(1f))
            FilledTonalButton(onClick = { c.newTab(incognito = incognitoView); onClose() }) {
                Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(6.dp))
                Text(if (incognitoView) "Incognito" else "New tab")
            }
        }
    }

    if (confirmCloseAll) {
        AlertDialog(
            onDismissRequest = { confirmCloseAll = false },
            title = { Text(if (incognitoView) "Close all incognito tabs?" else "Close all tabs?") },
            confirmButton = {
                TextButton(onClick = {
                    confirmCloseAll = false
                    if (incognitoView) c.closeAll(incognitoOnly = true)
                    else c.tabs.filter { !it.incognito }.map { it.id }.forEach { c.closeTab(it) }
                }) { Text("Close all") }
            },
            dismissButton = { TextButton(onClick = { confirmCloseAll = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SegChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(if (selected) cs.primary else Color.Transparent)
            .clickable { onClick() }.padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (selected) cs.onPrimary else cs.onSurface)
    }
}

@Composable
private fun TabCard(t: BrowserTab, selected: Boolean, modifier: Modifier, onClick: () -> Unit, onCloseTab: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape((LocalGlass.current.radius * 0.9f).dp)
    Column(
        modifier.clip(shape).background(cs.surfaceContainerHigh.copy(alpha = 0.85f))
            .border(if (selected) 2.5.dp else 0.8.dp, if (selected) cs.primary else cs.outlineVariant.copy(alpha = 0.6f), shape)
            .clickable { onClick() }
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Favicon(t.favicon, t.title, 16.dp)
            Spacer(Modifier.width(6.dp))
            Text(t.title, Modifier.weight(1f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Box(Modifier.size(30.dp).clip(CircleShape).clickable { onCloseTab() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, "Close tab", Modifier.size(16.dp))
            }
        }
        Box(Modifier.fillMaxWidth().aspectRatio(0.78f).clip(RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp))) {
            val thumb = t.thumbnail
            if (thumb != null && !t.showHome) {
                Image(thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
            } else {
                Box(Modifier.fillMaxSize().background(auroraBrush()), contentAlignment = Alignment.Center) {
                    if (t.showHome) Text("NymBrows", color = cs.primary, fontWeight = FontWeight.Bold)
                    else Favicon(t.favicon, t.title, 40.dp)
                }
            }
            if (t.incognito) Box(
                Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, cs.primary.copy(alpha = 0.25f))))
            )
        }
    }
}
