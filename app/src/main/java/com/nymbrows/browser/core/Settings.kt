package com.nymbrows.browser.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class ToolbarPosition { TOP, BOTTOM }
/** How the toolbar glass is rendered. */
enum class GlassStyle { CLEAR, LIGHT, FROSTED }

/** All user settings, observable from Compose and persisted to SharedPreferences. */
class Settings(context: Context) {
    private val p: SharedPreferences = context.getSharedPreferences("nym_settings", Context.MODE_PRIVATE)

    private inner class Pref<T>(private val key: String, default: T) {
        private val state = mutableStateOf(read(key, default))
        @Suppress("UNCHECKED_CAST")
        private fun read(k: String, d: T): T = try {
            when (d) {
                is Boolean -> p.getBoolean(k, d) as T
                is Int -> p.getInt(k, d) as T
                is Float -> p.getFloat(k, d) as T
                is Long -> p.getLong(k, d) as T
                is String -> (p.getString(k, d) ?: d) as T
                else -> d
            }
        } catch (e: ClassCastException) {
            // v1.5.5: a value saved with another type by an older version: drop it and use the default.
            CrashLog.caught("Settings key $k", e); runCatching { p.edit().remove(k).apply() }; d
        }
        fun get(): T = state.value
        fun set(v: T) {
            state.value = v
            p.edit().apply {
                when (v) {
                    is Boolean -> putBoolean(key, v)
                    is Int -> putInt(key, v)
                    is Float -> putFloat(key, v)
                    is Long -> putLong(key, v)
                    is String -> putString(key, v)
                }
            }.apply()
        }
    }

    private val _themeMode = Pref("theme_mode", ThemeMode.SYSTEM.name)
    var themeMode: ThemeMode
        get() = runCatching { ThemeMode.valueOf(_themeMode.get()) }.getOrDefault(ThemeMode.SYSTEM)
        set(v) = _themeMode.set(v.name)

    private val _dynamic = Pref("dynamic_color", false)
    var dynamicColor: Boolean get() = _dynamic.get(); set(v) = _dynamic.set(v)

    private val _accent = Pref("accent", 0xFF7C5CFF.toInt())
    var accentColor: Int get() = _accent.get(); set(v) = _accent.set(v)

    private val _glass = Pref("glass_intensity", 0.6f)
    /** 0..1: how strong blur + frosting is. */
    var glassIntensity: Float get() = _glass.get(); set(v) = _glass.set(v)

    private val _glassStyle = Pref("glass_style", GlassStyle.CLEAR.name)
    var glassStyle: GlassStyle
        get() = runCatching { GlassStyle.valueOf(_glassStyle.get()) }.getOrDefault(GlassStyle.CLEAR)
        set(v) = _glassStyle.set(v.name)

    private val _siteLogos = Pref("site_logos", true)
    /** Show real site logos/favicons on the home page (speed dial, recently visited). */
    var showSiteLogos: Boolean get() = _siteLogos.get(); set(v) = _siteLogos.set(v)

    private val _homeLogo = Pref("home_wordmark", true)
    /** Show the big NymBrows wordmark on the home page. */
    var showHomeLogo: Boolean get() = _homeLogo.get(); set(v) = _homeLogo.set(v)

    private val _radius = Pref("corner_radius", 24)
    var cornerRadius: Int get() = _radius.get(); set(v) = _radius.set(v)

    private val _amoled = Pref("amoled", false)
    var amoled: Boolean get() = _amoled.get(); set(v) = _amoled.set(v)

    private val _toolbar = Pref("toolbar_pos", ToolbarPosition.BOTTOM.name)
    var toolbarPosition: ToolbarPosition
        get() = runCatching { ToolbarPosition.valueOf(_toolbar.get()) }.getOrDefault(ToolbarPosition.BOTTOM)
        set(v) = _toolbar.set(v.name)

    // v1.3: new keys so every install starts with these OFF (both caused scroll jerks on some sites).
    private val _hideOnScroll = Pref("hide_on_scroll_v13", false)
    var hideBarsOnScroll: Boolean get() = _hideOnScroll.get(); set(v) = _hideOnScroll.set(v)

