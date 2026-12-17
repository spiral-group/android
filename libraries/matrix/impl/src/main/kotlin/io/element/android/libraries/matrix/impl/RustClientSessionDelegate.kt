/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.impl

import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.core.log.logger.LoggerTag
import io.element.android.libraries.matrix.impl.core.SdkBackgroundTaskError
import io.element.android.libraries.matrix.impl.mapper.toSessionData
import io.element.android.libraries.matrix.impl.paths.getSessionPaths
import io.element.android.libraries.matrix.impl.util.anonymizedTokens
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.services.analytics.api.AnalyticsService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers // AGENT-PLATFORM
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow // AGENT-PLATFORM
import kotlinx.coroutines.flow.first // AGENT-PLATFORM
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull // AGENT-PLATFORM
import org.matrix.rustcomponents.sdk.ClientDelegate
import org.matrix.rustcomponents.sdk.ClientSessionDelegate
import org.matrix.rustcomponents.sdk.Session
import timber.log.Timber
import uniffi.matrix_sdk_common.BackgroundTaskFailureReason
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext // AGENT-PLATFORM
import kotlin.time.Duration // AGENT-PLATFORM
import kotlin.time.Duration.Companion.milliseconds

private val loggerTag = LoggerTag("RustClientSessionDelegate")

/**
 * This class is responsible for handling the session data for the Rust SDK.
 *
 * It implements both [ClientSessionDelegate] and [ClientDelegate] to react to session data updates and auth errors.
 *
 * IMPORTANT: you must set the [client] property as soon as possible so [didReceiveAuthError] can work properly.
 * Since [didReceiveAuthError] does not tell which session is concerned, each client must have its own instance.
 */
