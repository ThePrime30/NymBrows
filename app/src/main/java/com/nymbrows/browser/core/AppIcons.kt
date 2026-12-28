package com.nymbrows.browser.core

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.nymbrows.browser.R

/** Alternate launcher icons: one manifest activity-alias per icon; exactly one is enabled at a time. */
object AppIcons {
    data class Icon(val id: String, val name: String, val blurb: String, val preview: Int, val recommended: Boolean = false) {
        val alias: String get() = "com.nymbrows.browser.Icon" + id.replaceFirstChar { it.uppercase() }
    }

    val ALL = listOf(
        Icon("obsidian", "Obsidian", "Matte black, graphite N, a champagne-titanium edge", R.drawable.icon_preview_obsidian, recommended = true),
        Icon("ivory", "Ivory", "Warm paper white with an ink-black N", R.drawable.icon_preview_ivory),
        Icon("midnight", "Midnight", "Deep navy with a champagne-gold hairline N", R.drawable.icon_preview_midnight),
        Icon("ember", "Ember", "Black with one molten-orange cut", R.drawable.icon_preview_ember),
        Icon("aurora", "Aurora", "Night glass with an iridescent cyan-violet N", R.drawable.icon_preview_aurora),
        Icon("jade", "Jade", "Deep green enamel with a silver N", R.drawable.icon_preview_jade),
        Icon("linework", "Linework", "Charcoal with a pure outline N", R.drawable.icon_preview_linework),
        Icon("oxblood", "Oxblood", "Oxblood leather with an embossed N", R.drawable.icon_preview_oxblood),
    )

    fun current(ctx: Context): Icon {
        val pm = ctx.packageManager
        return ALL.firstOrNull { ic ->
            when (runCatching { pm.getComponentEnabledSetting(ComponentName(ctx.packageName, ic.alias)) }.getOrDefault(-1)) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> ic.id == "obsidian" // manifest default
                else -> false
            }
        } ?: ALL[0]
    }

    /** Enables [id]'s alias first, then disables every other one, so the launcher always has exactly one entry. */
    fun set(ctx: Context, id: String): Boolean {
        val target = ALL.firstOrNull { it.id == id } ?: return false
        val pm = ctx.packageManager
        return runCatching {
            pm.setComponentEnabledSetting(ComponentName(ctx.packageName, target.alias),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            ALL.filter { it.id != id }.forEach {
                pm.setComponentEnabledSetting(ComponentName(ctx.packageName, it.alias),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            }
        }.isSuccess
    }
}