    private val _hideStatus = Pref("hide_status_bar", false)
    /** Hide the system status bar (swipe to reveal it briefly); content extends into the notch area. */
    var hideStatusBar: Boolean get() = _hideStatus.get(); set(v) = _hideStatus.set(v)

    // Search
    private val _engine = Pref("search_engine", "google")
    var searchEngineId: String get() = _engine.get(); set(v) = _engine.set(v)
    private val _customEngine = Pref("custom_engine", "https://www.google.com/search?q=%s")
    var customEngineUrl: String get() = _customEngine.get(); set(v) = _customEngine.set(v)
    private val _suggest = Pref("suggestions", true)
    var searchSuggestions: Boolean get() = _suggest.get(); set(v) = _suggest.set(v)

    // Privacy
    private val _adblock = Pref("adblock", true)
    var adBlock: Boolean get() = _adblock.get(); set(v) = _adblock.set(v)
    private val _trackers = Pref("trackers", true)
    var trackerBlock: Boolean get() = _trackers.get(); set(v) = _trackers.set(v)
    private val _cosmetic = Pref("cosmetic", true)
    var cosmeticFilter: Boolean get() = _cosmetic.get(); set(v) = _cosmetic.set(v)
    private val _block3p = Pref("block_3p_cookies", true)
    var blockThirdPartyCookies: Boolean get() = _block3p.get(); set(v) = _block3p.set(v)
    private val _blockAll = Pref("block_all_cookies", false)
    var blockAllCookies: Boolean get() = _blockAll.get(); set(v) = _blockAll.set(v)
    private val _dnt = Pref("dnt", true)
    var doNotTrack: Boolean get() = _dnt.get(); set(v) = _dnt.set(v)
    private val _https = Pref("https_upgrade", true)
    var httpsUpgrade: Boolean get() = _https.get(); set(v) = _https.set(v)
    private val _aggressive = Pref("aggressive_blocking", true)
    /** Scriptlets: YouTube ad pruning, pop-up/pop-under and redirect blocking, click-jacking overlay removal. */
    var aggressiveBlocking: Boolean get() = _aggressive.get(); set(v) = _aggressive.set(v)

    // Filter list updates
    private val _filterAuto = Pref("filter_auto_update", true)
    var filterAutoUpdate: Boolean get() = _filterAuto.get(); set(v) = _filterAuto.set(v)
    private val _filterWifi = Pref("filter_unmetered_only", false)
    var filterUnmeteredOnly: Boolean get() = _filterWifi.get(); set(v) = _filterWifi.set(v)
    private val _filtersAt = Pref("filters_updated_at", 0L)
    var filtersUpdatedAt: Long get() = _filtersAt.get(); set(v) = _filtersAt.set(v)
    private val _listsOff = Pref("filter_lists_off", "")
    private val _listsOn = Pref("filter_lists_on", "")
    fun isListEnabled(l: FilterList): Boolean {
        val id = l.id
        return if (l.defaultOn) id !in _listsOff.get().split(',') else id in _listsOn.get().split(',')
    }
    fun setListEnabled(l: FilterList, on: Boolean) {
        if (l.defaultOn) {
            val set = _listsOff.get().split(',').filter { it.isNotBlank() }.toMutableSet()
            if (on) set.remove(l.id) else set.add(l.id); _listsOff.set(set.joinToString(","))
        } else {
            val set = _listsOn.get().split(',').filter { it.isNotBlank() }.toMutableSet()
            if (on) set.add(l.id) else set.remove(l.id); _listsOn.set(set.joinToString(","))
        }
    }

    private val _shieldOff = Pref("shield_off_sites", "")
    /** Hosts where the shield (ad/tracker blocking) is disabled. */
    var shieldDisabledHosts: Set<String>
        get() = _shieldOff.get().split('\n').filter { it.isNotBlank() }.toSet()
        set(v) = _shieldOff.set(v.joinToString("\n"))

