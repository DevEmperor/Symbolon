package net.devemperor.symbolon

import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.widget.Toast

/** Asks for the fingerprint, or for the PIN of the phone, before something that not everybody may do. */
object Identity {
    fun confirm(context: Context, reason: String, done: () -> Unit) {
        // a phone without a lock proves nothing
        if (!context.getSystemService(KeyguardManager::class.java).isDeviceSecure) {
            return Toast.makeText(context, R.string.identity_none, Toast.LENGTH_LONG).show()
        }
        val prompt = BiometricPrompt.Builder(context).setTitle(reason).apply {
            if (Build.VERSION.SDK_INT >= 30) setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            else @Suppress("DEPRECATION") setDeviceCredentialAllowed(true)
        }.build()
        prompt.authenticate(CancellationSignal(), context.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = done()
        })
    }
}
