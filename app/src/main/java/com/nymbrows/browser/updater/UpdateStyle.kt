package com.nymbrows.browser.updater

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import com.nymbrows.browser.ui.glassShape

/** Liquid-glass look: the app's glass corner radius, frosted container and hairline rim. */
@Composable
fun defaultUpdateDialogStyle(): UpdateDialogStyle {
    val cs = MaterialTheme.colorScheme
    return UpdateDialogStyle(
        shape = glassShape(1.4f),
        container = cs.surfaceContainer.copy(alpha = 0.97f),
        border = cs.outlineVariant.copy(alpha = 0.5f),
        accent = cs.primary,
        onAccent = cs.onPrimary,
    )
}
