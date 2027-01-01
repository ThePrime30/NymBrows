@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.nymbrows.browser.ui

import com.nymbrows.browser.core.evalJs
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import android.view.MotionEvent
import androidx.compose.animation.core.animateFloatAsState
import com.nymbrows.browser.browser.NymWebView
import com.nymbrows.browser.core.GlassStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.animation.core.Animatable
import kotlin.math.roundToInt
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.drawBehind
import com.nymbrows.browser.core.Vault
import com.nymbrows.browser.NymApp
import com.nymbrows.browser.browser.BrowserController
import com.nymbrows.browser.core.ToolbarPosition
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze

enum class Screen { BROWSER, SETTINGS, BOOKMARKS, HISTORY, DOWNLOADS, PLAYLIST }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrowserApp(c: BrowserController, app: NymApp) {
    val s = app.settings
    val haze = remember { HazeState() }
    var screen by remember { mutableStateOf(Screen.BROWSER) }
    var showTabs by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showShield by remember { mutableStateOf(false) }
    var showTranslate by remember { mutableStateOf(false) }
    var shareDialog by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val tab = c.current
    val darkUi = LocalGlass.current.dark
    val cs = MaterialTheme.colorScheme
    val hideStatus = s.hideStatusBar
    val vaultOn = s.dataVault

    // Screens behind the Data Vault ask for fingerprint / screen lock first.
    val openScreen: (Screen) -> Unit = { target ->
        val locked = target == Screen.BOOKMARKS || target == Screen.HISTORY || target == Screen.DOWNLOADS || target == Screen.PLAYLIST
        if (locked) Vault.require(c.activity, vaultOn, target.name.lowercase().replaceFirstChar { it.uppercase() }) { screen = target }
        else screen = target
    }
    LaunchedEffect(c.pendingScreen) {
        c.pendingScreen?.let { n -> c.pendingScreen = null; runCatching { Screen.valueOf(n) }.getOrNull()?.let { openScreen(it) } }
    }

    val onPage = screen == Screen.BROWSER && tab != null && !tab.showHome && c.reader == null && !showTabs && c.customView == null
    val pageTop = tab?.topColor
    val pageBottom = tab?.bottomColor
    // Status-bar strip colour = the page's own top colour (never an empty app-coloured band).
    val stripTarget = if (pageTop != null) Color(pageTop) else cs.background
    // Read only in the draw phase (drawBehind), so the colour animation never recomposes or re-lays out the page.
    val strip = animateColorAsState(stripTarget, tween(220), label = "strip")
    // Same colours as before; the window is only told when a value really changes (not on every recomposition).
    val lightStatus = if (onPage && pageTop != null) luminance(pageTop) > 0.55f else !darkUi
    val lightNav = if (onPage && pageBottom != null) luminance(pageBottom) > 0.55f else !darkUi
    SideEffect {
        val w = c.activity.window
        androidx.core.view.WindowCompat.getInsetsController(w, w.decorView).apply {
            if (isAppearanceLightStatusBars != lightStatus) isAppearanceLightStatusBars = lightStatus
            if (isAppearanceLightNavigationBars != lightNav) isAppearanceLightNavigationBars = lightNav
        }
    }

    if (c.activity.inPip) {
        PipContent(c)
        return
    }

    BackHandler(enabled = true) {
        when {
            c.customView != null -> if (c.fsLocked) c.onFsTouch() else c.exitFullscreen()
            c.selectionTr != null -> c.selectionTr = null
            c.qualitySheetPlaylist != null -> c.qualitySheetPlaylist = null
            c.downloadOffer != null -> c.downloadOffer = null
            c.pickerActive -> { c.pickerActive = false; c.current?.webView?.evalJs("window.__nymPick&&window.__nymPick.close()", null) }
            c.reader != null -> c.reader = null
            editing -> editing = false
            showMenu -> showMenu = false
            showShield -> showShield = false
            showTranslate -> showTranslate = false
            showTabs -> showTabs = false
            screen != Screen.BROWSER -> screen = Screen.BROWSER
            c.findActive -> c.closeFind()
            !c.goBack() -> c.activity.moveTaskToBack(true)
        }
    }

