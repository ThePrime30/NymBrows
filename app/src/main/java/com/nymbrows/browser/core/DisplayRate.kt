package com.nymbrows.browser.core

import android.app.Activity
import android.os.Build
import android.view.Display
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Refresh-rate control. The preference is "max" (default: the highest rate at the current resolution),
 * "auto" (system decides) or a number in Hz.
 * A number always snaps to the nearest mode the display really supports at the current resolution:
 * the screen can only run the modes its panel offers.
 */
object DisplayRate {
    /** Default preference: ask for the display's highest refresh rate (v1.5.3 fixes). */
    const val DEFAULT = "max"

    @Suppress("DEPRECATION")
    fun display(a: Activity): Display? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) a.display else a.windowManager.defaultDisplay
    } catch (_: Throwable) {
        try { @Suppress("DEPRECATION") a.windowManager.defaultDisplay } catch (_: Throwable) { null }
    }

    /** Modes at the current resolution, one per distinct refresh rate, lowest first (API 23+; empty when unknown). */
    fun modes(a: Activity): List<Display.Mode> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return emptyList()
        return try {
            val d = display(a) ?: return emptyList()
            val all = d.supportedModes?.filterNotNull().orEmpty().filter { it.refreshRate > 1f }
            val cur = d.mode
            all.filter { cur == null || (it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight) }
                .ifEmpty { all }
                .sortedWith(compareBy<Display.Mode> { it.refreshRate }.thenBy { if (cur != null && it.modeId == cur.modeId) 1 else 0 })
                .distinctBy { it.refreshRate.roundToInt() }
        } catch (_: Throwable) { emptyList() }
    }

    /**
     * The highest-refresh mode with the same resolution as the current one (the current mode wins a
     * tie), so asking for it never changes the screen resolution. Null when the display reports nothing.
     */
    fun highest(a: Activity): Display.Mode? = try {
        val cur = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) display(a)?.mode else null
        val best = modes(a).maxByOrNull { it.refreshRate }
        if (best != null && cur != null && cur.refreshRate.roundToInt() == best.refreshRate.roundToInt() &&
            cur.physicalWidth == best.physicalWidth && cur.physicalHeight == best.physicalHeight) cur else best
    } catch (_: Throwable) { null }

    fun rates(a: Activity): List<Int> = modes(a).map { it.refreshRate.roundToInt() }

    fun nearest(a: Activity, hz: Float): Display.Mode? = try { modes(a).minByOrNull { abs(it.refreshRate - hz) } } catch (_: Throwable) { null }

    fun label(pref: String): String = when (pref) {
        "auto" -> "Auto (system)"
        "max" -> "Max available"
        else -> "${pref.toFloatOrNull()?.roundToInt() ?: pref} Hz"
    }

    /**
     * Applies [pref] to this activity's window: preferredDisplayModeId (API 23+) set to the chosen mode at
     * the current resolution and, on API 30+, preferredRefreshRate too. "auto" clears both (the system
     * decides). Never throws: any OEM refusal leaves the window as it was. Returns the rate asked for
     * (0 = system decides or unknown).
     */
    fun apply(a: Activity, pref: String): Float = try {
        val w = a.window
        if (w == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) 0f else {
            val mode: Display.Mode? = when (pref) {
                "auto" -> null
                "max" -> highest(a)
                else -> pref.toFloatOrNull()?.let { nearest(a, it) } ?: highest(a)
            }
            val id = mode?.modeId ?: 0
            val rate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) mode?.refreshRate ?: 0f else 0f
            val lp = w.attributes
            if (lp != null && (lp.preferredDisplayModeId != id || lp.preferredRefreshRate != rate)) {
                lp.preferredDisplayModeId = id
                lp.preferredRefreshRate = rate
                w.attributes = lp
            }
            mode?.refreshRate ?: 0f
        }
    } catch (t: Throwable) {
        runCatching { CrashLog.caught("DisplayRate.apply", t) }
        0f
    }

    fun currentHz(a: Activity): Int = try { display(a)?.refreshRate?.roundToInt() ?: 60 } catch (_: Throwable) { 60 }
}