    // Content
    private val _js = Pref("javascript", true)
    var javaScript: Boolean get() = _js.get(); set(v) = _js.set(v)
    private val _textZoom = Pref("text_zoom", 100)
    var textZoom: Int get() = _textZoom.get(); set(v) = _textZoom.set(v)
    // ---- v1.5.2 Customization (defaults keep the previous behaviour)
    private val _pureBlackWeb = Pref("pure_black_web", false)
    /** Pure black (#000) websites: dark pages get a true black background, light pages are darkened to black. */
    var pureBlackWeb: Boolean get() = _pureBlackWeb.get(); set(v) = _pureBlackWeb.set(v)
    private val _pureBlackSiteDark = Pref("pure_black_site_dark", true)
    /** Ask sites for their own dark mode first (prefers-color-scheme: dark) before darkening them. */
    var pureBlackPreferSiteDark: Boolean get() = _pureBlackSiteDark.get(); set(v) = _pureBlackSiteDark.set(v)
    private val _pureBlackEx = Pref("pure_black_exceptions", "")
    /** Sites (host suffixes) that keep their normal colours. */
    var pureBlackExceptions: Set<String>
        get() = _pureBlackEx.get().split('\n').map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
        set(v) = _pureBlackEx.set(v.joinToString("\n"))
    private val _pureBlackUi = Pref("pure_black_ui", false)
    /** Pure black browser UI: dark theme with #000 surfaces, whatever the theme setting. */
    var pureBlackUi: Boolean get() = _pureBlackUi.get(); set(v) = _pureBlackUi.set(v)
    private val _fsRotate = Pref("fullscreen_auto_rotate", true)
    /** Page fullscreen: landscape videos turn the screen to landscape (portrait videos keep portrait). */
    var autoRotateFullscreen: Boolean get() = _fsRotate.get(); set(v) = _fsRotate.set(v)
    private val _homeMark = Pref("home_mark", true)
    /** Show the "N" logo mark on the home page (the NymBrows wordmark has its own switch). */
    var showHomeMark: Boolean get() = _homeMark.get(); set(v) = _homeMark.set(v)
    // v1.5.3: new keys (new default spot); YouTube keeps its own position (docked top-right by default).
    private val _pillX = Pref("video_pill_x153", -1f)
    private val _pillY = Pref("video_pill_y153", -1f)
    private val _ytPillX = Pref("video_pill_yt_x", -1f)
    private val _ytPillY = Pref("video_pill_yt_y", -1f)
    /** Floating video pill position as fractions of the free area (-1 = default spot). */
    var videoPillX: Float get() = _pillX.get(); set(v) = _pillX.set(v)
    var videoPillY: Float get() = _pillY.get(); set(v) = _pillY.set(v)
    var ytPillX: Float get() = _ytPillX.get(); set(v) = _ytPillX.set(v)
    var ytPillY: Float get() = _ytPillY.get(); set(v) = _ytPillY.set(v)
    fun resetVideoPill() { videoPillX = -1f; videoPillY = -1f; ytPillX = -1f; ytPillY = -1f }

    private val _nightWeb = Pref("night_web", false)
    var webNightMode: Boolean get() = _nightWeb.get(); set(v) = _nightWeb.set(v)
    private val _desktop = Pref("desktop_default", false)
    var desktopByDefault: Boolean get() = _desktop.get(); set(v) = _desktop.set(v)
    private val _ptr = Pref("pull_refresh_v13", false)
    var pullToRefresh: Boolean get() = _ptr.get(); set(v) = _ptr.set(v)
    private val _restore = Pref("restore_tabs", true)
    var restoreTabs: Boolean get() = _restore.get(); set(v) = _restore.set(v)
    private val _mediaDetect = Pref("media_detect", true)
    var mediaDetection: Boolean get() = _mediaDetect.get(); set(v) = _mediaDetect.set(v)
    private val _autoPip = Pref("auto_pip", true)
    var autoPip: Boolean get() = _autoPip.get(); set(v) = _autoPip.set(v)

