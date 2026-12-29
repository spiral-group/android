/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.libraries.cryptography.api.EncryptionDecryptionService
import io.element.android.libraries.cryptography.api.EncryptionResult
import io.element.android.libraries.cryptography.impl.AESEncryptionDecryptionService
import io.element.android.libraries.cryptography.test.SimpleSecretKeyRepository
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import io.element.android.libraries.sessionstorage.test.observer.FakeSessionObserver
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.security.GeneralSecurityException
import javax.crypto.SecretKey

/** T3 (§ 3): the redials we keep, by Telecom's UUID — the last 500, emptied with the integration, an account's gone with it. */
@RunWith(RobolectricTestRunner::class)
class KeyStoreCallBackTableTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val keys = SimpleSecretKeyRepository()
    private val observer = FakeSessionObserver()
    private val me = SessionId("@me:spiral.md")
    private val other = SessionId("@other:spiral.md")
    private val olena = CallBackTarget(me, RoomId("!dm:spiral.md"), CallMedia.VIDEO)
    private val group = CallBackTarget(me, RoomId("!family:spiral.md"), CallMedia.AUDIO)
    private val others = CallBackTarget(other, RoomId("!work:spiral.md"), CallMedia.AUDIO)

    private fun TestScope.table(encryption: EncryptionDecryptionService = AESEncryptionDecryptionService()) = KeyStoreCallBackTable(
        context = context,
        secretKeyRepository = keys,
        encryption = encryption,
        dispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = true),
        sessionObserver = observer,
    )

    private val file get() = File(context.noBackupFilesDir, KeyStoreCallBackTable.FILE)

    private fun uuid(n: Int) = "00000000-0000-4000-8000-%012d".format(n)

    @Test
    fun `a kept call is found by its UUID, also by a new table over the same file`() = runTest {
        val table = table()
        assertThat(table.find(uuid(1)).getOrThrow()).isNull()
        table.record(uuid(1), olena)
        table.record(uuid(2), group)
        assertThat(table.find(uuid(1)).getOrThrow()).isEqualTo(olena)
        assertThat(table().find(uuid(2)).getOrThrow()).isEqualTo(group)
        assertThat(table.find(uuid(3)).getOrThrow()).isNull()
    }

    @Test
    fun `it keeps the last 500 calls`() = runTest {
        val table = table()
        repeat(CallBackTable.CAPACITY + 2) { table.record(uuid(it), group) }
        assertThat(table.find(uuid(0)).getOrThrow()).isNull()
        assertThat(table.find(uuid(1)).getOrThrow()).isNull()
        assertThat(table.find(uuid(2)).getOrThrow()).isEqualTo(group)
        assertThat(table.find(uuid(CallBackTable.CAPACITY + 1)).getOrThrow()).isEqualTo(group)
    }

    @Test
    fun `the integration turned off empties it, the key goes with the file`() = runTest {
        val table = table()
        table.record(uuid(1), olena)
        table.clear()
        assertThat(file.exists()).isFalse()
        assertThat(table.find(uuid(1)).getOrThrow()).isNull()
    }

    @Test
    fun `a sign-out takes that account's calls and leaves the others'`() = runTest {
        val table = table()
        table.record(uuid(1), olena)
        table.record(uuid(2), others)
        observer.onSessionDeleted(me.value, wasLastSession = false)
        assertThat(table.find(uuid(1)).getOrThrow()).isNull()
        assertThat(table.find(uuid(2)).getOrThrow()).isEqualTo(others)
        // The last account's sign-out leaves no file behind
        observer.onSessionDeleted(other.value, wasLastSession = true)
        assertThat(file.exists()).isFalse()
    }

    @Test
    fun `a call deleted from the history is forgotten by its ring, which may be known later, in its own account`() = runTest {
        val table = table()
        val (first, second) = SpiralCallQuery(EventId("$1"), rangMillis = 5) to SpiralCallQuery(EventId("$2"), rangMillis = null)
        table.record(uuid(1), olena, first)
        table.record(uuid(2), group)
        table.record(uuid(3), others, first)
        table.record(uuid(4), group)
        table.rang(uuid(2), second)
        // Not one of ours, or gone already
        table.rang(uuid(9), second)
        assertThat(table().rings(me)).containsExactly(first, second).inOrder()
        assertThat(table.find(uuid(2)).getOrThrow()).isEqualTo(group)
        table.forget(me, setOf(first.callId, EventId("$3")))
        assertThat(table.find(uuid(1)).getOrThrow()).isNull()
        assertThat(table.rings(me)).containsExactly(second)
        assertThat(table.rings(other)).containsExactly(first)
        // One whose ring nobody knows stays
        assertThat(table.find(uuid(4)).getOrThrow()).isEqualTo(group)
    }

    @Test
    fun `what an earlier build kept is read, with no ring`() {
        val kept = KeyStoreCallBackTable.decode("""{"calls":[{"id":"u","session":"@me:spiral.md","room":"!r:spiral.md","video":true}]}""".encodeToByteArray())
        assertThat(kept.single().toTarget()).isEqualTo(CallBackTarget(me, RoomId("!r:spiral.md"), CallMedia.VIDEO))
        assertThat(kept.single().toRing()).isNull()
    }

    @Test
    fun `on disk there is no account, room, person or UUID`() = runTest {
        table().record(uuid(7), olena, SpiralCallQuery(EventId("\$ring"), 5))
        val text = file.readText()
        listOf("@me", "spiral.md", "olena", "!dm", uuid(7), "VIDEO", "ring").forEach { assertThat(text).doesNotContain(it) }
        assertThat(file.name).doesNotContain("me")
    }

    @Test
    fun `a file that can't be read is removed, and the table goes on empty`() = runTest {
        val table = table()
        table.record(uuid(1), olena)
        file.writeText("not what we wrote")
        assertThat(table.find(uuid(1)).getOrThrow()).isNull()
        assertThat(file.exists()).isFalse()
        table.record(uuid(2), group)
        assertThat(table.find(uuid(2)).getOrThrow()).isEqualTo(group)
    }

    @Test
    fun `the start keeps the calls of the accounts still here, and none when none is`() = runTest {
        val table = table()
        table.record(uuid(1), olena)
        table.record(uuid(2), others)
        table.retainOnly(setOf(me))
        assertThat(table.find(uuid(1)).getOrThrow()).isEqualTo(olena)
        assertThat(table.find(uuid(2)).getOrThrow()).isNull()
        table.retainOnly(emptySet())
        assertThat(file.exists()).isFalse()
        assertThat(keys.hasKey(KeyStoreCallBackTable.KEY_ALIAS).first()).isFalse()
    }

    @Test
    fun `a write that fails removes the file and its key, and the next write starts afresh`() = runTest {
        val encryption = FailingEncryption()
        val table = table(encryption)
        table.record(uuid(1), olena)
        assertThat(keys.hasKey(KeyStoreCallBackTable.KEY_ALIAS).first()).isTrue()
        encryption.fails = true
        table.record(uuid(2), group)
        assertThat(file.exists()).isFalse()
        assertThat(keys.hasKey(KeyStoreCallBackTable.KEY_ALIAS).first()).isFalse()
        encryption.fails = false
        table.record(uuid(3), group)
        assertThat(table.find(uuid(1)).getOrThrow()).isNull()
        assertThat(table.find(uuid(3)).getOrThrow()).isEqualTo(group)
    }

    /** AES, until it is told to throw as a Keystore key that went bad does. */
    private class FailingEncryption(private val aes: EncryptionDecryptionService = AESEncryptionDecryptionService()) : EncryptionDecryptionService by aes {
        var fails = false

        override fun encrypt(key: SecretKey, input: ByteArray): EncryptionResult {
            if (fails) throw GeneralSecurityException("key")
            return aes.encrypt(key, input)
        }
    }

    @Test
    fun `a call kept twice is found once, as the newest`() = runTest {
        val table = table()
        table.record(uuid(1), olena)
        table.record(uuid(1), group)
        assertThat(table.find(uuid(1)).getOrThrow()).isEqualTo(group)
    }
}
