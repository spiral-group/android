/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.cryptography.api.SecretKeyRepository
import io.element.android.libraries.cryptography.impl.AESEncryptionDecryptionService
import io.element.android.libraries.cryptography.test.SimpleSecretKeyRepository
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.sessionstorage.test.observer.FakeSessionObserver
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.E164
import io.element.android.libraries.spiralcontacts.api.LastRound
import io.element.android.libraries.spiralcontacts.api.RoundSaid
import io.element.android.libraries.spiralcontacts.api.StoredContacts
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.security.UnrecoverableKeyException
import javax.crypto.SecretKey
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class KeyStoreContactMatchStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val keys = BreakableKeys()
    private val observer = FakeSessionObserver()
    private val me = SessionId("@me:spiral.md")
    private val other = SessionId("@other:spiral.md")
    private val olena = ContactMatch("local-1", "0r1-2E4C3A", E164("+380501234567"), UserId("@olena:spiral.md"))
    private val taras = ContactMatch("local-2", "0r2-5F6A7B", E164("+380671234567"), UserId("@taras:spiral.md"))

    private fun TestScope.store() = KeyStoreContactMatchStore(
        context = context,
        secretKeyRepository = keys,
        encryption = AESEncryptionDecryptionService(),
        dispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = true),
        sessionObserver = observer,
    )

    private fun files(): List<File> = File(context.noBackupFilesDir, KeyStoreContactMatchStore.DIRECTORY).listFiles().orEmpty().toList()

    @Test
    fun `what is written is read back, per account`() = runTest {
        val store = store()
        assertThat(store.all(me).getOrThrow()).isEmpty()
        assertThat(store.update(me, store.generation(me)) { listOf(olena, taras) }).isTrue()
        assertThat(store.update(other, store.generation(other)) { listOf(taras) }).isTrue()
        assertThat(store.all(me).getOrThrow()).containsExactly(olena, taras).inOrder()
        assertThat(store.forUser(me, UserId("@olena:spiral.md")).getOrThrow()).containsExactly(olena)
        assertThat(store.byLocalId(me, "local-2").getOrThrow()).isEqualTo(taras)
        assertThat(store.byLocalId(me, "nobody").getOrThrow()).isNull()
        // A new store over the same files reads the same: nothing lives only in memory
        assertThat(store().all(me).getOrThrow()).containsExactly(olena, taras).inOrder()
        assertThat(store().all(other).getOrThrow()).containsExactly(taras)
    }

    @Test
    fun `the cursor and Rust's memory are kept with the matches, stay when they change, and go with them`() = runTest {
        val cursor = "PD9EcajCnThpdwiiNjxGkgkJyMIqwHd5U8ac2CqT8Wk"
        val memory = """{"v":1,"asked":"marks-of-the-book"}"""
        val store = store()
        assertThat(store.stored(me).getOrThrow()).isEqualTo(StoredContacts.NONE)
        assertThat(store.write(me, store.generation(me), cursor, "an older memory") { listOf(olena, taras) }).isTrue()
        // A round that failed early replaces the memory alone
        assertThat(store.remember(me, store.generation(me), memory)).isTrue()
        assertThat(store().stored(me).getOrThrow()).isEqualTo(StoredContacts(listOf(olena, taras), cursor, memory))
        listOf(cursor, "marks", "asked").forEach { assertThat(files().single().readText()).doesNotContain(it) }
        // Somebody whose profile is gone is taken out: the next round still goes on from there
        store.update(me, store.generation(me)) { matches -> matches - taras }
        assertThat(store.stored(me).getOrThrow()).isEqualTo(StoredContacts(listOf(olena), cursor, memory))
        // A round begun before a sign-out brings nothing back
        val generation = store.generation(me)
        observer.onSessionDeleted(me.value)
        assertThat(store.write(me, generation, cursor, memory) { listOf(olena) }).isFalse()
        assertThat(store.remember(me, generation, memory)).isFalse()
        assertThat(store.stored(me).getOrThrow()).isEqualTo(StoredContacts.NONE)
    }

    @Test
    fun `what the last round said is kept sealed beside them, until a round says something else, and goes with them`() = runTest {
        val store = store()
        for (said in RoundSaid.entries - RoundSaid.Nothing) {
            val lastRound = LastRound(said, until = Instant.fromEpochMilliseconds(1_798_000_000_000).takeIf { said == RoundSaid.LeftOver })
            assertThat(store.write(me, store.generation(me), "c", "m", lastRound) { listOf(olena) }).isTrue()
            assertThat(store().stored(me).getOrThrow()).isEqualTo(StoredContacts(listOf(olena), "c", "m", lastRound))
            listOf("said", "until_ms", "1798000000000").forEach { assertThat(files().single().readText()).doesNotContain(it) }
        }
        // By itself, with nothing else to keep; and a round with nothing to say leaves it
        val failed = LastRound(RoundSaid.Failed)
        assertThat(store.remember(me, store.generation(me), memory = null, failed)).isTrue()
        assertThat(store.write(me, store.generation(me), "c2", "m2") { it }).isTrue()
        assertThat(store.remember(me, store.generation(me), "m3")).isTrue()
        assertThat(store.update(me, store.generation(me)) { emptyList() }).isTrue()
        assertThat(store().stored(me).getOrThrow()).isEqualTo(StoredContacts(emptyList(), "c2", "m3", failed))
        assertThat(store.stored(other).getOrThrow()).isEqualTo(StoredContacts.NONE)
        val generation = store.generation(me)
        observer.onSessionDeleted(me.value)
        assertThat(store.remember(me, generation, memory = null, failed)).isFalse()
        assertThat(store().stored(me).getOrThrow()).isEqualTo(StoredContacts.NONE)
        assertThat(files()).isEmpty()
    }

    // No store serves a build that wrote one: an internal build's file is read as any other this build can't read
    @Test
    fun `a file a build before the last round's word wrote starts empty`() = runTest {
        val store = store()
        store.update(me, store.generation(me)) { listOf(olena) }
        val match = """{"id":"local-1","lookup_key":"0r1-2E4C3A","number":"+380501234567","user_id":"@olena:spiral.md"}"""
        val old = """{"matches":[$match],"cursor":null,"memory":"marks"}"""
        val key = keys.getOrCreateKey(KeyStoreContactMatchStore.keyAlias(me), requiresUserAuthentication = false)
        files().single().writeText(AESEncryptionDecryptionService().encrypt(key, old.encodeToByteArray()).toBase64())
        assertThat(store.stored(me).getOrThrow()).isEqualTo(StoredContacts.NONE)
        assertThat(files()).isEmpty()
        assertThat(store.write(me, store.generation(me), "c", "m") { it + taras }).isTrue()
        assertThat(store.all(me).getOrThrow()).containsExactly(taras)
    }

    @Test
    fun `on disk there is no number, no person, no book key and no account`() = runTest {
        val store = store()
        store.update(me, store.generation(me)) { listOf(olena) }
        val file = files().single()
        val bytes = file.readText()
        listOf("380501234567", "olena", "0r1-2E4C3A", "local-1", "spiral.md", "@me").forEach {
            assertThat(bytes).doesNotContain(it)
            assertThat(file.name).doesNotContain(it)
        }
        // Not in a place that is backed up
        assertThat(file.parentFile!!.parentFile).isEqualTo(context.noBackupFilesDir)
    }

    @Test
    fun `a sign-out or an account deletion takes the matches and their key`() = runTest {
        val store = store()
        store.update(me, store.generation(me)) { listOf(olena) }
        store.update(other, store.generation(other)) { listOf(taras) }
        val generation = store.generation(me)
        // Account deletion ends with the session's removal too (AccountDeletion → logoutAfter): one seam for both
        observer.onSessionDeleted(me.value)
        assertThat(store.all(me).getOrThrow()).isEmpty()
        assertThat(store.all(other).getOrThrow()).containsExactly(taras)
        assertThat(files()).hasSize(1)
        assertThat(keys.hasKey(KeyStoreContactMatchStore.keyAlias(me)).first()).isFalse()
        assertThat(keys.hasKey(KeyStoreContactMatchStore.keyAlias(other)).first()).isTrue()
        // A refresh that began before the sign-out writes nothing back
        assertThat(store.update(me, generation) { listOf(olena) }).isFalse()
        assertThat(store.all(me).getOrThrow()).isEmpty()
    }

    @Test
    fun `at the app's start, what signed-out accounts left goes`() = runTest {
        val store = store()
        store.update(me, store.generation(me)) { listOf(olena) }
        store.update(other, store.generation(other)) { listOf(taras) }
        // A sign-out in a process that never made the store: nobody heard it
        val restarted = store()
        restarted.retainOnly(setOf(me))
        assertThat(restarted.all(me).getOrThrow()).containsExactly(olena)
        assertThat(restarted.all(other).getOrThrow()).isEmpty()
        assertThat(files()).hasSize(1)
        assertThat(keys.hasKey(KeyStoreContactMatchStore.keyAlias(other)).first()).isFalse()
        assertThat(keys.hasKey(KeyStoreContactMatchStore.keyAlias(me)).first()).isTrue()
    }

    @Test
    fun `a sign-in starts with none`() = runTest {
        val store = store()
        store.update(me, store.generation(me)) { listOf(olena) }
        observer.onSessionCreated(me.value)
        assertThat(store.all(me).getOrThrow()).isEmpty()
    }

    @Test
    fun `an unreadable file is removed with its key, and the account goes on with none`() = runTest {
        val store = store()
        store.update(me, store.generation(me)) { listOf(olena) }
        files().single().writeText("not what was written")
        assertThat(store.all(me).getOrThrow()).isEmpty()
        assertThat(files()).isEmpty()
        assertThat(keys.hasKey(KeyStoreContactMatchStore.keyAlias(me)).first()).isFalse()
        assertThat(store.update(me, store.generation(me)) { listOf(taras) }).isTrue()
        assertThat(store.all(me).getOrThrow()).containsExactly(taras)
    }

    @Test
    fun `a Keystore entry that throws on every read heals`() = runTest {
        val store = store()
        store.update(me, store.generation(me)) { listOf(olena) }
        // The entry breaks (a restore, a lock-screen change): every getOrCreateKey of it throws until it is deleted
        keys.breakKey(KeyStoreContactMatchStore.keyAlias(me))
        assertThat(store.all(me).getOrThrow()).isEmpty()
        assertThat(files()).isEmpty()
        assertThat(store.update(me, store.generation(me)) { listOf(taras) }).isTrue()
        assertThat(store.all(me).getOrThrow()).containsExactly(taras)
    }

    @Test
    fun `a key that throws before anything was stored is replaced by the next write`() = runTest {
        val store = store()
        // No file, so no read touches the key: only the failed write can remove it
        keys.breakKey(KeyStoreContactMatchStore.keyAlias(me))
        assertThat(store.update(me, store.generation(me)) { listOf(olena) }).isFalse()
        assertThat(store.update(me, store.generation(me)) { listOf(taras) }).isTrue()
        assertThat(store.all(me).getOrThrow()).containsExactly(taras)
    }

    // A full disk: the matches and the cursor of a book spread over days are still good
    @Test
    fun `a write the disk refused leaves what was stored, and nothing half written`() = runTest {
        val store = store()
        store.write(me, store.generation(me), "c1", "m1") { listOf(olena) }
        val file = files().single()
        val inTheWay = File(file.parentFile, file.name + ".partial")
        // A folder where the new file goes: writing it fails as on a full disk
        File(inTheWay, "x").apply { parentFile!!.mkdirs() }.writeText("x")
        assertThat(store.write(me, store.generation(me), "c2", "m2") { listOf(taras) }).isFalse()
        assertThat(store.stored(me).getOrThrow()).isEqualTo(StoredContacts(listOf(olena), "c1", "m1"))
        inTheWay.deleteRecursively()
        assertThat(store.write(me, store.generation(me), "c2", "m2") { it + taras }).isTrue()
        assertThat(store.stored(me).getOrThrow()).isEqualTo(StoredContacts(listOf(olena, taras), "c2", "m2"))
        // What a process that died half way through a write left goes with a sign-out
        inTheWay.writeText("sealed")
        observer.onSessionDeleted(me.value)
        assertThat(files()).isEmpty()
        assertThat(keys.hasKey(KeyStoreContactMatchStore.keyAlias(me)).first()).isFalse()
    }

    @Test
    fun `what can't be decoded says nothing of what was stored`() {
        val payload = """{"matches":[{"id":"local-1","lookup_key":"0r1-2E4C3A","number":"+380501234567","user_id":42}],"cursor":null,"memory":"marks"}"""
        val failure = assertThrows(Exception::class.java) { KeyStoreContactMatchStore.decode(payload.encodeToByteArray()) }
        assertThat(failure.message).isNull()
        assertThat(failure.cause).isNull()
        assertThat(failure.toString()).doesNotContain("380")
        assertThat(failure.stackTraceToString()).doesNotContain("380")
    }

    @Test
    fun `observers see each change`() = runTest {
        val store = store()
        store.update(me, store.generation(me)) { listOf(olena) }
        assertThat(store.observe(me).first().getOrThrow()).containsExactly(olena)
        store.clear(me)
        assertThat(store.observe(me).first().getOrThrow()).isEmpty()
    }
}

/** Keys that can break as a Keystore entry does: every [getOrCreateKey] of a broken alias throws until it is deleted. */
private class BreakableKeys(private val keys: SimpleSecretKeyRepository = SimpleSecretKeyRepository()) : SecretKeyRepository by keys {
    private val broken = mutableSetOf<String>()

    fun breakKey(alias: String) {
        broken += alias
    }

    override suspend fun getOrCreateKey(alias: String, requiresUserAuthentication: Boolean): SecretKey {
        if (alias in broken) throw UnrecoverableKeyException("broken")
        return keys.getOrCreateKey(alias, requiresUserAuthentication)
    }

    override suspend fun deleteKey(alias: String) {
        broken -= alias
        keys.deleteKey(alias)
    }
}
