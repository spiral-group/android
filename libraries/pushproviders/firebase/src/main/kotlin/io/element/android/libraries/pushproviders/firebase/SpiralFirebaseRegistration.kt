/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.pushproviders.firebase

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Firebase's installation id while its auto-init is off (the manifest): nothing is asked of Google before an account that uses
 * Firebase registers for pushes, and Google forgets this install once nobody is signed in any more (A13 § 5.2).
 */
interface SpiralFirebaseRegistration {
    /** The stored id, or the one Google gives within [WAIT_FOR_ID]; `null` without Firebase. Asks Google at every call, as its rule is with auto-init off. */
    suspend fun installationId(): String?

    /** Nobody is signed in any more: Google forgets this install. Returns at once; the work goes on in the app's scope. */
    fun forgetIfLast()

    companion object {
        val WAIT_FOR_ID: Duration = 20.seconds
        val POLL: Duration = 100.milliseconds
        val FORGET_BOUND: Duration = 10.seconds
    }
}

@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
class DefaultSpiralFirebaseRegistration(
    private val firebaseStore: FirebaseStore,
    private val registerFirebaseSession: RegisterFirebaseSession,
    private val unregisterFirebaseSession: UnregisterFirebaseSession,
    private val sessionStore: SessionStore,
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
) : SpiralFirebaseRegistration {
    private val mutex = Mutex()

    override suspend fun installationId(): String? = mutex.withLock {
        val stored = firebaseStore.getInstallationId()
        if (stored != null) {
            // A new id, if Google makes one, comes by onRegistered and registers every session again.
            appCoroutineScope.launch { register() }
            return@withLock stored
        }
        if (!register()) return@withLock null
        // Not fcmInstallationIdFlow(): it reads the value when it is built and listens only once collected, so an id stored in
        // between would be missed.
        withTimeoutOrNull(SpiralFirebaseRegistration.WAIT_FOR_ID) {
            var id = firebaseStore.getInstallationId()
            while (id == null) {
                delay(SpiralFirebaseRegistration.POLL)
                id = firebaseStore.getInstallationId()
            }
            id
        }.also { if (it == null) Timber.w("Firebase gave no installation id in ${SpiralFirebaseRegistration.WAIT_FOR_ID}") }
    }

    override fun forgetIfLast() {
        appCoroutineScope.launch {
            mutex.withLock {
                // A sign-in that came first keeps the id; one that comes during this waits for the lock and registers anew.
                if (sessionStore.numberOfSessions() != 0) return@withLock
                val forgotten = withTimeoutOrNull(SpiralFirebaseRegistration.FORGET_BOUND) {
                    runCatchingExceptions { unregisterFirebaseSession().getOrThrow() }.isSuccess
                }
                if (forgotten != true) Timber.w("Firebase could not forget this install, its id is dropped here anyway")
                firebaseStore.storeInstallationId(null)
            }
        }
    }

    /** False without Firebase: no Play services, or a build without the values of Spiral's project (that check throws). */
    private suspend fun register(): Boolean {
        return runCatchingExceptions { registerFirebaseSession().getOrThrow() }
            .onFailure { Timber.w("Firebase registration failed: ${it.javaClass.simpleName}") }
            .isSuccess
    }
}