class RustClientSessionDelegate(
    private val sessionStore: SessionStore,
    private val appCoroutineScope: CoroutineScope,
    private val analyticsService: AnalyticsService,
    // AGENT-PLATFORM: where a held auth error is replayed; its handling blocks on the session store
    private val replayContext: CoroutineContext = Dispatchers.IO,
) : ClientSessionDelegate, ClientDelegate {
    // Used to ensure several calls to `didReceiveAuthError` don't trigger multiple logouts
    private val isLoggingOut = AtomicBoolean(false)

    // This Client needs to be set up as soon as possible so `didReceiveAuthError` can work properly.
    private var client: WeakReference<RustMatrixClient> = WeakReference(null)

    /**
     * Sets the [ClientDelegate] for the [RustMatrixClient], and keeps a reference to the client so it can be used later.
     */
    fun bindClient(client: RustMatrixClient) {
        this.client = WeakReference(client)
    }

    /**
     * AGENT-PLATFORM: a sign-out asked for by the person holds auth errors back while the server is asked (ANDROID-PLAN A16).
     *
     * Holds back auth errors while a sign-out the person asked for waits for the server, so the server's own answer doesn't start a second
     * teardown. False if a teardown already runs: the server ended the session first.
     */
    fun holdAuthErrors(): Boolean = synchronized(holdLock) {
        val isFree = !isLoggingOut.getAndSet(true)
        if (isFree) isHolding = true
        isFree
    }

    /**
     * After a sign-out the server refused: auth errors end the session again, and one that came meanwhile does it now, off the caller's
     * thread. The SDK says so once per refused request, and a stopped sync may send none for a while.
     */
    fun releaseAuthErrors(endSession: Boolean = false) {
        val held = synchronized(holdLock) {
            isHolding = false
            isLoggingOut.set(false)
            // AGENT-PLATFORM: endSession, the account's credentials are known to be gone (A16-5): as the server's own sign-out
            heldAuthErrorSignal.value = false
            (heldAuthError ?: false.takeIf { endSession }).also { heldAuthError = null }
        }
        if (held != null) appCoroutineScope.launch(replayContext) { didReceiveAuthError(held) }
    }

    /** AGENT-PLATFORM: whether an auth error came while they are held (A16-5). */
    fun hasHeldAuthError(): Boolean = synchronized(holdLock) { heldAuthError != null }

    /**
     * AGENT-PLATFORM: whether an auth error came while they are held, or comes within [timeout] (A16-5). The SDK says so from a task of its
     * own, after the refused request has already returned to its caller.
     */
    suspend fun awaitHeldAuthError(timeout: Duration): Boolean =
        hasHeldAuthError() || withTimeoutOrNull(timeout) { heldAuthErrorSignal.first { it } } != null

    // AGENT-PLATFORM: true from the held auth error until the release, for awaitHeldAuthError
    private val heldAuthErrorSignal = MutableStateFlow(false)

    // AGENT-PLATFORM: holding, recording and releasing are one critical section, so no auth error falls between them
    private val holdLock = Any()

    /** Under [holdLock]. */
    private var isHolding = false

    /** Under [holdLock]: while [isHolding], the soft-logout flag of the auth error that came, to be replayed by [releaseAuthErrors]. */
    private var heldAuthError: Boolean? = null

    /**
     * Clears the current client reference.
     */
    fun clearCurrentClient() {
        this.client.clear()
    }

    // This always runs on a background thread, so we *can* do blocking calls here, although we should avoid doing heavy work
    override fun saveSessionInKeychain(session: Session) {
        Timber.tag(loggerTag.value).i("Saving new session info for user ${session.userId} after a token refresh")
        runCatchingExceptions {
            val existingData = runBlocking { sessionStore.getSession(session.userId) } ?: return

            if (existingData.accessToken == session.accessToken) {
                Timber.tag(loggerTag.value).e("Access token is the same as the one already stored, this should not happen after a token refresh!")
                return
            }

            if (existingData.refreshToken == session.refreshToken) {
                Timber.tag(loggerTag.value).e("Refresh token is the same as the one already stored, this should not happen after a token refresh!")
                return
            }

            val (anonymizedAccessToken, anonymizedRefreshToken) = session.anonymizedTokens()
            Timber.tag(loggerTag.value).i(
                "Saving new session data with token: access token '$anonymizedAccessToken' and refresh token '$anonymizedRefreshToken'. " +
                    "Was token valid: ${existingData.isTokenValid}"
            )
            val newData = session.toSessionData(
                isTokenValid = true,
                loginType = existingData.loginType,
                passphrase = existingData.passphrase,
                sessionPaths = existingData.getSessionPaths(),
            )
            runBlocking { sessionStore.updateData(newData) }
            Timber.tag(loggerTag.value).i("Saved new session data.")
        }.onFailure {
            Timber.tag(loggerTag.value).e(it, "Failed to save new session data.")
        }
    }

    // This always runs on a background thread, so we *can* do blocking calls here, although we should avoid doing heavy work
    override fun didReceiveAuthError(isSoftLogout: Boolean) {
        runCatchingExceptions {
            Timber.tag(loggerTag.value).w("didReceiveAuthError(isSoftLogout=$isSoftLogout)")
            // AGENT-PLATFORM: held while a sign-out the person asked for waits for the server
            val isHeld = synchronized(holdLock) {
                if (isHolding) {
                    heldAuthError = isSoftLogout
                    heldAuthErrorSignal.value = true
                }
                isHolding
            }
            if (isHeld) {
                Timber.tag(loggerTag.value).w("didReceiveAuthError -> held while the server is asked to sign out")
                return
            }
            if (isLoggingOut.getAndSet(true).not()) {
                Timber.tag(loggerTag.value).v("didReceiveAuthError -> do the cleanup")
                // TODO handle isSoftLogout parameter.
                val currentClient = client.get()
                if (currentClient == null) {
                    Timber.tag(loggerTag.value).w("didReceiveAuthError -> no client, exiting")
                    isLoggingOut.set(false)
                    return
                }
                val existingData = runBlocking { sessionStore.getSession(currentClient.sessionId.value) }
                val (anonymizedAccessToken, anonymizedRefreshToken) = existingData.anonymizedTokens()
                Timber.tag(loggerTag.value).d(
                    "Removing session data with access token '$anonymizedAccessToken' " +
                        "and refresh token '$anonymizedRefreshToken'."
                )
                if (existingData != null) {
                    // Set isTokenValid to false
                    val newData = existingData.copy(isTokenValid = false)
                    runBlocking { sessionStore.updateData(newData) }
                    Timber.tag(loggerTag.value).d("Invalidated session data with access token: '$anonymizedAccessToken'.")
                } else {
                    Timber.tag(loggerTag.value).d("No session data found.")
                }
                appCoroutineScope.launch { currentClient.logout(userInitiated = false, ignoreSdkError = true) }
            } else {
                Timber.tag(loggerTag.value).v("didReceiveAuthError -> already cleaning up")
            }
        }.onFailure {
            Timber.tag(loggerTag.value).e(it, "Failed to remove session data.")
            // AGENT-PLATFORM: nothing was started, so the next auth error, or a sign-out, can try again
            isLoggingOut.set(false)
        }
    }

    override fun onBackgroundTaskErrorReport(taskName: String, error: BackgroundTaskFailureReason) {
        val backgroundTaskError = SdkBackgroundTaskError(taskName, error)
        Timber.e(backgroundTaskError, "SDK background task failed")
        analyticsService.trackError(backgroundTaskError)

        if (error is BackgroundTaskFailureReason.Panic) {
            appCoroutineScope.launch {
                // The SDK failed in an unrecoverable way, so it will have indeterminate behaviour now.
                // Crash the app instead after a small delay to send the error.
                delay(500.milliseconds)
                throw backgroundTaskError
            }
        }
    }

    override fun retrieveSessionFromKeychain(userId: String): Session {
        // This should never be called, as it's only used for multi-process setups
        error("retrieveSessionFromKeychain should never be called for Android")
    }
}
