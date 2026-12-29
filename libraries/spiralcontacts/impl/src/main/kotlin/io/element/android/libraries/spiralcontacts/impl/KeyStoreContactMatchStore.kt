/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.cryptography.api.EncryptionDecryptionService
import io.element.android.libraries.cryptography.api.EncryptionResult
import io.element.android.libraries.cryptography.api.SecretKeyRepository
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.sessionstorage.api.observer.SessionListener
import io.element.android.libraries.sessionstorage.api.observer.SessionObserver
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.ContactMatchStore
import io.element.android.libraries.spiralcontacts.api.E164
import io.element.android.libraries.spiralcontacts.api.LastRound
import io.element.android.libraries.spiralcontacts.api.RoundSaid
import io.element.android.libraries.spiralcontacts.api.StoredContacts
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.time.Instant

/**
 * One file per account in `noBackupFilesDir` (never in a cloud backup or a device transfer), AES-GCM under a Keystore key of its own;
 * the file's and the key's names are a hash of the account, so neither names it. A sign-out, an account deletion (which ends with a
 * sign-out) and a sign-in take the file and the key; so does a token turned invalid ([ContactMatchesStartupHook]).
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<ContactMatchStore>())
class KeyStoreContactMatchStore(
    @ApplicationContext context: Context,
    private val secretKeyRepository: SecretKeyRepository,
    private val encryption: EncryptionDecryptionService,
    private val dispatchers: CoroutineDispatchers,
    sessionObserver: SessionObserver,
) : ContactMatchStore, SessionListener {
    private val directory = File(context.noBackupFilesDir, DIRECTORY)
    private val mutex = Mutex()

    /** Bumped by every write and clear, for [observe]. */
    private val versions = MutableStateFlow<Map<SessionId, Long>>(emptyMap())

    /** Bumped by every clear: a write begun before it is refused. */
    private val generations = HashMap<SessionId, Long>()

    init {
        sessionObserver.addListener(this)
    }

    override suspend fun onSessionDeleted(userId: String, wasLastSession: Boolean) = clear(SessionId(userId))

    /** A sign-in starts with none, also after a sign-out that ended before its clear did. */
    override suspend fun onSessionCreated(userId: String) = clear(SessionId(userId))

    override fun observe(sessionId: SessionId): Flow<Result<List<ContactMatch>>> =
        versions.map { it[sessionId] ?: 0L }.distinctUntilChanged().map { all(sessionId) }

    override suspend fun stored(sessionId: SessionId): Result<StoredContacts> = mutex.withLock { read(sessionId) }

    override suspend fun all(sessionId: SessionId): Result<List<ContactMatch>> = stored(sessionId).map { it.matches }

    override suspend fun forUser(sessionId: SessionId, userId: UserId): Result<List<ContactMatch>> =
        all(sessionId).map { matches -> matches.filter { it.userId == userId } }

    override suspend fun byLocalId(sessionId: SessionId, localId: String): Result<ContactMatch?> =
        all(sessionId).map { matches -> matches.firstOrNull { it.localId == localId } }

    override suspend fun generation(sessionId: SessionId): Long = mutex.withLock { generations.getOrDefault(sessionId, 0L) }

    override suspend fun update(sessionId: SessionId, generation: Long, transform: (List<ContactMatch>) -> List<ContactMatch>): Boolean =
        replace(sessionId, generation) { it.copy(matches = transform(it.matches)) }

    override suspend fun write(
        sessionId: SessionId,
        generation: Long,
        cursor: String?,
        memory: String,
        lastRound: LastRound?,
        transform: (List<ContactMatch>) -> List<ContactMatch>,
    ): Boolean = replace(sessionId, generation) { StoredContacts(transform(it.matches), cursor, memory, lastRound ?: it.lastRound) }

    override suspend fun remember(sessionId: SessionId, generation: Long, memory: String?, lastRound: LastRound?): Boolean =
        replace(sessionId, generation) { it.copy(memory = memory ?: it.memory, lastRound = lastRound ?: it.lastRound) }

    private suspend fun replace(sessionId: SessionId, generation: Long, transform: (StoredContacts) -> StoredContacts): Boolean =
        mutex.withLock {
            if (generation != generations.getOrDefault(sessionId, 0L)) return@withLock false
            val before = read(sessionId).getOrElse { StoredContacts.NONE }
            write(sessionId, transform(before))
                .onFailure {
                    Timber.w("Contact matches could not be written: ${it.javaClass.simpleName}")
                    // The disk refused the new file: the one before it is whole, and stays, with the cursor of a book spread over days.
                    // Anything else is the key's, and one that throws would refuse every later write too: the next starts with a new key
                    if (it !is IOException) withContext(dispatchers.io) { runCatchingExceptions { remove(sessionId) } }
                }
                .isSuccess
                .also { if (it) bump(sessionId) }
        }

    override suspend fun clear(sessionId: SessionId) = mutex.withLock {
        generations[sessionId] = generations.getOrDefault(sessionId, 0L) + 1
        withContext(dispatchers.io) {
            runCatchingExceptions { remove(sessionId) }
                .onFailure { Timber.w("Contact matches could not be cleared: ${it.javaClass.simpleName}") }
        }
        bump(sessionId)
    }

    override suspend fun retainOnly(sessionIds: Set<SessionId>) = mutex.withLock {
        val kept = sessionIds.map(::accountHash).toSet()
        withContext(dispatchers.io) {
            runCatchingExceptions {
                directory.listFiles().orEmpty().filter { it.name.removeSuffix(PARTIAL) !in kept }.forEach { file ->
                    file.delete()
                    secretKeyRepository.deleteKey(KEY_ALIAS_PREFIX + file.name.removeSuffix(PARTIAL))
                }
            }.onFailure { Timber.w("Signed-out accounts' contact matches could not be removed: ${it.javaClass.simpleName}") }
        }
        Unit
    }

    /**
     * What can't be read can't be read again: a Keystore entry that throws, a key that no longer opens the file, a damaged file. The file
     * and the key go, and the account goes on with none; its next refresh fills the store again. Only a failure of that removal is a
     * failure here.
     */
    private suspend fun read(sessionId: SessionId): Result<StoredContacts> = withContext(dispatchers.io) {
        val read = runCatchingExceptions {
            val file = file(sessionId)
            if (!file.exists()) return@runCatchingExceptions StoredContacts.NONE
            val key = secretKeyRepository.getOrCreateKey(keyAlias(sessionId), requiresUserAuthentication = false)
            val plain = encryption.decrypt(key, EncryptionResult.fromBase64(file.readText()))
            decode(plain)
        }
        val failure = read.exceptionOrNull() ?: return@withContext read
        Timber.w("Contact matches could not be read, they are removed: ${failure.javaClass.simpleName}")
        runCatchingExceptions {
            remove(sessionId)
            StoredContacts.NONE
        }
    }

    /** The account's file, what a write left half done, and the key. Throws when they could not be removed. */
    private suspend fun remove(sessionId: SessionId) {
        file(sessionId).delete()
        partial(sessionId).delete()
        secretKeyRepository.deleteKey(keyAlias(sessionId))
    }

    private suspend fun write(sessionId: SessionId, contacts: StoredContacts): Result<Unit> = withContext(dispatchers.io) {
        runCatchingExceptions {
            val key = secretKeyRepository.getOrCreateKey(keyAlias(sessionId), requiresUserAuthentication = false)
            val plain = json.encodeToString(contacts.toStored()).encodeToByteArray()
            val sealed = encryption.encrypt(key, plain).toBase64()
            directory.mkdirs()
            val partial = partial(sessionId)
            try {
                partial.writeText(sealed)
                if (!partial.renameTo(file(sessionId))) throw IOException("rename")
            } catch (e: IOException) {
                partial.delete()
                throw e
            }
        }
    }

    private fun bump(sessionId: SessionId) = versions.update { it + (sessionId to (it[sessionId] ?: 0L) + 1) }

    private fun file(sessionId: SessionId) = File(directory, accountHash(sessionId))

    private fun partial(sessionId: SessionId) = File(directory, accountHash(sessionId) + PARTIAL)

    /** No message and no cause, so that no log or crash report carries what was stored. */
    internal class UnreadableMatches : Exception()

    /** The file's content. Every field has to be there: a file without one is what a build before it wrote, and starts empty. */
    @Serializable
    private data class StoredFile(
        val matches: List<StoredMatch>,
        val cursor: String?,
        val memory: String?,
        @SerialName("last_round") val lastRound: StoredRound?,
    )

    @Serializable
    private data class StoredRound(val said: StoredSaid, @SerialName("until_ms") val untilMs: Long?) {
        fun toLastRound() = LastRound(said.said, untilMs?.let(Instant::fromEpochMilliseconds))
    }

    @Serializable
    private enum class StoredSaid(val said: RoundSaid) {
        @SerialName("checked_all")
        CheckedAll(RoundSaid.CheckedAll),

        @SerialName("left_over")
        LeftOver(RoundSaid.LeftOver),

        @SerialName("failed")
        Failed(RoundSaid.Failed),
    }

    @Serializable
    private data class StoredMatch(
        @SerialName("id") val localId: String,
        @SerialName("lookup_key") val lookupKey: String,
        val number: String,
        @SerialName("user_id") val userId: String,
    ) {
        fun toMatch() = ContactMatch(localId, lookupKey, E164(number), UserId(userId))
    }

    private fun StoredContacts.toStored() = StoredFile(
        matches = matches.map { it.toStored() },
        cursor = cursor,
        memory = memory,
        lastRound = lastRound?.let { round -> StoredSaid.entries.find { it.said == round.said }?.let { StoredRound(it, round.until?.toEpochMilliseconds()) } },
    )

    private fun ContactMatch.toStored() = StoredMatch(localId, lookupKey, number.value, userId.value)

    internal companion object {
        const val DIRECTORY = "spiral_contact_matches"
        private const val PARTIAL = ".partial"
        private const val KEY_ALIAS_PREFIX = "spiral_contact_matches_"

        private val json = Json { ignoreUnknownKeys = true }

        private fun accountHash(sessionId: SessionId): String =
            MessageDigest.getInstance("SHA-256")
                .digest("spiral-contact-matches:v1:${sessionId.value}".encodeToByteArray())
                .take(16)
                .joinToString("") { "%02x".format(it) }

        /** What is stored; [UnreadableMatches] for anything else, which says nothing of what it read. */
        fun decode(plain: ByteArray): StoredContacts = runCatchingExceptions {
            val file = json.decodeFromString<StoredFile>(plain.decodeToString())
            StoredContacts(file.matches.map { it.toMatch() }, file.cursor, file.memory, file.lastRound?.toLastRound())
        }.getOrElse {
            // A decoder's message quotes its input: the numbers and MXIDs
            throw UnreadableMatches()
        }

        fun keyAlias(sessionId: SessionId): String = KEY_ALIAS_PREFIX + accountHash(sessionId)
    }
}
