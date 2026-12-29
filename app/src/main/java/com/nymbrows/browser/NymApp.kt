package com.nymbrows.browser

import android.app.Application
import android.content.Context
import com.nymbrows.browser.core.AdBlocker
import com.nymbrows.browser.core.BookmarkStore
import com.nymbrows.browser.core.DownloadStore
import com.nymbrows.browser.core.Favicons
import com.nymbrows.browser.core.FilterUpdater
import com.nymbrows.browser.core.HistoryStore
import com.nymbrows.browser.core.Settings
import com.nymbrows.browser.core.SpeedDialStore

class NymApp : Application() {
    lateinit var settings: Settings; private set
    val bookmarks by lazy { BookmarkStore(this) }
    val history by lazy { HistoryStore(this) }
    val speedDial by lazy { SpeedDialStore(this) }
    val downloads by lazy { DownloadStore(this) }

    override fun onCreate() {
        super.onCreate()
        // v1.5.5: crash log first, so even a crash while starting up is recorded.
        com.nymbrows.browser.core.CrashLog.install(this)
        // Crash-loop safe start: decided from the last process exit, before any tab or WebView exists.
        runCatching { com.nymbrows.browser.core.SafeMode.init(this) }.onFailure { com.nymbrows.browser.core.CrashLog.caught("SafeMode.init", it) }
        // v1.5.3: WebView compatibility mode, decided from the last process exit (before any WebView exists).
        runCatching { com.nymbrows.browser.core.WebCompat.init(this) }.onFailure { com.nymbrows.browser.core.CrashLog.caught("WebCompat.init", it) }
        settings = Settings(this)
        runCatching { Favicons.init(this) }.onFailure { com.nymbrows.browser.core.CrashLog.caught("Favicons.init", it) }
        runCatching { com.nymbrows.browser.download.DownloadEngine.init(this) }.onFailure { com.nymbrows.browser.core.CrashLog.caught("DownloadEngine.init", it) }
        runCatching { AdBlocker.setUserRules(settings.customFilters) }.onFailure { com.nymbrows.browser.core.CrashLog.caught("AdBlocker.setUserRules", it) }
        Thread({ com.nymbrows.browser.core.CrashLog.guard("AdBlocker.load") { AdBlocker.load(this) } }, "adblock-load").apply { priority = Thread.NORM_PRIORITY - 1 }.start()
        runCatching { FilterUpdater.schedule(this) }
    }

    companion object {
        fun get(ctx: Context): NymApp = ctx.applicationContext as NymApp
    }
}
