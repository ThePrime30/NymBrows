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
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        controller = BrowserController(this)
        val launchUrl = urlFromIntent(intent)
        // v1.5.5 safe start: after a crash soon after launch, restored tabs stay unloaded (they load when
        // opened) and NymBrows opens on a new tab, so a page that crashes can't stop the app from starting.
        val safe = com.nymbrows.browser.core.CrashLog.safeStart()
        val restored = com.nymbrows.browser.core.CrashLog.guard("restoreSession", false) { controller.restoreSession(select = !safe) }
        when {
            launchUrl != null -> controller.newTab(launchUrl).openedByApp = fromApp(intent)
            !restored || safe -> controller.newTab()
        }
        val app = NymApp.get(this)
        handleSpecialIntent(intent)
        applyStatusBarMode()
        setContent {
            NymTheme(app.settings) {
                BrowserApp(controller, app)
                com.nymbrows.browser.updater.UpdateHost()
            }
        }
        if (savedInstanceState == null) com.nymbrows.browser.updater.AppUpdater.onLaunch(this)
        if (savedInstanceState == null) offerCrashLog()
        // Running for a minute counts as a healthy start (ends safe mode).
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

    /** v1.5.5: after a crash, offer to share the crash log (nothing is sent unless the user shares it). */
    private fun offerCrashLog() {
        val report = com.nymbrows.browser.core.CrashLog.pendingReport() ?: return
        runCatching {
            android.app.AlertDialog.Builder(this)
                .setTitle("NymBrows closed unexpectedly")
                .setMessage("A crash log was saved on this phone. Share it with the developer (for example in the Telegram group) so the problem can be fixed. It contains the error details, app and Android versions, and no browsing data.")
                .setPositiveButton("Share crash log") { _, _ -> shareCrashLog(com.nymbrows.browser.core.CrashLog.shareText()); com.nymbrows.browser.core.CrashLog.clearReport() }
                .setNegativeButton("Dismiss") { _, _ -> com.nymbrows.browser.core.CrashLog.clearReport() }
                .setCancelable(false)
                .show()
        }.onFailure { com.nymbrows.browser.core.CrashLog.caught("offerCrashLog", it) }
        if (report.isEmpty()) com.nymbrows.browser.core.CrashLog.clearReport()
    }

    fun shareCrashLog(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "NymBrows crash log")
            .putExtra(Intent.EXTRA_TEXT, text.take(90_000))
        runCatching { startActivity(Intent.createChooser(send, "Share crash log")) }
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
        if (::controller.isInitialized) controller.onStartApp()
    }

    private fun handleSpecialIntent(i: Intent?): Boolean {
        if (i?.action == com.nymbrows.browser.download.DownloadService.ACTION_SHOW_DOWNLOADS) { controller.pendingScreen = "DOWNLOADS"; return true }
        return false
    }

    override fun onStop() {
        super.onStop()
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
        val c = WindowCompat.getInsetsController(window, window.decorView)
        if (on) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            c.show(WindowInsetsCompat.Type.systemBars())
            applyStatusBarMode()
        }
    }

    private var defaultCutoutMode: Int? = null

    /** Applies the "Hide status bar (fullscreen)" setting. The navigation bar is left untouched. */
    fun applyStatusBarMode() {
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
        if (hide) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.statusBars())
        } else c.show(WindowInsetsCompat.Type.statusBars())
    }

    override fun onResume() {
        super.onResume()
        applyStatusBarMode()
        applyRefreshRate()
        com.nymbrows.browser.updater.AppUpdater.onResume(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && NymApp.get(this).settings.hideStatusBar) applyStatusBarMode()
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
        runCatching { if (requestedOrientation != o) requestedOrientation = o; true }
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
        controller.onPause()
    }

    override fun onDestroy() {
        if (::controller.isInitialized) controller.onDestroy()
        super.onDestroy()
    }
}
