package net.wzmn.wrappli.manager

import android.app.Activity
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal

/**
 * Asks for the phone's fingerprint, face or screen lock before an app's lock is weakened (turned
 * off, or set to lock less often) in Wrappli: otherwise anyone holding the unlocked phone could
 * open Wrappli and switch the lock off (owner's request). The same kinds of proof as the app's own
 * lock. A phone without a screen lock has nothing to ask (and the app lock does nothing there).
 */
object ConfirmIdentity {
    fun ask(activity: Activity, title: String, subtitle: String, onConfirmed: () -> Unit) {
        if (activity.getSystemService(KeyguardManager::class.java)?.isDeviceSecure != true) { onConfirmed(); return }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) { ScreenLockQuestion.ask(activity, title, subtitle, onConfirmed); return }
        val b = BiometricPrompt.Builder(activity).setTitle(title).setSubtitle(subtitle)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        } else {
            @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(true)
        }
        runCatching {
            b.build().authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onConfirmed()
            })
        }
    }
}
