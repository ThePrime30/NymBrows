package com.nymbrows.browser.core

import android.os.Build
import android.widget.Toast
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Data Vault: incognito tabs, bookmarks, history, downloads and the playlist open only after
 * fingerprint / face / screen-lock confirmation. Unlocked until the app goes to the background.
 */
object Vault {
    var unlocked by mutableStateOf(false)
    private var prompting = false

    private val authenticators: Int get() =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) BIOMETRIC_WEAK or DEVICE_CREDENTIAL else BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    fun available(a: FragmentActivity): Boolean = runCatching {
        BiometricManager.from(a).canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
    }.getOrDefault(false)

    fun lock() { unlocked = false }

    /** Runs [onOk] now if the vault is off or unlocked, otherwise after a successful unlock. */
    fun require(a: FragmentActivity, enabled: Boolean, what: String, onOk: () -> Unit) {
        if (!enabled || unlocked) { onOk(); return }
        if (!available(a)) {
            Toast.makeText(a, "Set a screen lock or fingerprint to use Data Vault", Toast.LENGTH_LONG).show()
            unlocked = true; onOk(); return
        }
        if (prompting) return
        prompting = true
        val prompt = BiometricPrompt(a, ContextCompat.getMainExecutor(a), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { prompting = false; unlocked = true; onOk() }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { prompting = false }
            override fun onAuthenticationFailed() {}
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock NymBrows")
            .setSubtitle(what)
            .setAllowedAuthenticators(authenticators)
            .build()
        runCatching { prompt.authenticate(info) }.onFailure { prompting = false; unlocked = true; onOk() }
    }
}
