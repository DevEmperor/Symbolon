package net.devemperor.symbolon

import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.widget.Toast

/** Asks for the fingerprint, or for the PIN of the phone, before something that not everybody may do. */
object Identity {
    /** A phone without a screen lock proves nothing. */
    fun possible(context: Context) = context.getSystemService(KeyguardManager::class.java).isDeviceSecure

    /** Where a screen lock is set up. */
    fun setUp() = Intent(DevicePolicyManager.ACTION_SET_NEW_PASSWORD)

    /** Exactly one of [refused] and [done] is called. */
    fun confirm(context: Context, reason: String, refused: () -> Unit = {}, done: () -> Unit) {
        if (!possible(context)) {
            Toast.makeText(context, R.string.identity_none, Toast.LENGTH_LONG).show()
            return refused()
        }
        val prompt = BiometricPrompt.Builder(context).setTitle(reason).apply {
            if (Build.VERSION.SDK_INT >= 30) setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            else @Suppress("DEPRECATION") setDeviceCredentialAllowed(true)
        }.build()
        prompt.authenticate(CancellationSignal(), context.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = done()
            override fun onAuthenticationError(code: Int, text: CharSequence?) = refused()
        })
    }
}