    val top = s.toolbarPosition == ToolbarPosition.TOP
    val imeOpen = WindowInsets.isImeVisible
    val imeState = rememberUpdatedState(imeOpen && !editing)
    // Bar show/hide progress (0 hidden .. 1 shown), animated from a snapshotFlow so a flip never recomposes
    // the WebView host. Bars hide while scrolling down only with "Hide toolbar on scroll" or on pages with
    // their own fixed bottom bar, and while the keyboard is up for a page form.
    val barAnim = remember { Animatable(1f) }
    val editingState = rememberUpdatedState(editing)
    LaunchedEffect(c) {
        snapshotFlow {
            val t = c.current
            val shownNow = !(s.hideBarsOnScroll || t?.fixedBottom == true) || c.barsVisible || t?.showHome == true || editingState.value
            shownNow && !c.findActive && !imeState.value && !s.barsHidden
        }.collectLatest { barAnim.animateTo(if (it) 1f else 0f, tween(220)) }
    }
    val barProgress = remember { barAnim.asState() }

    val anyPanel = editing || showTabs || showMenu || showShield || showTranslate || c.qualitySheetPlaylist != null || c.downloadOffer != null || c.findActive || c.selectionTr != null
    var blurHold by remember { mutableStateOf(false) }
    LaunchedEffect(anyPanel) { if (anyPanel) blurHold = true else { delay(450); blurHold = false } }
    // v1.5.5 (crash fix): a live WebView is never a Haze blur source. Capturing the WebView's GPU draw
    // functor into a second RenderNode every frame for the RenderEffect blur crashed the app (native
    // RenderThread / GPU crash, no Java exception) on some GPUs (MediaTek / Mali, HyperOS, Android 16)
    // with Light frost / Frosted. Real blur now only samples the home page (plain Compose content); while
    // a web page is in the tab, bars and sheets use the tinted glass (the same look as "blur paused").
    val webShown = tab != null && !tab.showHome
    val blurSource = blurSupported && !webShown && (LocalGlass.current.style != GlassStyle.CLEAR || anyPanel || blurHold)
    val webShownState = rememberUpdatedState(webShown)
    val blurPaused = remember(c) { derivedStateOf { c.scrolling.value || webShownState.value } }
    LaunchedEffect(blurSource) { com.nymbrows.browser.core.Breadcrumbs.add("glass: blur source ${if (blurSource) "home" else "off"}") }

