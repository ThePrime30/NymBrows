package com.nymbrows.browser.core

import android.app.Activity
import android.os.Build
import android.view.Display
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Refresh-rate control. The preference is "auto" (system decides), "max", or a number in Hz.
 * A number always snaps to the nearest mode the display really supports at the current resolution:
 * the screen can only run the modes its panel offers.
 */
object DisplayRate {
    @Suppress("DEPRECATION")
    fun display(a: Activity): Display? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) runCatching { a.display }.getOrNull() else a.windowManager.defaultDisplay

    /** Modes at the current resolution, one per distinct refresh rate, lowest first. */
    fun modes(a: Activity): List<Display.Mode> {
        val d = display(a) ?: return emptyList()
        val cur = d.mode
        return d.supportedModes
            .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            .ifEmpty { d.supportedModes.toList() }
            .sortedBy { it.refreshRate }
            .distinctBy { it.refreshRate.roundToInt() }
    }

    fun rates(a: Activity): List<Int> = modes(a).map { it.refreshRate.roundToInt() }

    fun nearest(a: Activity, hz: Float): Display.Mode? = modes(a).minByOrNull { abs(it.refreshRate - hz) }

    fun label(pref: String): String = when (pref) {
        "auto" -> "Auto (system)"
        "max" -> "Max available"
        else -> "${pref.toFloatOrNull()?.roundToInt() ?: pref} Hz"
    }

    /** Applies [pref] to this activity's window. Returns the refresh rate asked for (0 = system decides). */
    fun apply(a: Activity, pref: String): Float {
        val lp = a.window.attributes
        val mode: Display.Mode? = when (pref) {
            "auto" -> null
            "max" -> modes(a).maxByOrNull { it.refreshRate }
            else -> pref.toFloatOrNull()?.let { nearest(a, it) }
        }
        val id = mode?.modeId ?: 0
        val rate = mode?.refreshRate ?: 0f
        if (lp.preferredDisplayModeId != id || lp.preferredRefreshRate != rate) {
            lp.preferredDisplayModeId = id
            lp.preferredRefreshRate = rate
            a.window.attributes = lp
        }
        return rate
    }

    fun currentHz(a: Activity): Int = display(a)?.refreshRate?.roundToInt() ?: 60
}
