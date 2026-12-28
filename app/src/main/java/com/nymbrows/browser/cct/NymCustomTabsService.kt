package com.nymbrows.browser.cct

import android.net.Uri
import android.os.Bundle
import androidx.browser.customtabs.CustomTabsService
import androidx.browser.customtabs.CustomTabsSessionToken
import java.util.concurrent.ConcurrentHashMap

/**
 * Makes NymBrows a Custom Tabs provider. Apps (and login SDKs) bind to this service to find a
 * browser that supports Custom Tabs, open a session, then send an ACTION_VIEW intent carrying that
 * session; [com.nymbrows.browser.LinkRouterActivity] shows it in [CustomTabActivity].
 */
class NymCustomTabsService : CustomTabsService() {
    override fun warmup(flags: Long): Boolean = true

    override fun newSession(sessionToken: CustomTabsSessionToken): Boolean {
        sessions[sessionToken.hashCode()] = sessionToken
        return true
    }

    override fun cleanUpSession(sessionToken: CustomTabsSessionToken): Boolean {
        sessions.remove(sessionToken.hashCode())
        return super.cleanUpSession(sessionToken)
    }

    override fun mayLaunchUrl(sessionToken: CustomTabsSessionToken, url: Uri?, extras: Bundle?, otherLikelyBundles: MutableList<Bundle>?): Boolean = true
    override fun extraCommand(commandName: String, args: Bundle?): Bundle? = null
    override fun updateVisuals(sessionToken: CustomTabsSessionToken, bundle: Bundle?): Boolean = false
    override fun requestPostMessageChannel(sessionToken: CustomTabsSessionToken, postMessageOrigin: Uri): Boolean = false
    override fun postMessage(sessionToken: CustomTabsSessionToken, message: String, extras: Bundle?): Int = RESULT_FAILURE_DISALLOWED
    override fun validateRelationship(sessionToken: CustomTabsSessionToken, relation: Int, origin: Uri, extras: Bundle?): Boolean = false
    override fun receiveFile(sessionToken: CustomTabsSessionToken, uri: Uri, purpose: Int, extras: Bundle?): Boolean = false

    companion object {
        /** Sessions opened by client apps (the token in a VIEW intent is matched against these). */
        val sessions = ConcurrentHashMap<Int, CustomTabsSessionToken>()
    }
}