    // Saved tab session (JSON)
    var savedSession: String
        get() = p.getString("session", "") ?: ""
        set(v) = p.edit().putString("session", v).apply()

    var totalBlocked: Long
        get() = p.getLong("total_blocked", 0L)
        set(v) = p.edit().putLong("total_blocked", v).apply()


    // ---------------------------------------------------------------- v1.4
    // Translation
    private val _trProvider = Pref("tr_provider", "MICROSOFT")
    var translateProvider: String get() = _trProvider.get(); set(v) = _trProvider.set(v)
    private val _trTarget = Pref("tr_target", "")
    /** Target language code; empty = Bangla on a Bengali phone, else English. */
    var translateTarget: String
        get() = _trTarget.get().ifBlank { if (java.util.Locale.getDefault().language == "bn") "bn" else "en" }
        set(v) = _trTarget.set(v)
    private val _trBilingual = Pref("tr_bilingual", false)
    var translateBilingual: Boolean get() = _trBilingual.get(); set(v) = _trBilingual.set(v)
    private val _trOffer = Pref("tr_offer", true)
    var translateOffer: Boolean get() = _trOffer.get(); set(v) = _trOffer.set(v)
    private val _trSites = Pref("tr_auto_sites", "")
    var translateAutoSites: Set<String>
        get() = _trSites.get().split('\n').filter { it.isNotBlank() }.toSet()
        set(v) = _trSites.set(v.joinToString("\n"))
    private val _trLangs = Pref("tr_auto_langs", "")
    var translateAutoLangs: Set<String>
        get() = _trLangs.get().split(',').filter { it.isNotBlank() }.toSet()
        set(v) = _trLangs.set(v.joinToString(","))
    private val _trNever = Pref("tr_never_sites", "")
    var translateNeverSites: Set<String>
        get() = _trNever.get().split('\n').filter { it.isNotBlank() }.toSet()
        set(v) = _trNever.set(v.joinToString("\n"))
    private val _libreUrl = Pref("libre_url", "https://libretranslate.com")
    var libreUrl: String get() = _libreUrl.get(); set(v) = _libreUrl.set(v)
    private val _libreKey = Pref("libre_key", "")
    var libreKey: String get() = _libreKey.get(); set(v) = _libreKey.set(v)

    // Media / player
    private val _bgPlay = Pref("bg_play", true)
    /** Keep audio playing in the built-in player when the app is in the background or the screen is off. */
    var backgroundPlay: Boolean get() = _bgPlay.get(); set(v) = _bgPlay.set(v)
    private val _videoBar = Pref("video_toolbar", true)
    var videoToolbar: Boolean get() = _videoBar.get(); set(v) = _videoBar.set(v)
    // v1.5.3: new key so everyone gets the new default of 8 parallel HLS segments.
    private val _parallel = Pref("dl_parallel_v153", 8)
    var hlsParallel: Int get() = _parallel.get(); set(v) = _parallel.set(v)
    private val _fileConns = Pref("dl_file_connections", 8)
    /** Parallel HTTP Range connections for a direct file download (1 = single connection). */
    var fileConnections: Int get() = _fileConns.get(); set(v) = _fileConns.set(v)
    private val _dlTree = Pref("dl_tree_uri", "")
    /** Save-location chosen with the system folder picker (SAF tree URI); "" = Download/NymBrows. */
    var downloadTreeUri: String get() = _dlTree.get(); set(v) = _dlTree.set(v)
    private val _dlPrivate = Pref("dl_private", false)
    /** Download sheet: save into the private Playlist (Data Vault) instead of the Files location. */
    var downloadPrivate: Boolean get() = _dlPrivate.get(); set(v) = _dlPrivate.set(v)
    private val _dlAddPl = Pref("dl_add_playlist", false)
    var downloadAddToPlaylist: Boolean get() = _dlAddPl.get(); set(v) = _dlAddPl.set(v)
    private val _adSkipOff = Pref("video_ad_skip_off", "")
    /** Sites (hosts) where pre-roll video-ad skipping is switched off from the shield panel. */
    var videoAdSkipOffHosts: Set<String>
        get() = _adSkipOff.get().split('\n').filter { it.isNotBlank() }.toSet()
        set(v) = _adSkipOff.set(v.joinToString("\n"))
    fun isVideoAdSkipOn(host: String?): Boolean = host == null || host !in videoAdSkipOffHosts
    fun setVideoAdSkip(host: String, on: Boolean) {
        val s = videoAdSkipOffHosts.toMutableSet(); if (on) s.remove(host) else s.add(host); videoAdSkipOffHosts = s
    }

