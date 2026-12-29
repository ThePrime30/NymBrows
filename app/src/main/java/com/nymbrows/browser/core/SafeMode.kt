package com.nymbrows.browser.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Crash-loop safe start (1.5.3, versionCode 13).
 *
 * When the previous run ended in a native crash, or the WebView renderer's death took the app down,
 * less than [LOOP_WINDOW_MS] after it started (or a Java crash within a minute of start), the next
 * start is a safe session:
 *  - a blank new tab opens instead of the restored tabs (they are kept; "Restore tabs" brings them
 *    back unloaded, and they are saved with the session so nothing is lost),
 *  - the refresh rate is left to the system ("auto") for that session,
 *  - no WebView profiles (incognito shares the default profile, as in compatibility mode) and no
 *    Safe Browsing initialisation,
 *  - a short notice says so.
 * Safe mode ends after two clean starts (runs that stayed up [CLEAN_AFTER_MS]).
 */
object SafeMode {
    const val LOOP_WINDOW_MS = 30_000L
    const val CLEAN_AFTER_MS = 30_000L
    const val CLEAN_STARTS_TO_CLEAR = 2
    private const val PREFS = "nym_safe"

    /** This process runs as a safe session (decided once at start). */
    @Volatile var session: Boolean = false; private set
    /** Why safe mode is on (for the crash log). */
    @Volatile var reason: String = ""; private set
    private var appCtx: Context? = null

    /** Pure policy (unit-tested): why the last exit starts a safe session, or null. */
    fun decide(exit: CrashLog.LastExit?, earlyJavaCrash: Boolean): String? {
        if (exit != null && (exit.nativeCrash || exit.rendererRelated)) {
            val up = exit.uptimeMs
            // Unknown uptime: treat it as a crash loop (the safe choice).
            if (up == null || up < LOOP_WINDOW_MS) return if (exit.nativeCrash) "native crash soon after start"
                else "WebView renderer exit soon after start"
        }
        if (exit != null && exit.crash && exit.uptimeMs != null && exit.uptimeMs < 60_000) return "crash within 60 s of start"
        if (earlyJavaCrash) return "crash within 60 s of start"
        return null
    }

    /** Called once at start, after [CrashLog.install] and before any WebView or tab exists. */
    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val trigger = decide(CrashLog.lastExit, CrashLog.earlyJavaCrash)
        if (trigger != null) {
            val e = p.edit().putBoolean("active", true).putInt("clean", 0).putString("reason", trigger)
            // Keep the tabs of the crashing session (only once: a second safe start keeps the first copy).
            if (p.getString("backup", "").isNullOrBlank()) {
                val saved = runCatching { ctx.getSharedPreferences("nym_settings", Context.MODE_PRIVATE).getString("session", "") }.getOrNull().orEmpty()
                if (saved.isNotBlank()) e.putString("backup", saved)
            }
            e.apply()
        }
        session = p.getBoolean("active", false)
        reason = p.getString("reason", "") ?: ""
        if (!session && !p.getString("backup", "").isNullOrBlank()) p.edit().remove("backup").apply()
        Breadcrumbs.add("safe mode: session=$session${if (trigger != null) " trigger=$trigger" else ""}")
    }

    /** The run stayed up [CLEAN_AFTER_MS]: counts as a clean start; two of them end safe mode. */
    fun markCleanStart() {
        val ctx = appCtx ?: return
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.getBoolean("active", false)) return
        val n = p.getInt("clean", 0) + 1
        if (n >= CLEAN_STARTS_TO_CLEAR) p.edit().putBoolean("active", false).putInt("clean", 0).putString("reason", "").apply()
        else p.edit().putInt("clean", n).apply()
        Breadcrumbs.add("clean start $n")
    }

    /** Tabs kept from the crashing session (JSON {tabs:[{url,title}], current}), or null. */
    fun backupTabs(): JSONArray? {
        val raw = appCtx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.getString("backup", "").orEmpty()
        if (raw.isBlank()) return null
        return runCatching { JSONObject(raw).getJSONArray("tabs") }.getOrNull()?.takeIf { it.length() > 0 }
    }

    fun hasBackup(): Boolean = backupTabs() != null

    /** The kept tabs were restored (or are no longer wanted). */
    fun clearBackup() { appCtx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.remove("backup")?.apply() }

    /**
     * Pure (unit-tested): the session to save during a safe session: the kept tabs first (they come back
     * unloaded at the next start), then this session's tabs; [current] is the index within [live].
     */
    fun mergeSession(kept: JSONArray?, live: JSONArray, current: Int): JSONObject {
        val arr = JSONArray()
        var offset = 0
        if (kept != null) for (i in 0 until kept.length()) {
            val o = kept.optJSONObject(i) ?: continue
            if (o.optString("url").isBlank()) continue
            arr.put(JSONObject().put("url", o.optString("url")).put("title", o.optString("title"))); offset++
        }
        for (i in 0 until live.length()) arr.put(live.get(i))
        return JSONObject().put("tabs", arr).put("current", offset + current)
    }
}