    // Root background follows the page so no app-coloured band can ever show around it.
    CompositionLocalProvider(LocalBlurPaused provides blurPaused) {
    Box(Modifier.fillMaxSize().background(if (onPage && pageBottom != null) Color(pageBottom) else cs.background)) {
        // ---------------- page content. The WebView host is outside the blur source and its modifier
        // never changes, so switching the blur never moves, resizes or re-attaches the page.
        Box(Modifier.fillMaxSize()) {
            PageLayer(c, top, hideStatus, editing)
            if (tab == null || tab.showHome) {
                Box(Modifier.fillMaxSize().then(if (blurSource) Modifier.haze(haze) else Modifier)) {
                    HomePage(c, app, onSearchClick = { editing = true }, bottomInset = if (top) 80.dp else 84.dp, topPad = if (top) PieceSize + 12.dp else 0.dp)
                }
            }
        }

        // incognito tabs behind the Data Vault (toolbars stay usable to switch tabs)
        if (vaultOn && tab?.incognito == true && !Vault.unlocked && screen == Screen.BROWSER) {
            VaultLockOverlay("Incognito tab") { Vault.require(c.activity, true, "Incognito tabs") {} }
        }

        // status-bar strip (page colour); in top-toolbar mode it also fills behind the address pill
        if (tab != null && !tab.showHome && !hideStatus) {
            Box(
                Modifier.fillMaxWidth().windowInsetsTopHeight(topSafeInsets())
                    .then(if (top) Modifier.padding(bottom = 0.dp) else Modifier)
                    .drawBehind { drawRect(strip.value) }
            )
            if (top) Box(Modifier.fillMaxWidth().safeTopPadding().height(PieceSize + 12.dp).drawBehind { drawRect(strip.value) })
        } else if (tab != null && !tab.showHome && top) {
            Box(Modifier.fillMaxWidth().safeTopPadding().height(PieceSize + 12.dp).drawBehind { drawRect(strip.value) })
        }

        // progress
        if (tab != null && tab.loading && !tab.showHome) {
            LinearProgressIndicator(
                progress = { tab.progress / 100f },
                modifier = Modifier.fillMaxWidth().then(if (hideStatus) Modifier else Modifier.safeTopPadding()).height(2.5.dp),
                trackColor = Color.Transparent,
            )
        }

        // ---------------- toolbars
        if (tab != null) {
            Toolbars(
                c = c, haze = haze, top = top, shown = barProgress,
                onEdit = { editing = true },
                onTabs = { tab.captureThumbnail(); showTabs = true },
                onMenu = { showMenu = true },
                onShield = { showShield = true },
                onMedia = { c.openQualitySheet(false) },
            )
        }

        // floating media UI: video toolbar while a video plays, download pill for other media
        if (tab != null && !c.findActive && !editing && !imeOpen) {
            if (tab.playingVideo != null && s.videoToolbar && tab.videoBarDismissedFor != tab.url) VideoToolbar(c, haze, barProgress)
            else MediaBar(c, haze, top, barProgress, onOpenSheet = { c.openQualitySheet(false) })
        }

        if (tab != null && !editing) TranslateBar(c, haze, top)

        // Google refused sign-in in this engine: offer the system browser.
        if (tab != null && tab.googleBlocked && onPage) {
            Box(Modifier.fillMaxSize().safeTopPadding().padding(10.dp), contentAlignment = Alignment.TopCenter) {
                GoogleBlockedBanner { c.signInViaSystem(tab) }
            }
        }

        // ⋯ › Hide bars: a small glass handle on the screen edge brings the bars back.
        if (s.barsHidden && screen == Screen.BROWSER && !showTabs && !editing && c.customView == null && c.reader == null) {
            EdgeHandle(s) { c.restoreBars() }
        }

        // find in page
        AnimatedVisibility(c.findActive, enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
            FindBar(c, haze)
        }

        // address editor overlay
        AnimatedVisibility(editing, enter = fadeIn(tween(160)), exit = fadeOut(tween(140))) {
            AddressEditor(c, app, haze, top, onDone = { editing = false })
        }

        // tab switcher
        AnimatedVisibility(showTabs, enter = fadeIn(tween(200)) + scaleIn(initialScale = 1.06f), exit = fadeOut(tween(180)) + scaleOut(targetScale = 1.06f)) {
            TabSwitcher(c, haze, onClose = { showTabs = false })
        }

        SelectionTranslatePopup(c, haze)

        GlassSheet(showMenu, haze, onDismiss = { showMenu = false }) {
            MainMenu(c, app, onClose = { showMenu = false }, onNavigate = { showMenu = false; openScreen(it) },
                onMedia = { showMenu = false; c.openQualitySheet(false) }, onTranslate = { showMenu = false; showTranslate = true })
        }
        GlassSheet(showShield, haze, onDismiss = { showShield = false }) {
            ShieldPanel(c, app, onPrivacySettings = { showShield = false; screen = Screen.SETTINGS }, onBlockElement = { showShield = false; c.startPicker() })
        }
        GlassSheet(showTranslate, haze, onDismiss = { showTranslate = false }) {
            TranslateSheet(c, onClose = { showTranslate = false })
        }
        GlassSheet(c.qualitySheetPlaylist != null, haze, onDismiss = { c.qualitySheetPlaylist = null }) {
            var mode by remember { mutableStateOf(false) }
            c.qualitySheetPlaylist?.let { mode = it }
            QualitySheet(c, mode, onClose = { c.qualitySheetPlaylist = null })
        }
        // v1.5.3: one video, the one on screen
        GlassSheet(c.downloadOffer != null, haze, onDismiss = { c.downloadOffer = null }) {
            var last by remember { mutableStateOf(c.downloadOffer) }
            c.downloadOffer?.let { last = it }
            last?.let { o ->
                DownloadSheetContent(o, onClose = { c.downloadOffer = null },
                    ensurePermission = { retry -> c.activity.ensureStoragePermission(retry) }, onQueued = { c.show(it) })
            }
        }

        // first run: optional, one-tap Telegram invite (nothing is sent or collected)
        GlassSheet(!s.welcomeSeen && screen == Screen.BROWSER, haze, onDismiss = { s.welcomeSeen = true }) {
            WelcomeSheet(
                onJoin = { s.welcomeSeen = true; openTelegram(c) {} },
                onShare = { s.welcomeSeen = true; shareDialog = true },
                onLater = { s.welcomeSeen = true },
            )
        }

        if (shareDialog) ShareExperienceDialog(c) { shareDialog = false }

        // full screens
        AnimatedVisibility(screen != Screen.BROWSER,
            enter = slideInHorizontally(tween(260)) { it / 3 } + fadeIn(tween(200)),
            exit = slideOutHorizontally(tween(220)) { it / 3 } + fadeOut(tween(180))) {
            var shown by remember { mutableStateOf(screen) }
            if (screen != Screen.BROWSER) shown = screen
            val open: (String) -> Unit = { url -> screen = Screen.BROWSER; c.current?.let { c.load(it, url) } ?: c.newTab(url) }
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                when (shown) {
                    Screen.SETTINGS -> SettingsScreen(c, app, onBack = { screen = Screen.BROWSER })
                    Screen.BOOKMARKS -> BookmarksScreen(app, open, onBack = { screen = Screen.BROWSER })
                    Screen.HISTORY -> HistoryScreen(app, open, onBack = { screen = Screen.BROWSER })
                    Screen.DOWNLOADS -> DownloadsScreen(app, onBack = { screen = Screen.BROWSER })
                    Screen.PLAYLIST -> PlaylistScreen(c, onBack = { screen = Screen.BROWSER })
                    Screen.BROWSER -> {}
                }
                // Vault relocks when the app goes to the background.
                if (vaultOn && !Vault.unlocked && shown != Screen.SETTINGS)
                    VaultLockOverlay(shown.name.lowercase().replaceFirstChar { it.uppercase() }) { Vault.require(c.activity, true, "Unlock") {} }
            }
        }


        // reader mode
        AnimatedVisibility(c.reader != null, enter = slideInVertically { it / 4 } + fadeIn(), exit = slideOutVertically { it / 4 } + fadeOut()) {
            var last by remember { mutableStateOf(c.reader) }
            if (c.reader != null) last = c.reader
            last?.let { ReaderView(it, onClose = { c.reader = null }) }
        }

        // fullscreen video
        c.customView?.let { v ->
            AndroidView(
                factory = { ctx ->
                    // Every touch on the video shows our overlay; while locked, touches never reach the video.
                    object : FrameLayout(ctx) {
                        override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
                            if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) c.onFsTouch()
                            return if (c.fsLocked) true else super.dispatchTouchEvent(ev)
                        }
                    }.apply { setBackgroundColor(android.graphics.Color.BLACK) }
                },
                update = { fl ->
                    if (v.parent !== fl) {
                        (v.parent as? ViewGroup)?.removeView(v)
                        fl.removeAllViews()
                        fl.addView(v, FrameLayout.LayoutParams(-1, -1))
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            FullscreenOverlay(c)
        }

        Dialogs(c, app)

        if (s.showFps) FpsOverlay(Modifier.align(Alignment.TopEnd).safeTopPadding().padding(top = 4.dp, end = 8.dp))
    }
    }
}