    // Privacy
    private val _fp = Pref("fingerprint_protect", true)
    var fingerprintProtection: Boolean get() = _fp.get(); set(v) = _fp.set(v)
    private val _dns = Pref("secure_dns", "off")
    /** off | cloudflare | google | quad9 | adguard — used for the app's own connections. */
    var secureDns: String get() = _dns.get(); set(v) = _dns.set(v)
    private val _vault = Pref("data_vault", false)
    /** Lock incognito tabs, bookmarks, history, downloads and playlist behind fingerprint / screen lock. */
    var dataVault: Boolean get() = _vault.get(); set(v) = _vault.set(v)
    private val _customFilters = Pref("custom_filters", "")
    /** User filter rules (Adblock syntax subset), one per line. */
    var customFilters: String get() = _customFilters.get(); set(v) = _customFilters.set(v)
    private val _userScripts = Pref("user_scripts", "[]")
    /** JSON array of {name, match, code, on}. */
    var userScripts: String get() = _userScripts.get(); set(v) = _userScripts.set(v)

    fun addCustomFilter(rule: String) {
        val lines = customFilters.lines().map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        if (rule !in lines) lines.add(rule)
        customFilters = lines.joinToString("\n")
    }

    // ---------------------------------------------------------------- v1.5
    // Display
    private val _refresh = Pref("refresh_rate", DisplayRate.DEFAULT)
    /** "auto" (system decides), "max", or a refresh rate in Hz (snapped to a supported display mode). */
    var refreshRate: String get() = _refresh.get(); set(v) = _refresh.set(v)
    private val _fps = Pref("show_fps", false)
    var showFps: Boolean get() = _fps.get(); set(v) = _fps.set(v)
    private val _blurPause = Pref("blur_pause_scroll", false)
    /** Swap the live blur for a tint while a page scrolls (cheaper on slow GPUs). */
    var pauseBlurOnScroll: Boolean get() = _blurPause.get(); set(v) = _blurPause.set(v)

    // Hide bars + edge handle
    private val _barsHidden = Pref("bars_hidden", false)
    /** The whole floating bottom bar is hidden (⋯ › Hide bars) until the edge handle restores it. */
    var barsHidden: Boolean get() = _barsHidden.get(); set(v) = _barsHidden.set(v)
    private val _handleRight = Pref("handle_right", true)
    var handleRight: Boolean get() = _handleRight.get(); set(v) = _handleRight.set(v)
    private val _handleAlpha = Pref("handle_opacity", 0.6f)
    var handleOpacity: Float get() = _handleAlpha.get(); set(v) = _handleAlpha.set(v)
    private val _handleY = Pref("handle_y", 0.42f)
    /** Vertical position of the edge handle, 0 (top of its track) .. 1 (bottom of its track). */
    var handleY: Float get() = _handleY.get(); set(v) = _handleY.set(v)

    private val _welcome = Pref("welcome_seen_v15", false)
    /** The first-run welcome (optional Telegram invite) was shown and closed. */
    var welcomeSeen: Boolean get() = _welcome.get(); set(v) = _welcome.set(v)

    fun isShieldOn(host: String?): Boolean = host == null || host !in shieldDisabledHosts
    fun setShield(host: String, on: Boolean) {
        val s = shieldDisabledHosts.toMutableSet()
        if (on) s.remove(host) else s.add(host)
        shieldDisabledHosts = s
    }
}
