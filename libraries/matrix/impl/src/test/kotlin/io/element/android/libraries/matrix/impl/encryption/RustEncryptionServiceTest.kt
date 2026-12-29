/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.encryption

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.matrix.api.encryption.RecoveryKeyException
import io.element.android.libraries.matrix.api.encryption.RecoveryState
import io.element.android.libraries.matrix.api.encryption.identity.IdentityState
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiClient
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiEncryption
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiSyncService
import io.element.android.libraries.matrix.impl.sync.RustSyncService
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.matrix.rustcomponents.sdk.NoHandle
import org.matrix.rustcomponents.sdk.SpiralRecoveryException
import org.matrix.rustcomponents.sdk.SyncServiceState
import org.matrix.rustcomponents.sdk.UserIdentity
import org.matrix.rustcomponents.sdk.VerificationState
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.matrix.rustcomponents.sdk.RecoveryException as RustRecoveryException
import org.matrix.rustcomponents.sdk.RecoveryState as RustRecoveryState

/** What the first run's identity gate reads (A12-A14 § 6.2): a missing identity is an answer, not a failure. */
@OptIn(ExperimentalCoroutinesApi::class)
class RustEncryptionServiceTest {
    @Test
    fun `no identity yet answers null`() = runTest {
        val result = createService { null }.getUserIdentity(A_USER_ID, fallbackToServer = true)
        assertThat(result.isSuccess).isTrue()
        assertThat(result.getOrNull()).isNull()
    }

    @Test
    fun `an identity answers its state`() = runTest {
        assertThat(createService { FakeUserIdentity(isVerified = true) }.getUserIdentity(A_USER_ID).getOrNull()).isEqualTo(IdentityState.Verified)
        assertThat(createService { FakeUserIdentity(isVerified = false) }.getUserIdentity(A_USER_ID).getOrNull()).isEqualTo(IdentityState.Pinned)
        assertThat(createService { FakeUserIdentity(isVerified = false, hasViolation = true) }.getUserIdentity(A_USER_ID).getOrNull())
            .isEqualTo(IdentityState.VerificationViolation)
    }

    @Test
    fun `a failed lookup is a failure`() = runTest {
        val result = createService { error("offline") }.getUserIdentity(A_USER_ID)
        assertThat(result.isFailure).isTrue()
    }

    // A sign-out waits for it (2026-12-23): the server is back, and the next turn is seconds away
    @Test
    fun `whether another device could confirm this one is checked at once when asked, else at the next turn`() = runTest {
        var isOnline = false
        var checks = 0
        val service = createService(
            hasDevicesToVerifyAgainst = {
                checks++
                if (isOnline) false else error("offline")
            },
        ) { null }
        advanceTimeBy(1.seconds)
        assertThat(service.hasDevicesToVerifyAgainst.value.dataOrNull()).isNull()
        assertThat(checks).isEqualTo(1)
        isOnline = true
        advanceTimeBy(1.seconds)
        assertThat(checks).isEqualTo(1)
        service.checkDevicesToVerifyAgainstNow()
        advanceTimeBy(1.seconds)
        assertThat(service.hasDevicesToVerifyAgainst.value.dataOrNull()).isFalse()
        assertThat(checks).isEqualTo(2)
        // Asked for once, checked once: the turns go on as before
        advanceTimeBy(3.seconds)
        assertThat(checks).isEqualTo(2)
        advanceTimeBy(2.seconds)
        assertThat(checks).isEqualTo(3)
    }

    // Cut halfway, a recovery leaves the device verified and its backup unconnected: old messages wait for keys, and the key is asked for again
    @Test
    fun `a recovery goes to its end though the screen that asked for it left`() = runTest {
        var isFinished = false
        val service = createService(
            recoverWithKey = {
                delay(1.seconds)
                isFinished = true
            },
        ) { null }
        val screen = launch { service.recover("a key") }
        advanceTimeBy(500.milliseconds)
        screen.cancel()
        advanceTimeBy(1.seconds)
        assertThat(isFinished).isTrue()
    }

