package com.nymbrows.browser.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import android.webkit.WebView
import kotlin.math.abs
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

data class MediaItem(val url: String, val kind: String, val title: String, val quality: String = "")

/** A download followed by the floating media bar. total < 0 = unknown. */
data class BarDownload(val dmId: Long, val name: String, val done: Long, val total: Long, val status: Int, val kind: String)

/** A <video> playing on the page (reported by the page's video watcher). */
data class VideoInfo(
    val src: String, val time: Double, val duration: Double, val width: Int, val height: Int, val title: String, val page: String,
    /** For MSE players (blob: src): the video-only and audio-only files feeding this element, when known. */
    val videoUrl: String = "", val audioUrl: String = "",
    /** Index of the element in document.querySelectorAll('video') when it was measured (long-press), -1 = unknown. */
    val index: Int = -1,
)

/** A request the shield blocked on this page. */
data class BlockEntry(val url: String, val tracker: Boolean, val time: Long = System.currentTimeMillis())

enum class TrPhase { NONE, TRANSLATING, DONE, ERROR }

/** What a HEAD/range probe learned about a detected media file. size < 0 = unknown. */
data class MediaMeta(val size: Long = -1, val mime: String? = null, val done: Boolean = false)

/**
 * Scroll-aware WebView. Nothing here touches Compose state or the view's size/position while
 * scrolling: [onScroll] is only set when "Hide toolbar on scroll" is on, and pull-to-refresh is
 * detected from the WebView's own top over-scroll (no SwipeRefreshLayout / nested scrolling).
 */
@SuppressLint("ViewConstructor")
class NymWebView(context: Context) : WebView(context) {
    /** v1.5.3: set by [destroy]; nothing may call into this WebView afterwards (see evalJs). */
    @Volatile var destroyed = false
        private set

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        onScroll = null; onScrollActivity = null; onPullRefresh = null; onTranslateSelection = null
        super.destroy()
    }

    var onScroll: ((dy: Int, y: Int) -> Unit)? = null

    /** Set only while "Pull to refresh" is on; called once when a top over-scroll pull is released. */
    var onPullRefresh: (() -> Unit)? = null

    /** Called with the action mode when the user picks "Translate" in the text-selection menu. */
    var onTranslateSelection: ((android.view.ActionMode) -> Unit)? = null

    override fun startActionMode(callback: android.view.ActionMode.Callback, type: Int): android.view.ActionMode? =
        super.startActionMode(wrapSelection(callback), type)

    override fun startActionMode(callback: android.view.ActionMode.Callback): android.view.ActionMode? =
        super.startActionMode(wrapSelection(callback))

    private fun wrapSelection(cb: android.view.ActionMode.Callback): android.view.ActionMode.Callback {
        if (onTranslateSelection == null) return cb
        return object : android.view.ActionMode.Callback2() {
            override fun onCreateActionMode(mode: android.view.ActionMode, menu: android.view.Menu): Boolean {
                val r = cb.onCreateActionMode(mode, menu)
                runCatching { menu.add(0, TRANSLATE_ID, 1, "Translate").setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM) }
                return r
            }
            override fun onPrepareActionMode(mode: android.view.ActionMode, menu: android.view.Menu): Boolean = cb.onPrepareActionMode(mode, menu)
            override fun onActionItemClicked(mode: android.view.ActionMode, item: android.view.MenuItem): Boolean {
                if (item.itemId == TRANSLATE_ID) { onTranslateSelection?.invoke(mode); return true }
                return cb.onActionItemClicked(mode, item)
            }
            override fun onDestroyActionMode(mode: android.view.ActionMode) = cb.onDestroyActionMode(mode)
            override fun onGetContentRect(mode: android.view.ActionMode, view: android.view.View, outRect: android.graphics.Rect) {
                if (cb is android.view.ActionMode.Callback2) cb.onGetContentRect(mode, view, outRect) else super.onGetContentRect(mode, view, outRect)
            }
        }
    }

    companion object { private const val TRANSLATE_ID = 0x6e796d }

    init {
        // The WebView scrolls itself; it must not take part in (or fight) nested scrolling with its parents.
        isNestedScrollingEnabled = false
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        onScroll?.invoke(t - oldt, t)
        onScrollActivity?.invoke()
    }

    /** Set only while "Pause blur while scrolling" is on; called on every scroll step (no Compose state here). */
    var onScrollActivity: (() -> Unit)? = null

    // Pull-to-refresh state, plain fields (never Compose state).
    private var startedAtTop = false
    private var overscrolledTop = false
    private var pulledEnough = false
    private var downY = 0f
    private val pullThreshold = 110 * context.resources.displayMetrics.density

    override fun onOverScrolled(scrollX: Int, scrollY: Int, clampedX: Boolean, clampedY: Boolean) {
        super.onOverScrolled(scrollX, scrollY, clampedX, clampedY)
        if (clampedY && scrollY <= 0) overscrolledTop = true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (onPullRefresh != null) when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startedAtTop = scrollY == 0 && !canScrollVertically(-1)
                overscrolledTop = false; pulledEnough = false; downY = event.y
            }
            MotionEvent.ACTION_POINTER_DOWN -> startedAtTop = false // pinch zoom, not a pull
            MotionEvent.ACTION_MOVE -> if (startedAtTop) {
                val dy = event.y - downY
                if (dy < 0 || scrollY > 0) startedAtTop = false
                else if (!pulledEnough && overscrolledTop && dy > pullThreshold) {
                    pulledEnough = true
                    performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                }
            }
            MotionEvent.ACTION_UP -> {
                if (startedAtTop && pulledEnough && scrollY == 0) onPullRefresh?.invoke()
                startedAtTop = false; pulledEnough = false
            }
            MotionEvent.ACTION_CANCEL -> { startedAtTop = false; pulledEnough = false }
        }
        return super.onTouchEvent(event)
    }
}

