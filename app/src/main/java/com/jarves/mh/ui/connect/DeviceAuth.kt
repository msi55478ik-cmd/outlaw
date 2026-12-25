package com.jarves.mh.ui.connect

import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat

/**
 * 2.0.0-beta2 Coffre: the phone's own lock before a key is replaced or its last four characters are shown. The app has
 * no androidx.biometric dependency, so this is the platform [BiometricPrompt] (API 28+): fingerprint/face OR the
 * device PIN/pattern/password on API 30+ (setAllowedAuthenticators), on 29 the device-credential fallback, on 28
 * biometrics only. A phone with no screen lock at all cannot prove anything: [onResult] gets [Result.NO_LOCK] and the
 * caller says so (it never pretends the check passed).
 */
object DeviceAuth {
    enum class Result { OK, FAILED, CANCELLED, NO_LOCK }

    fun hasLock(context: Context): Boolean = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    fun authenticate(context: Context, title: String, subtitle: String?, cancelLabel: String, onResult: (Result) -> Unit) {
        if (!hasLock(context)) { onResult(Result.NO_LOCK); return }
        val executor = ContextCompat.getMainExecutor(context)
        val builder = BiometricPrompt.Builder(context).setTitle(title).apply { if (subtitle != null) setSubtitle(subtitle) }
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            Build.VERSION.SDK_INT == Build.VERSION_CODES.Q -> legacyDeviceCredential(builder)
            else -> builder.setNegativeButton(cancelLabel, executor) { _, _ -> onResult(Result.CANCELLED) }
        }
        val prompt = runCatching { builder.build() }.getOrElse { onResult(Result.FAILED); return }
        runCatching {
            prompt.authenticate(CancellationSignal(), executor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = onResult(Result.OK)
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) =
                    onResult(if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED || errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED) Result.CANCELLED else Result.FAILED)
            })
        }.onFailure { onResult(Result.FAILED) }
    }

    @Suppress("DEPRECATION") // API 29 only: setAllowedAuthenticators is API 30.
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q) // called only under SDK_INT == Q (line 30)
    private fun legacyDeviceCredential(builder: BiometricPrompt.Builder) { builder.setDeviceCredentialAllowed(true) }
}
