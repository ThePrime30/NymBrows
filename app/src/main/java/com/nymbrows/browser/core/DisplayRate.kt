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

    /** A display mode as plain values (pure logic below is unit-tested). */
    data class ModeInfo(val id: Int, val width: Int, val height: Int, val rate: Float)

    private fun info(m: Display.Mode) = ModeInfo(m.modeId, m.physicalWidth, m.physicalHeight, m.refreshRate)

    /**
     * Pure (unit-tested): modes at the current resolution, one per distinct refresh rate, lowest first.
     * When several modes share a rate (HyperOS lists more than one mode at 120 Hz), the current mode wins,
     * otherwise the lowest mode id: the choice is stable, so asking again never flips between twin modes.
     */
    fun distinctModes(all: List<ModeInfo>, cur: ModeInfo?): List<ModeInfo> {
        val usable = all.filter { it.rate > 1f }
        val same = usable.filter { cur == null || (it.width == cur.width && it.height == cur.height) }.ifEmpty { usable }
        return same.sortedWith(compareBy<ModeInfo> { it.rate.roundToInt() }
            .thenBy { if (cur != null && it.id == cur.id) 0 else 1 }.thenBy { it.id })
            .distinctBy { it.rate.roundToInt() }
    }

    /**
     * Pure (unit-tested): the mode [pref] asks for ("auto" = none, "max" = highest rate, or a number in Hz
     * snapped to the nearest supported rate). A current mode already at the wanted rate is kept as is.
     */
    fun pick(all: List<ModeInfo>, cur: ModeInfo?, pref: String): ModeInfo? {
        if (pref == "auto") return null
        val modes = distinctModes(all, cur)
        if (modes.isEmpty()) return null
        val hz = pref.toFloatOrNull()
        val target = if (pref == "max" || hz == null) modes.maxByOrNull { it.rate }!! else modes.minByOrNull { abs(it.rate - hz) }!!
        return if (cur != null && cur.rate.roundToInt() == target.rate.roundToInt() && cur.width == target.width && cur.height == target.height) cur else target
    }

    private fun current(a: Activity): ModeInfo? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) try { display(a)?.mode?.let { info(it) } } catch (_: Throwable) { null } else null

    private fun allModes(a: Activity): List<ModeInfo> =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) emptyList()
        else try { display(a)?.supportedModes?.filterNotNull()?.map { info(it) }.orEmpty() } catch (_: Throwable) { emptyList() }

    /** Modes at the current resolution, one per distinct refresh rate (rates only; for the settings screen). */
    fun rates(a: Activity): List<Int> = distinctModes(allModes(a), current(a)).map { it.rate.roundToInt() }

    /** The mode a rate in Hz snaps to (for the settings screen). */
    fun nearest(a: Activity, hz: Float): ModeInfo? = pick(allModes(a), current(a), hz.toString())

    fun label(pref: String): String = when (pref) {
        "auto" -> "Auto (system)"
        "max" -> "Max available"
        else -> "${pref.toFloatOrNull()?.roundToInt() ?: pref} Hz"
    }

    /** The preference this session really uses: "auto" during a crash-safe session, the setting otherwise. */
    fun effective(pref: String): String = if (SafeMode.session) "auto" else pref

    /** Per window: the (preference, modeId, rate) this app last asked for, so a repeat apply does nothing. */
    private val applied = java.util.WeakHashMap<android.view.Window, Triple<String, Int, Float>>()

    /**
     * Applies [pref] to this activity's window: preferredDisplayModeId (API 23+) set to the chosen mode at
     * the current resolution and, on API 30+, preferredRefreshRate too. "auto" clears both (the system
     * decides). The window attributes are written only when the request differs from the one this app
     * made last for the window (never again on every onResume / focus change, even if an OEM build
     * rewrites or the system switches between twin modes at the same rate), so no relayout loop can start
     * here. Never throws. Returns the rate asked for (0 = system decides or unknown).
     */
    fun apply(a: Activity, prefIn: String): Float = try {
        val pref = effective(prefIn)
        val w = a.window
        if (w == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) 0f else {
            val prev = applied[w]
            val mode = if (prev != null && prev.first == pref) null else pick(allModes(a), current(a), pref)
            if (prev != null && prev.first == pref) {
                prev.third
            } else {
                val id = mode?.id ?: 0
                val rate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) mode?.rate ?: 0f else 0f
                val lp = w.attributes
                if (lp != null && (lp.preferredDisplayModeId != id || lp.preferredRefreshRate != rate)) {
                    lp.preferredDisplayModeId = id
                    lp.preferredRefreshRate = rate
                    w.attributes = lp
                    Breadcrumbs.add("DisplayRate.apply pref=$pref modeId=$id rate=$rate (${a.javaClass.simpleName})")
                } else Breadcrumbs.add("DisplayRate.apply pref=$pref unchanged modeId=$id rate=$rate")
                val r = mode?.rate ?: 0f
                applied[w] = Triple(pref, id, r)
                r
            }
        }
    } catch (t: Throwable) {
        runCatching { CrashLog.caught("DisplayRate.apply", t) }
        0f
    }

    fun currentHz(a: Activity): Int = try { display(a)?.refreshRate?.roundToInt() ?: 60 } catch (_: Throwable) { 60 }
}