/**
 * The page layer: the WebView starts below the status bar (whose strip is painted with the
 * page colour) and runs to the bottom edge, under the floating controls, which only overlay it. Its size
 * depends only on settings and the keyboard, never on scrolling. A separate composable with plain
 * parameters, so page-colour, scroll and toolbar changes recompose BrowserApp without touching it.
 */
@Composable
private fun PageLayer(c: BrowserController, top: Boolean, hideStatus: Boolean, editing: Boolean) {
    Box(Modifier.fillMaxSize().webTopInset(top, hideStatus).imeBottomInset(!editing)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        WebHost(c)
    }
}

/** Top offset of the page: below the status bar (unless hidden) and, in top-toolbar mode, below the address pill. */
private fun Modifier.webTopInset(top: Boolean, hideStatus: Boolean): Modifier = composed {
    this.then(if (hideStatus) Modifier else Modifier.safeTopPadding())
        .then(if (top) Modifier.padding(top = PieceSize + 12.dp) else Modifier)
}

/**
 * Keeps a focused page field above the keyboard: the page area shrinks once to the keyboard's final
 * height (no per-frame resizing during the keyboard animation). Never changes while scrolling.
 */
@OptIn(ExperimentalLayoutApi::class)
private fun Modifier.imeBottomInset(enabled: Boolean): Modifier = composed {
    val target = WindowInsets.imeAnimationTarget
    this.layout { m, cons ->
        val b = if (enabled) target.getBottom(this) else 0
        val h = if (cons.hasBoundedHeight) (cons.maxHeight - b).coerceAtLeast(0) else cons.maxHeight
        val p = m.measure(cons.copy(minHeight = minOf(cons.minHeight, h), maxHeight = h))
        layout(p.width, cons.maxHeight.takeIf { cons.hasBoundedHeight } ?: p.height) { p.place(0, 0) }
    }
}

