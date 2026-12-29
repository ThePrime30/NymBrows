package com.nymbrows.browser

import android.Manifest
import android.app.PictureInPictureParams
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.util.Rational
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.nymbrows.browser.browser.BrowserController
import com.nymbrows.browser.ui.BrowserApp
import com.nymbrows.browser.ui.NymTheme
import com.nymbrows.browser.core.LocalDocs
import com.nymbrows.browser.core.CrashLog
import com.nymbrows.browser.core.Breadcrumbs as Crumb

class MainActivity : androidx.fragment.app.FragmentActivity() {
    lateinit var controller: BrowserController
    var inPip by mutableStateOf(false)
        private set

    private var pendingAfterPermission: (() -> Unit)? = null
    private var pendingPermissionResult: ((Boolean) -> Unit)? = null

    private val fileChooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val cb = controller.fileCallback
        controller.fileCallback = null
        cb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res.resultCode, res.data))
    }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val granted = result.values.all { it }
        pendingPermissionResult?.invoke(granted); pendingPermissionResult = null
        if (granted) pendingAfterPermission?.invoke()
        pendingAfterPermission = null
    }

    private val roleLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Crumb.add("MainActivity.onCreate saved=${savedInstanceState != null}")
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        controller = BrowserController(this)
        val launchUrl = urlFromIntent(intent)
        // Crash-loop safe start: after a native crash (or a renderer exit that took the app down) soon after
        // launch, NymBrows opens on a blank new tab and leaves the previous tabs unloaded and unrestored
        // ("Restore tabs" in the notice brings them back), so a page that crashes can't stop the app from starting.
        val safe = com.nymbrows.browser.core.SafeMode.session
        val restored = !safe && com.nymbrows.browser.core.CrashLog.guard("restoreSession", false) { controller.restoreSession(select = true) }
        Crumb.add("tabs: safe=$safe restored=$restored count=${controller.tabs.size}")
        when {
            launchUrl != null -> controller.newTab(launchUrl).openedByApp = fromApp(intent)
            !restored || safe -> controller.newTab()
        }
        val app = NymApp.get(this)
        handleSpecialIntent(intent)
        applyStatusBarMode(force = true)
        setContent {
            NymTheme(app.settings) {
                BrowserApp(controller, app)
                com.nymbrows.browser.updater.UpdateHost()
            }
        }
        if (savedInstanceState == null) com.nymbrows.browser.updater.AppUpdater.onLaunch(this)
        if (savedInstanceState == null) offerCrashLog()
        watchLayout()
        // Staying up 30 s counts as a clean start (two of them end safe mode); a minute clears the Java crash counter.
        window.decorView.postDelayed({ com.nymbrows.browser.core.SafeMode.markCleanStart() }, com.nymbrows.browser.core.SafeMode.CLEAN_AFTER_MS)
        window.decorView.postDelayed({ com.nymbrows.browser.core.CrashLog.markHealthy(); com.nymbrows.browser.core.WebCompat.markHealthy(this) }, 60_000)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            // Download progress notifications; ask once on first launch.
            val p = getSharedPreferences("nym_settings", 0)
            if (!p.getBoolean("asked_notif", false)) {
                p.edit().putBoolean("asked_notif", true).apply()
                permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            }
        }
    }

    /**
     * After a crash, offer to share the crash log (nothing is sent unless the user shares it). In a
     * crash-safe session the same dialog says so and offers "Restore tabs".
     */
    private fun offerCrashLog() {
        val report = com.nymbrows.browser.core.CrashLog.pendingReport()
        val safe = com.nymbrows.browser.core.SafeMode.session
        val canRestore = safe && com.nymbrows.browser.core.SafeMode.hasBackup()
        if (report == null && !safe) return
        runCatching {
            val msg = StringBuilder()
            if (report != null) msg.append("A crash log was saved on this phone. Share it with the developer (for example in the Telegram group) so the problem can be fixed. It contains the error details, app and Android versions, and no browsing data.")
            if (safe) {
                if (msg.isNotEmpty()) msg.append("\n\n")
                msg.append("Safe start: NymBrows closed soon after starting last time, so it opened a new tab instead of your tabs. The refresh rate is set to Auto for this session.")
                if (canRestore) msg.append(" Tap Restore tabs to bring your tabs back (they load when you open them).")
            }
            val b = android.app.AlertDialog.Builder(this)
                .setTitle(if (report != null) "NymBrows closed unexpectedly" else "Safe start")
                .setMessage(msg.toString())
                .setCancelable(false)
            if (report != null) {
                b.setPositiveButton("Share crash log") { _, _ -> shareCrashLog(com.nymbrows.browser.core.CrashLog.shareText()); com.nymbrows.browser.core.CrashLog.clearReport() }
                b.setNegativeButton("Dismiss") { _, _ -> com.nymbrows.browser.core.CrashLog.clearReport() }
                if (canRestore) b.setNeutralButton("Restore tabs") { _, _ -> com.nymbrows.browser.core.CrashLog.clearReport(); controller.restoreKeptTabs() }
            } else {
                if (canRestore) b.setPositiveButton("Restore tabs") { _, _ -> controller.restoreKeptTabs() }
                b.setNegativeButton("OK", null)
            }
            b.show()
        }.onFailure { com.nymbrows.browser.core.CrashLog.caught("offerCrashLog", it) }
        if (report != null && report.isEmpty()) com.nymbrows.browser.core.CrashLog.clearReport()
    }

    /** Shares the crash log as a .txt file (FileProvider) with a short summary as the message text. */
    fun shareCrashLog(text: String) {
        val log = com.nymbrows.browser.core.CrashLog.compact(text, com.nymbrows.browser.core.CrashLog.MAX_SHARE)
        val summary = "NymBrows crash log (${BuildConfig.VERSION_NAME}, ${BuildConfig.VERSION_CODE}) attached as a text file."
        val uri = runCatching {
            val dir = java.io.File(filesDir, "crash").apply { mkdirs() }
            val f = java.io.File(dir, "nymbrows-crash-log.txt")
            f.writeText(log)
            androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", f)
        }.onFailure { com.nymbrows.browser.core.CrashLog.caught("shareCrashLog file", it) }.getOrNull()
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "NymBrows crash log")
        if (uri != null) {
            send.putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TEXT, summary)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = android.content.ClipData.newRawUri("nymbrows-crash-log.txt", uri)
        } else send.putExtra(Intent.EXTRA_TEXT, log) // no file could be written: the (compact) text itself
        runCatching { startActivity(Intent.createChooser(send, "Share crash log").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
            .onFailure { com.nymbrows.browser.core.CrashLog.caught("shareCrashLog", it) }
    }

    /**
     * Records window size and system-bar inset changes as breadcrumbs (read-only: it never changes the
     * layout). Many changes in a short time are noted once as a possible layout loop.
     */
    private fun watchLayout() {
        val v = window.decorView
        var last = ""
        val times = ArrayDeque<Long>()
        var warned = false
        v.viewTreeObserver.addOnGlobalLayoutListener {
            runCatching {
                val ins = androidx.core.view.ViewCompat.getRootWindowInsets(v)
                val sb = ins?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: -1
                val nb = ins?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: -1
                val ime = ins?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: -1
                val sVis = ins?.isVisible(WindowInsetsCompat.Type.statusBars())
                val key = "${v.width}x${v.height} status=$sb${if (sVis == false) "(hidden)" else ""} nav=$nb ime=$ime"
                if (key != last) {
                    last = key
                    Crumb.add("layout $key")
                    val now = android.os.SystemClock.uptimeMillis()
                    times.addLast(now)
                    while (times.isNotEmpty() && now - times.first() > 3000) times.removeFirst()
                    if (times.size >= 8 && !warned) { warned = true; Crumb.add("layout changed ${times.size} times in 3 s (possible loop)") }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (handleSpecialIntent(intent)) return
        urlFromIntent(intent)?.let { controller.newTab(it).openedByApp = fromApp(intent) }
    }

    /** Applies Settings › Display › Refresh rate to this window (the WebView and all UI follow the window). */
    fun applyRefreshRate() {
        com.nymbrows.browser.core.DisplayRate.apply(this, NymApp.get(this).settings.refreshRate)
    }

    override fun onStart() {
        super.onStart()
        Crumb.add("MainActivity.onStart")
        if (::controller.isInitialized) controller.onStartApp()
    }

    private fun handleSpecialIntent(i: Intent?): Boolean {
        if (i?.action == com.nymbrows.browser.download.DownloadService.ACTION_SHOW_DOWNLOADS) { controller.pendingScreen = "DOWNLOADS"; return true }
        // A local HTML / XHTML document (file manager, mail attachment…): opened from a private copy.
        if (i?.action == Intent.ACTION_VIEW && LocalDocs.isLocal(i.data)) { openLocalDocument(i.data!!); return true }
        return false
    }

    /**
     * Copies a local HTML document (content:// or file://) into NymBrows' own storage and opens it in a
     * new tab through NymBrows' FileProvider, so the tab still loads after the sending app's temporary read
     * permission is gone (and after a restart). The copy runs off the main thread; the newest 20 are kept.
     */
    private fun openLocalDocument(uri: Uri) {
        val ctx = applicationContext
        Thread {
            val res = runCatching { LocalDocs.copy(ctx, uri) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                res.onSuccess { u -> controller.newTab(u) }
                    .onFailure { CrashLog.caught("openLocalDocument", it); controller.show("Couldn't open this file") }
            }
        }.apply { name = "nym-open-doc" }.start()
    }

    override fun onStop() {
        super.onStop()
        Crumb.add("MainActivity.onStop")
        if (!isChangingConfigurations && !inPip) controller.onStopApp()
        // Data Vault locks again whenever NymBrows leaves the screen.
        if (!isChangingConfigurations) com.nymbrows.browser.core.Vault.lock()
    }

    private fun urlFromIntent(i: Intent?): String? {
        i ?: return null
        return when (i.action) {
            Intent.ACTION_VIEW -> i.dataString?.takeIf { it.startsWith("http") }
            Intent.ACTION_WEB_SEARCH -> i.getStringExtra(android.app.SearchManager.QUERY)?.let {
                com.nymbrows.browser.core.UrlUtil.toUrl(it, NymApp.get(this).settings)
            }
            // 1.5.3 (versionCode 14): system / app search requests and "Search with NymBrows" in the text-selection menu.
            Intent.ACTION_SEARCH -> runCatching { i.getStringExtra(android.app.SearchManager.QUERY) }.getOrNull()
                ?.trim()?.takeIf { it.isNotEmpty() }?.let { com.nymbrows.browser.core.UrlUtil.toUrl(it, NymApp.get(this).settings) }
            Intent.ACTION_PROCESS_TEXT -> runCatching { i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString() }.getOrNull()
                ?.trim()?.take(2000)?.takeIf { it.isNotEmpty() }?.let { com.nymbrows.browser.core.UrlUtil.toUrl(it, NymApp.get(this).settings) }
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { text ->
                val link = Regex("https?://\\S+").find(text)?.value
                link ?: com.nymbrows.browser.core.UrlUtil.toUrl(text, NymApp.get(this).settings)
            }
            else -> null
        }
    }

    fun launchFileChooser(params: WebChromeClient.FileChooserParams): Boolean {
        return try {
            val intent = params.createIntent()
            if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            fileChooser.launch(Intent.createChooser(intent, "Choose file"))
            true
        } catch (e: Exception) {
            controller.fileCallback = null
            false
        }
    }

    /** Requests runtime permissions; invokes [onResult] with whether all were granted. */
    fun requestPermissions(perms: Array<String>, onResult: (Boolean) -> Unit) {
        val missing = perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) { onResult(true); return }
        pendingPermissionResult = onResult
        permissionLauncher.launch(missing.toTypedArray())
    }

    /** On Android 9 and below DownloadManager needs storage permission for public Downloads. */
    fun ensureStoragePermission(retry: () -> Unit): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) return true
        pendingAfterPermission = retry
        permissionLauncher.launch(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE))
        return false
    }

    fun setFullscreen(on: Boolean) {
        Crumb.add("setFullscreen $on")
        val c = WindowCompat.getInsetsController(window, window.decorView)
        if (on) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            c.show(WindowInsetsCompat.Type.systemBars())
            applyStatusBarMode(force = true)
        }
    }

    private var defaultCutoutMode: Int? = null

    /** Applies the "Hide status bar (fullscreen)" setting. The navigation bar is left untouched. */
    fun applyStatusBarMode(force: Boolean = false) {
        if (::controller.isInitialized && controller.customView != null) return // fullscreen video owns the bars
        val hide = NymApp.get(this).settings.hideStatusBar
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val lp = window.attributes
            val base = defaultCutoutMode ?: lp.layoutInDisplayCutoutMode.also { defaultCutoutMode = it }
            val want = if (!hide) base
                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            if (lp.layoutInDisplayCutoutMode != want) {
                lp.layoutInDisplayCutoutMode = want
                window.attributes = lp
            }
        }
        val c = WindowCompat.getInsetsController(window, window.decorView)
        // Only when the status bar is not already in the wanted state: a repeated hide / show on every
        // resume and focus change could start an insets (and page resize) loop on some OEM builds.
        val visible = androidx.core.view.ViewCompat.getRootWindowInsets(window.decorView)?.isVisible(WindowInsetsCompat.Type.statusBars())
        if (hide) {
            if (c.systemBarsBehavior != WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE)
                c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (force || visible == true || (visible == null && lastStatusHidden != true)) { c.hide(WindowInsetsCompat.Type.statusBars()); Crumb.add("status bar hide") }
        } else if (force || visible == false || (visible == null && lastStatusHidden != false)) { c.show(WindowInsetsCompat.Type.statusBars()); Crumb.add("status bar show") }
        lastStatusHidden = hide
    }

    /** The status bar state this activity asked for last (null = not yet). */
    private var lastStatusHidden: Boolean? = null
    private var focusPosted = false

    override fun onResume() {
        super.onResume()
        Crumb.add("MainActivity.onResume")
        applyStatusBarMode()
        applyRefreshRate()
        com.nymbrows.browser.updater.AppUpdater.onResume(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        Crumb.add("window focus $hasFocus")
        // Debounced: focus can flicker while dialogs / the keyboard come and go.
        if (hasFocus && NymApp.get(this).settings.hideStatusBar && !focusPosted) {
            focusPosted = true
            window.decorView.postDelayed({ focusPosted = false; if (hasWindowFocus()) applyStatusBarMode() }, 250)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Crumb.add("configuration: orientation=${newConfig.orientation} ${newConfig.screenWidthDp}x${newConfig.screenHeightDp}dp")
    }

    private fun fromApp(i: Intent?): Boolean = runCatching { i?.getBooleanExtra(EXTRA_FROM_APP, false) == true }.getOrDefault(false)

    companion object {
        /** Set by [LinkRouterActivity] when another app opened the link. */
        const val EXTRA_FROM_APP = "com.nymbrows.browser.FROM_APP"
    }

    /**
     * Guarded orientation change: some OEM builds / Android 8.0 throw here ("Only fullscreen opaque
     * activities can request orientation"); the error is logged and the screen simply keeps its orientation.
     */
    fun setOrientationGuarded(o: Int): Boolean = com.nymbrows.browser.core.CrashLog.guard("setOrientation", false) {
        if (isFinishing || isDestroyed) return@guard false
        runCatching { if (requestedOrientation != o) { Crumb.add("requestedOrientation $o"); requestedOrientation = o }; true }
            .getOrElse { com.nymbrows.browser.core.CrashLog.caught("setOrientation", it); false }
    }

    fun enterPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            controller.show("Picture-in-picture isn't supported on this device"); return
        }
        runCatching {
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
        }.onFailure { controller.show("Couldn't start floating video") }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (NymApp.get(this).settings.autoPip && controller.customView != null) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }

    /** True when NymBrows holds Android's browser role (Settings › Default apps › Browser app). */
    fun isDefaultBrowser(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = getSystemService(RoleManager::class.java)
            rm != null && rm.isRoleAvailable(RoleManager.ROLE_BROWSER) && rm.isRoleHeld(RoleManager.ROLE_BROWSER)
        } else {
            val r = packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            r?.activityInfo?.packageName == packageName
        }
    }.getOrDefault(false)

    fun requestDefaultBrowser() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
                if (rm.isRoleHeld(RoleManager.ROLE_BROWSER)) { controller.show("NymBrows is already your default browser"); return }
                roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_BROWSER)); return
            }
        }
        val ok = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
            runCatching { startActivity(Intent(AndroidSettings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) }.isSuccess
        if (!ok) runCatching { startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
            .onFailure { controller.show("Open Android Settings › Apps › Default apps to choose NymBrows") }
    }

    override fun onPause() {
        super.onPause()
        Crumb.add("MainActivity.onPause")
        controller.onPause()
    }

    override fun onDestroy() {
        Crumb.add("MainActivity.onDestroy")
        if (::controller.isInitialized) controller.onDestroy()
        super.onDestroy()
    }
}