class BrowserTab(val id: Long, val incognito: Boolean, var parentId: Long? = null) {
    var webView by mutableStateOf<NymWebView?>(null)
    /** URL to load when the WebView is first created (restored / background tabs). */
    var pendingUrl: String? = null

    var url by mutableStateOf<String?>(null)
    var title by mutableStateOf("New tab")
    var progress by mutableIntStateOf(100)
    var loading by mutableStateOf(false)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var showHome by mutableStateOf(true)
    var favicon by mutableStateOf<ImageBitmap?>(null)
    var faviconBitmap: Bitmap? = null
    var thumbnail by mutableStateOf<ImageBitmap?>(null)
    var blockedAds by mutableIntStateOf(0)
    var blockedTrackers by mutableIntStateOf(0)
    var desktopMode by mutableStateOf(false)
    var isSecure by mutableStateOf(false)
    val media = mutableStateListOf<MediaItem>()
    val mediaMeta = mutableStateMapOf<String, MediaMeta>()
    /** Page URL on which the user closed the download bar (it stays hidden there). */
    var mediaBarClosedFor by mutableStateOf<String?>(null)
    /** Document-start scripts registered on this tab's WebView. */
    val scriptHandlers = ArrayList<androidx.webkit.ScriptHandler>(3)
    /** Renderer priority last set on this tab's WebView (-1 = not set yet). */
    var rendererPriority = -1
    /** For a window opened from a link: (link's site, opener's site); its first page must match one. */
    var popupGuard: Pair<String?, String?>? = null
    /** Called for each newly detected media item (used to probe its size). */
    var onMediaAdded: ((MediaItem) -> Unit)? = null

    /** Host of the page currently loaded; read from the network thread. */
    @Volatile var pageHost: String? = null
    @Volatile var shieldOn: Boolean = true
    /** https URL we tried as an upgrade from http, to fall back on failure. */
    @Volatile var upgradedFrom: String? = null

    val blockedTotal get() = blockedAds + blockedTrackers

    // ---- v1.5
    /** Opened by another app (default browser link): after its login hands back to an app, the tab closes. */
    var openedByApp = false
    /** Google showed "Couldn't sign you in / browser may not be secure" on this page. */
    var googleBlocked by mutableStateOf(false)
    /** Last Google sign-in URL before the rejection (re-opened in the system browser). */
    var lastGoogleUrl: String? = null
    /** Full URL of the page currently loaded; read from the network thread. */
    @Volatile var pageUrl: String? = null