/**
 * Hosts the active tab's WebView in a plain FrameLayout. The WebView always fills this host and the
 * host's modifier is constant, so it is never moved, resized or re-measured by scrolling or by the
 * toolbars (which only overlay it). Pull-to-refresh is handled by [NymWebView] itself.
 */
@Composable
fun WebHost(c: BrowserController) {
    val tab = c.current
    val wv = if (tab != null && !tab.showHome) tab.webView else null
    AndroidView(
        factory = { ctx -> FrameLayout(ctx) },
        update = { container ->
            if (wv != null) {
                if (container.childCount != 1 || container.getChildAt(0) !== wv) {
                    container.removeAllViews()
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    container.addView(wv, FrameLayout.LayoutParams(-1, -1))
                }
            } else if (container.childCount > 0) container.removeAllViews()
        },
        modifier = WebHostModifier,
    )
}

private val WebHostModifier = Modifier.fillMaxSize()

@Composable
private fun PipContent(c: BrowserController) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val v = c.customView
        if (v != null) {
            AndroidView(
                factory = { ctx -> FrameLayout(ctx) },
                update = { fl ->
                    if (v.parent !== fl) {
                        (v.parent as? ViewGroup)?.removeView(v)
                        fl.removeAllViews(); fl.addView(v, FrameLayout.LayoutParams(-1, -1))
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        } else WebHost(c)
    }
}

@Composable
fun auroraBrush(): Brush {
    val cs = MaterialTheme.colorScheme
    val dark = LocalGlass.current.dark
    return Brush.linearGradient(
        listOf(
            cs.primary.copy(alpha = if (dark) 0.35f else 0.22f),
            cs.background,
            cs.tertiary.copy(alpha = if (dark) 0.22f else 0.14f),
        )
    )
}

@Composable
fun rememberImeVisible(): Boolean {
    val density = LocalDensity.current
    return WindowInsets.ime.getBottom(density) > 0
}

/**
 * Top inset for app chrome: the status bar, or the display cutout when the status bar is hidden
 * (fullscreen setting), so bars never slide under the notch. Equal to the status bar inset otherwise.
 */
@Composable
fun topSafeInsets(): WindowInsets =
    WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top)

fun Modifier.safeTopPadding(): Modifier = composed { windowInsetsPadding(topSafeInsets()) }

@Composable
fun topBarInsets(): WindowInsets = TopAppBarDefaults.windowInsets.union(topSafeInsets())

/**
 * Constant insets that keep static toolbars from covering the page (used when "Hide toolbar on scroll"
 * is off). They depend only on the toolbar position setting and system insets, never on scrolling.
 */
fun Modifier.staticBarInsets(top: Boolean): Modifier = composed {
    this.padding(top = if (top) PieceSize + 12.dp else 0.dp)
        .navigationBarsPadding()
        .padding(bottom = PieceSize + 20.dp)
}