    // Back leaves it running: the first run's page and Chats wait for it, and nothing may leave them waiting for good
    @Test
    fun `a recovery is said to run from its call to its end, whatever the end`() = runTest {
        val ends: Map<String, suspend () -> Unit> = mapOf(
            "done" to {},
            "refused" to { throw SpiralRecoveryException.KeyRefused() },
            "not done" to { throw SpiralRecoveryException.NotDone("no network") },
            "an error" to { error("anything") },
            "cancelled" to { throw CancellationException("cancelled") },
        )
        for ((name, end) in ends) {
            val service = createService(
                recoverWithKey = {
                    delay(1.seconds)
                    end()
                },
            ) { null }
            for (use in listOf(service::recover, service::checkRecoveryKey)) {
                assertThat(service.isRecovering.value).isFalse()
                val screen = launch { use("a key") }
                advanceTimeBy(500.milliseconds)
                assertThat(service.isRecovering.value).isTrue()
                screen.cancel()
                runCurrent()
                assertWithMessage("$name: its screen left").that(service.isRecovering.value).isTrue()
                advanceTimeBy(600.milliseconds)
                assertWithMessage("$name: its end").that(service.isRecovering.value).isFalse()
            }
        }
    }

    // Seen on the staging walk, 2026-12-24: after Back a refused key and a lost network ended without a word
    @Test
    fun `a failure of a recovery whose screen left is kept until it is said or a key is given again, one told at once isn't`() = runTest {
        var error: Throwable? = SpiralRecoveryException.KeyRefused()
        val service = createService(
            recoverWithKey = {
                delay(1.seconds)
                error?.let { throw it }
            },
        ) { null }
        assertThat(service.recover("a key").isFailure).isTrue()
        assertThat(service.unsaidRecoveryFailure.value).isNull()

        suspend fun giveAKeyAndLeave() {
            val screen = launch { service.recover("a key") }
            delay(500.milliseconds)
            assertThat(service.unsaidRecoveryFailure.value).isNull()
            screen.cancel()
            delay(600.milliseconds)
        }
        giveAKeyAndLeave()
        assertThat(service.unsaidRecoveryFailure.value).isInstanceOf(RecoveryKeyException.KeyRefused::class.java)
        error = SpiralRecoveryException.NotDone("no network")
        giveAKeyAndLeave()
        assertThat(service.unsaidRecoveryFailure.value).isInstanceOf(RecoveryKeyException.NotDone::class.java)
        service.recoveryFailureSaid()
        assertThat(service.unsaidRecoveryFailure.value).isNull()
        error = null
        giveAKeyAndLeave()
        assertThat(service.unsaidRecoveryFailure.value).isNull()
    }

    @Test
    fun `one recovery at a time, the second waits for the first`() = runTest {
        val running = mutableListOf<String>()
        val seen = mutableListOf<List<String>>()
        val service = createService(
            recoverWithKey = { key ->
                running += key
                seen += running.toList()
                delay(1.seconds)
                running -= key
            },
        ) { null }
        launch { service.recover("the first") }
        launch { service.checkRecoveryKey("the second") }
        advanceTimeBy(500.milliseconds)
        assertThat(seen).containsExactly(listOf("the first"))
        advanceTimeBy(2.seconds)
        assertThat(seen).containsExactly(listOf("the first"), listOf("the second")).inOrder()
    }

    /** A service whose recovery takes a second, and [calls] of what replaces the key, the backup or the identity. */
    private fun TestScope.aServiceRecovering(
        calls: MutableList<String>,
        verificationState: VerificationState = VerificationState.UNVERIFIED,
        end: () -> Unit = { throw SpiralRecoveryException.NotDone("no network") },
    ): RustEncryptionService {
        val service = createService(
            FakeFfiEncryption(
                spiralRecoverAndFixBackupResult = {
                    delay(1.seconds)
                    end()
                },
                verificationStateResult = { verificationState },
                replacesKeysResult = { calls += it },
            )
        )
        launch { service.recover("a key") }
        runCurrent()
        return service
    }