    // ---- v1.4
    /** Colour at the top / bottom edge of the page (ARGB), for the status-bar strip and nav-bar icons. */
    var topColor by mutableStateOf<Int?>(null)
    var bottomColor by mutableStateOf<Int?>(null)
    /** The page has its own fixed bottom bar: the floating controls hide while scrolling down instead of a spacer. */
    var fixedBottom by mutableStateOf(false)
    var playingVideo by mutableStateOf<VideoInfo?>(null)
    /** The video that played last on this page (kept after it pauses, so the sheet / player still target it). */
    var lastVideo by mutableStateOf<VideoInfo?>(null)
    /** YouTube watch URL already reloaded once after a player error. */
    var ytReloadedFor: String? = null
    /** YouTube embed error persisted: this tab uses the desktop UA on YouTube. */
    var ytDesktopFallback = false
    /** A video played on this page (its media then belongs to the video toolbar, not the download pill). */
    var sawVideo by mutableStateOf(false)
    var videoBarDismissedFor by mutableStateOf<String?>(null)
    @Volatile var touchOnVideo = false
    /** v1.5.5: when this tab's renderer last went away (elapsedRealtime), to avoid reload loops. */
    var rendererGoneAt = 0L
    var trPhase by mutableStateOf(TrPhase.NONE)
    var trDone by mutableIntStateOf(0)
    var trTotal by mutableIntStateOf(0)
    var trShowingOriginal by mutableStateOf(false)
    var trTarget by mutableStateOf("")
    var trError by mutableStateOf<String?>(null)
    var trBarHidden by mutableStateOf(false)
    /** Language the page declares (<html lang>), primary subtag. */
    var pageLang by mutableStateOf<String?>(null)
    var trOfferDismissed by mutableStateOf(false)
    val blockLog = mutableStateListOf<BlockEntry>()
    /** Home was shown because Back reached the start of history: the next Back leaves the app. */
    var homeViaBack = false
    /** HLS master playlist url -> its qualities (filled lazily by the quality sheet). */
    val hlsVariants = mutableStateMapOf<String, List<com.nymbrows.browser.download.Hls.Variant>>()
    val hlsDuration = mutableStateMapOf<String, Double>()
    /** v1.5.3: renditions the page described (DASH MPDs, Instagram video_versions); main thread only. */
    val reps = ArrayList<com.nymbrows.browser.core.MediaRep>()

    fun addReps(list: List<com.nymbrows.browser.core.MediaRep>) {
        val have = reps.mapTo(HashSet()) { it.url }
        list.forEach { if (have.add(it.url)) reps.add(it) }
        if (reps.size > 600) reps.subList(0, reps.size - 600).clear()
    }

    fun logBlock(url: String, tracker: Boolean) {
        blockLog.add(0, BlockEntry(url, tracker))
        if (blockLog.size > 300) blockLog.removeRange(300, blockLog.size)
    }

    fun resetPageState() {
        blockLog.clear(); playingVideo = null; lastVideo = null; sawVideo = false; videoBarDismissedFor = null; fixedBottom = false
        trPhase = TrPhase.NONE; trDone = 0; trTotal = 0; trShowingOriginal = false; trError = null; trBarHidden = false
        pageLang = null; trOfferDismissed = false
    }

    fun captureThumbnail() {
        val wv = webView ?: return
        if (showHome || wv.width <= 0 || wv.height <= 0 || wv.parent == null) return
        runCatching {
            val scale = 0.4f
            val w = (wv.width * scale).toInt().coerceAtLeast(1)
            val h = (wv.height * scale).toInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
            val c = Canvas(bmp)
            c.scale(scale, scale)
            c.translate(-wv.scrollX.toFloat(), -wv.scrollY.toFloat())
            wv.draw(c)
            thumbnail = bmp.asImageBitmap()
        }
    }

    fun addMedia(item: MediaItem) {
        val i = media.indexOfFirst { it.url == item.url }
        if (i < 0) { media.add(item); onMediaAdded?.invoke(item) }
        else if (item.quality.isNotBlank() && media[i].quality.isBlank()) media[i] = media[i].copy(quality = item.quality)
    }
}
