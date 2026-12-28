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
        settings = Settings(this)
        Favicons.init(this)
        com.nymbrows.browser.download.DownloadEngine.init(this)
        AdBlocker.setUserRules(settings.customFilters)
        Thread({ AdBlocker.load(this) }, "adblock-load").apply { priority = Thread.NORM_PRIORITY - 1 }.start()
        runCatching { FilterUpdater.schedule(this) }
    }

    companion object {
        fun get(ctx: Context): NymApp = ctx.applicationContext as NymApp
    }
}