    // `activateRecoveryKey` goes the same way, but its key is made by the native library, which these tests don't have
    @Test
    fun `whatever replaces the key or the backup waits for a running recovery`() = runTest {
        val replacing: Map<String, suspend (RustEncryptionService) -> Unit> = mapOf(
            "enableBackups" to { it.enableBackups() },
            "enableRecovery" to { it.enableRecovery(waitForBackupsToUpload = false) },
            "disableRecovery" to { it.disableRecovery() },
            "resetRecoveryKey" to { it.resetRecoveryKey() },
            "resetIdentity" to { it.startIdentityReset() },
        )
        for ((name, replace) in replacing) {
            val calls = mutableListOf<String>()
            val service = aServiceRecovering(calls)
            launch { replace(service) }
            advanceTimeBy(900.milliseconds)
            assertWithMessage("$name beside the recovery").that(calls).isEmpty()
            advanceTimeBy(200.milliseconds)
            assertWithMessage("$name after it").that(calls).containsExactly(name)
        }
    }

    // The first run goes on with what the key opened: the reset asked for meanwhile would delete it
    @Test
    fun `a reset that waited isn't run once the key has verified the device`() = runTest {
        val calls = mutableListOf<String>()
        val service = aServiceRecovering(calls, VerificationState.VERIFIED, end = {})
        val reset = async { service.startIdentityReset() }
        advanceTimeBy(2.seconds)
        assertThat(reset.await().isFailure).isTrue()
        assertThat(calls).isEmpty()
        // Asked for afterwards, it is the person's own decision
        assertThat(service.startIdentityReset().isSuccess).isTrue()
        assertThat(calls).containsExactly("resetIdentity")
    }

    // The device signs itself before the backup's key is asked for: with that request lost, the history is one try away
    @Test
    fun `a reset that waited isn't run once the key has verified the device, though the recovery wasn't done`() = runTest {
        val calls = mutableListOf<String>()
        var state = VerificationState.UNVERIFIED
        val service = createService(
            FakeFfiEncryption(
                verificationStateResult = { state },
                spiralRecoverAndFixBackupResult = {
                    delay(1.seconds)
                    state = VerificationState.VERIFIED
                    throw SpiralRecoveryException.NotDone("no network")
                },
                replacesKeysResult = { calls += it },
            )
        )
        launch { service.recover("a key") }
        runCurrent()
        val reset = async { service.startIdentityReset() }
        advanceTimeBy(2.seconds)
        assertThat(reset.await().isFailure).isTrue()
        assertThat(calls).isEmpty()
    }

    @Test
    fun `a reset that waited is run when the key left the device unverified`() = runTest {
        val calls = mutableListOf<String>()
        val service = aServiceRecovering(calls, VerificationState.UNVERIFIED, end = {})
        val reset = async { service.startIdentityReset() }
        advanceTimeBy(2.seconds)
        assertThat(reset.await().isSuccess).isTrue()
        assertThat(calls).containsExactly("resetIdentity")
    }

    @Test
    fun `a reset whose wait was left is never run`() = runTest {
        val calls = mutableListOf<String>()
        val service = aServiceRecovering(calls)
        val reset = launch { service.startIdentityReset() }
        advanceTimeBy(500.milliseconds)
        reset.cancel()
        advanceTimeBy(5.seconds)
        assertThat(calls).isEmpty()
    }

    // The state that says the key is there comes a moment after the call's end: Chats would ask for the key once more in between
    @Test
    fun `a recovery that went well runs until its state is here, for a second at most`() = runTest {
        val encryption = FakeFfiEncryption(spiralRecoverAndFixBackupResult = {}, recoveryStateResult = RustRecoveryState.INCOMPLETE)
        val service = createService(encryption, isSyncing = true)
        runCurrent()
        assertThat(service.recoveryStateStateFlow.value).isEqualTo(RecoveryState.INCOMPLETE)
        // A secret that wasn't imported leaves it as it was
        launch { service.recover("a key") }
        advanceTimeBy(900.milliseconds)
        assertThat(service.isRecovering.value).isTrue()
        advanceTimeBy(200.milliseconds)
        assertThat(service.isRecovering.value).isFalse()
        launch { service.recover("a key") }
        advanceTimeBy(100.milliseconds)
        assertThat(service.isRecovering.value).isTrue()
        encryption.recoveryStateListener!!.onUpdate(RustRecoveryState.ENABLED)
        runCurrent()
        assertThat(service.recoveryStateStateFlow.value).isEqualTo(RecoveryState.ENABLED)
        assertThat(service.isRecovering.value).isFalse()
    }

