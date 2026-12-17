/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.owner

import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.annotation.StringRes
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import kotlinx.coroutines.suspendCancellableCoroutine
import timber.log.Timber
import kotlin.coroutines.resume

/** What the device-owner check came to (W10 §§ 8.2, 8.9). */
enum class OwnerCheck {
    Passed,

    /** The phone has no secure screen lock, so nothing can check its owner. */
    NoDeviceCredential,

    /** Cancelled, locked out, or an error: nothing happens. */
    Cancelled,
}

/** The phone's own owner check: biometrics, else the screen lock's PIN, pattern or password. */
fun interface DeviceOwnerCheck {
    /** @param reason what the prompt says the check is for. */
    suspend fun check(@StringRes reason: Int): OwnerCheck
}

/** The check needs the activity on screen, so it is made in the composition. */
fun interface DeviceOwnerCheckProvider {
    @Composable
    fun rememberDeviceOwnerCheck(): DeviceOwnerCheck
}

@ContributesBinding(AppScope::class)
class DefaultDeviceOwnerCheckProvider : DeviceOwnerCheckProvider {
    @Composable
    override fun rememberDeviceOwnerCheck(): DeviceOwnerCheck {
        val context = LocalContext.current
        return remember(context) { BiometricDeviceOwnerCheck(context.findFragmentActivity()) }
    }
}

private class BiometricDeviceOwnerCheck(private val activity: FragmentActivity?) : DeviceOwnerCheck {
    override suspend fun check(@StringRes reason: Int): OwnerCheck {
        val activity = activity ?: return OwnerCheck.Cancelled.also { Timber.w("No activity for the owner check") }
        if (activity.getSystemService(KeyguardManager::class.java)?.isDeviceSecure != true) return OwnerCheck.NoDeviceCredential
        // Strong biometrics or the credential from Android 11; before it the library takes that pair only with weak biometrics
        val authenticators = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BIOMETRIC_STRONG or DEVICE_CREDENTIAL
        } else {
            BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        }
        val canAuthenticate = BiometricManager.from(activity).canAuthenticate(authenticators)
        if (canAuthenticate != BiometricManager.BIOMETRIC_SUCCESS) Timber.w("The owner check may not run here: $canAuthenticate")
        return suspendCancellableCoroutine { continuation ->
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        if (continuation.isActive) continuation.resume(OwnerCheck.Passed)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        Timber.i("The owner check ended without passing: $errorCode")
                        val end = if (errorCode == BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL) OwnerCheck.NoDeviceCredential else OwnerCheck.Cancelled
                        if (continuation.isActive) continuation.resume(end)
                    }
                    // onAuthenticationFailed: a finger or a face that didn't match, and the prompt stays
                },
            )
            prompt.authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle(activity.getString(reason))
                    .setAllowedAuthenticators(authenticators)
                    .build()
            )
            continuation.invokeOnCancellation { prompt.cancelAuthentication() }
        }
    }
}

internal tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}
