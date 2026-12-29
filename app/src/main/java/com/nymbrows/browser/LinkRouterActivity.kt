package com.nymbrows.browser

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.provider.Browser
import androidx.browser.customtabs.CustomTabsIntent
import com.nymbrows.browser.cct.CustomTabActivity
import com.nymbrows.browser.core.AuthHosts

/**
 * Entry point for http(s) links from other apps (NymBrows as default browser / Custom Tabs provider).
 * Invisible: it decides where the link goes and finishes immediately.
 *  - A Custom Tabs intent (it carries EXTRA_SESSION), or a login / OAuth URL another app opened,
 *    goes to the compact [CustomTabActivity], which runs inside the calling app's task so closing it
 *    (or the login finishing) returns straight to that app.
 *  - Everything else opens as a normal tab in [MainActivity].
 */
class LinkRouterActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { route(intent) }.onFailure {
            // Last resort: open the plain link in the main browser.
            runCatching { startActivity(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(intent?.data).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    private fun callerPackage(i: Intent): String? {
        val ref = runCatching { referrer }.getOrNull()
        val fromRef = if (ref?.scheme == "android-app") ref.host else null
        return fromRef ?: runCatching { i.getStringExtra(Browser.EXTRA_APPLICATION_ID) }.getOrNull() ?: runCatching { callingPackage }.getOrNull()
    }

    private fun route(i: Intent) {
        val url = i.dataString
        val caller = callerPackage(i)
        val fromOtherApp = caller != null && caller != packageName
        // Extras from other apps can hold classes we can't unparcel: never let that crash the router.
        val isCct = runCatching { i.hasExtra(CustomTabsIntent.EXTRA_SESSION) || i.hasExtra(EXTRA_SESSION_ID) }.getOrDefault(false)
        val web = url != null && (url.startsWith("http://") || url.startsWith("https://"))
        if (web && (isCct || (fromOtherApp && AuthHosts.looksLikeLogin(url)))) {
            val t = Intent(i).setClass(this, CustomTabActivity::class.java)
            t.putExtra(CustomTabActivity.EXTRA_LANDSCAPE, resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
            t.putExtra(CustomTabActivity.EXTRA_CALLER, caller)
            t.flags = i.flags and (Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
            // Started for a result (some login SDKs): hand the result channel to the custom tab, not to this router.
            if (callingActivity != null && t.flags and Intent.FLAG_ACTIVITY_NEW_TASK == 0) t.addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT)
            runCatching { startActivity(t) }.onFailure { openMain(i, fromOtherApp) }
        } else openMain(i, fromOtherApp)
    }

    private fun openMain(i: Intent, fromOtherApp: Boolean) {
        val m = Intent(i).setClass(this, MainActivity::class.java)
        // Keep the sender's read grant for a local document (content://) so NymBrows can copy it.
        m.flags = Intent.FLAG_ACTIVITY_NEW_TASK or (i.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
        m.putExtra(MainActivity.EXTRA_FROM_APP, fromOtherApp)
        startActivity(m)
    }

    companion object {
        private const val EXTRA_SESSION_ID = "androidx.browser.customtabs.extra.SESSION_ID"
    }
}
