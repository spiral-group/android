/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.pushproviders.firebase

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class SpiralFirebaseRegistrationTest {
    @Test
    fun `a stored id is returned at once, and Google is still asked`() = runTest {
        var registers = 0
        val registration = createRegistration(
            store = InMemoryFirebaseStore("anId"),
            register = {
                registers++
                Result.success(Unit)
            },
        )
        assertThat(registration.installationId()).isEqualTo("anId")
        runCurrent()
        assertThat(registers).isEqualTo(1)
    }

    @Test
    fun `without a stored id it waits for the one Google gives`() = runTest {
        val store = InMemoryFirebaseStore()
        val registration = createRegistration(
            store = store,
            register = {
                // onRegistered stores it a little later, on another thread
                backgroundScope.launch {
                    delay(3.seconds)
                    store.storeInstallationId("newId")
                }
                Result.success(Unit)
            },
        )
        assertThat(registration.installationId()).isEqualTo("newId")
    }

    @Test
    fun `no id within the wait gives none`() = runTest {
        val registration = createRegistration(store = InMemoryFirebaseStore(), register = { Result.success(Unit) })
        val id = async { registration.installationId() }
        advanceTimeBy(SpiralFirebaseRegistration.WAIT_FOR_ID + 1.seconds)
        assertThat(id.isCompleted).isTrue()
        assertThat(id.await()).isNull()
    }

    @Test
    fun `without Firebase no id is waited for`() = runTest {
        val registration = createRegistration(
            store = InMemoryFirebaseStore(),
            // The build has no values of Spiral's project: the check throws instead of answering a failure
            register = { error("Play services not available") },
        )
        assertThat(registration.installationId()).isNull()
        assertThat(testScheduler.currentTime).isEqualTo(0)
    }

    @Test
    fun `two callers at once register once`() = runTest {
        val store = InMemoryFirebaseStore()
        var registers = 0
        val registration = createRegistration(
            store = store,
            register = {
                registers++
                backgroundScope.launch {
                    delay(1.seconds)
                    store.storeInstallationId("newId")
                }
                Result.success(Unit)
            },
        )
        val first = async { registration.installationId() }
        val second = async { registration.installationId() }
        assertThat(first.await()).isEqualTo("newId")
        assertThat(second.await()).isEqualTo("newId")
        runCurrent()
        // The second found the id stored and only asked Google again, as at every start
        assertThat(registers).isEqualTo(2)
    }

    @Test
    fun `the last account gone, Google forgets the install and the id is dropped`() = runTest {
        val store = InMemoryFirebaseStore("anId")
        var unregisters = 0
        val registration = createRegistration(store = store, unregister = {
            unregisters++
            Result.success(Unit)
        })
        registration.forgetIfLast()
        runCurrent()
        assertThat(unregisters).isEqualTo(1)
        assertThat(store.getInstallationId()).isNull()
    }

    @Test
    fun `an account still signed in keeps the id`() = runTest {
        val store = InMemoryFirebaseStore("anId")
        var unregisters = 0
        val registration = createRegistration(
            store = store,
            sessionStore = InMemorySessionStore(listOf(aSessionData())),
            unregister = {
                unregisters++
                Result.success(Unit)
            },
        )
        registration.forgetIfLast()
        runCurrent()
        assertThat(unregisters).isEqualTo(0)
        assertThat(store.getInstallationId()).isEqualTo("anId")
    }

    @Test
    fun `the id is dropped also when Google fails or hangs, and the caller is not held`() = runTest {
        val failing = InMemoryFirebaseStore("anId")
        createRegistration(store = failing, unregister = { error("offline") }).forgetIfLast()
        runCurrent()
        assertThat(failing.getInstallationId()).isNull()

        val hanging = InMemoryFirebaseStore("anId")
        val never = CompletableDeferred<Result<Unit>>()
        createRegistration(store = hanging, unregister = { never.await() }).forgetIfLast()
        // forgetIfLast returned without waiting
        assertThat(hanging.getInstallationId()).isEqualTo("anId")
        advanceTimeBy(SpiralFirebaseRegistration.FORGET_BOUND + 1.seconds)
        assertThat(hanging.getInstallationId()).isNull()
    }

    private fun TestScope.createRegistration(
        store: FirebaseStore = InMemoryFirebaseStore(),
        register: suspend () -> Result<Unit> = { Result.success(Unit) },
        unregister: suspend () -> Result<Unit> = { Result.success(Unit) },
        sessionStore: SessionStore = InMemorySessionStore(),
        scope: CoroutineScope = backgroundScope,
    ) = DefaultSpiralFirebaseRegistration(
        firebaseStore = store,
        registerFirebaseSession = { register() },
        unregisterFirebaseSession = { unregister() },
        sessionStore = sessionStore,
        appCoroutineScope = scope,
    )
}