    // The sign-in may replace a backup whose key is of no use; whoever only checks their key must have nothing replaced
    @Test
    fun `the recovery and the check of a key are two calls of the SDK's`() = runTest {
        val calls = mutableListOf<String>()
        val service = createService(
            FakeFfiEncryption(
                spiralRecoverAndFixBackupResult = { calls += "recover and fix the backup with $it" },
                spiralRecoverResult = { calls += "recover with $it" },
            )
        )
        assertThat(service.recover("a key").isSuccess).isTrue()
        assertThat(calls).containsExactly("recover and fix the backup with a key")
        calls.clear()
        assertThat(service.checkRecoveryKey("another key").isSuccess).isTrue()
        assertThat(calls).containsExactly("recover with another key")
    }

    /** What [error] of the SDK's is to the person who recovers, and to the one who checks their key. */
    private suspend fun TestScope.failuresOf(error: Throwable): List<Throwable?> {
        val service = createService(recoverWithKey = { throw error }) { null }
        return listOf(service.recover("a key"), service.checkRecoveryKey("a key")).map { it.exceptionOrNull() }
    }

    @Test
    fun `a key that Rust says was refused is called wrong`() = runTest {
        val refused = SpiralRecoveryException.KeyRefused()
        for (failure in failuresOf(refused)) {
            assertThat(failure).isInstanceOf(RecoveryKeyException.KeyRefused::class.java)
            assertThat(failure).hasCauseThat().isSameInstanceAs(refused)
        }
    }

    @Test
    fun `a secret that wasn't imported is no failure of a right key`() = runTest {
        assertThat(failuresOf(SpiralRecoveryException.SecretsNotImported("a stale secret"))).containsExactly(null, null)
    }

    @Test
    fun `a recovery that wasn't done says nothing of the key, nor does an error that Rust doesn't name`() = runTest {
        val errors = listOf(
            SpiralRecoveryException.NotDone("no network"),
            // The SDK's own word for a refused key, which it also has for a request that failed
            RustRecoveryException.SecretStorage("refused"),
            RustRecoveryException.Import("a secret"),
            IllegalStateException(),
        )
        for (error in errors) {
            for (failure in failuresOf(error)) {
                assertWithMessage("$error").that(failure).isInstanceOf(RecoveryKeyException.NotDone::class.java)
                assertThat(failure).hasCauseThat().isSameInstanceAs(error)
            }
        }
    }

    private fun TestScope.createService(
        hasDevicesToVerifyAgainst: () -> Boolean = { true },
        recoverWithKey: suspend (String) -> Unit = {},
        userIdentity: (String) -> UserIdentity?,
    ) = createService(
        FakeFfiEncryption(
            userIdentityResult = userIdentity,
            hasDevicesToVerifyAgainstResult = hasDevicesToVerifyAgainst,
            spiralRecoverAndFixBackupResult = recoverWithKey,
            spiralRecoverResult = recoverWithKey,
        )
    )

    private fun TestScope.createService(encryption: FakeFfiEncryption, isSyncing: Boolean = false) = RustEncryptionService(
        client = FakeFfiClient(encryption = encryption),
        syncService = RustSyncService(
            FakeFfiSyncService(state = SyncServiceState.RUNNING.takeIf { isSyncing }),
            testCoroutineDispatchers().io,
            backgroundScope,
        ),
        sessionCoroutineScope = backgroundScope,
        dispatchers = testCoroutineDispatchers(),
    )

    private class FakeUserIdentity(private val isVerified: Boolean, private val hasViolation: Boolean = false) : UserIdentity(NoHandle) {
        override fun isVerified() = isVerified
        override fun hasVerificationViolation() = hasViolation
    }
}
