/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral

import io.element.android.libraries.core.extensions.mapFailure
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind
import io.element.android.libraries.matrix.api.spiral.SpiralClient
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistory
import io.element.android.libraries.matrix.api.spiral.media.SpiralArtifactFetchException
import io.element.android.libraries.matrix.api.spiral.media.SpiralEncryptedUpload
import io.element.android.libraries.matrix.impl.exception.mapClientException
import io.element.android.libraries.matrix.impl.media.toRustMediaSource
import io.element.android.libraries.matrix.impl.spiral.calls.RustSpiralCallHistory
import io.element.android.libraries.matrix.impl.spiral.presence.RustSpiralPresenceService
import io.element.android.libraries.matrix.impl.spiral.profile.RustSpiralProfileFieldsService
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.ClientException
import org.matrix.rustcomponents.sdk.SpiralContactProfileAnswer
import org.matrix.rustcomponents.sdk.spiralAccountKind
import org.matrix.rustcomponents.sdk.spiralContactMatchStays
import org.matrix.rustcomponents.sdk.spiralNameAnswers
import org.matrix.rustcomponents.sdk.use
import timber.log.Timber
import org.matrix.rustcomponents.sdk.SpiralAccountKind as RustSpiralAccountKind
import org.matrix.rustcomponents.sdk.SpiralArtifactFetchException as RustSpiralArtifactFetchException

/**
 * What Spiral's SDK fork adds to a Rust session.
 *
 * @param client the session's Rust client.
 * @param dispatcher where the SDK's calls run.
 * @param ownServerName the server of the session's own user ID.
 * @param matchStays Rust's `spiral_contact_match_stays`; a JVM test gives its own.
 * @param accountKindOf Rust's `spiral_account_kind`; a JVM test gives its own.
 * @param nameAnswers Rust's `spiral_name_answers`; a JVM test gives its own.
 */
class RustSpiralClient(
    private val client: Client,
    private val dispatcher: CoroutineDispatcher,
    private val ownServerName: String,
    private val matchStays: (SpiralContactProfileAnswer) -> Boolean = ::spiralContactMatchStays,
    private val accountKindOf: (userId: String, ownServerName: String) -> RustSpiralAccountKind = ::spiralAccountKind,
    private val nameAnswers: (query: String, names: List<String>) -> Boolean = ::spiralNameAnswers,
) : SpiralClient {
    override val presence = RustSpiralPresenceService(client, dispatcher)

    override val profileFields = RustSpiralProfileFieldsService(client, dispatcher)

    private val lazyCallHistory = lazy {
        runCatchingExceptions { client.spiralCallHistory() }
            .onFailure { Timber.w("No call history: %s", it.javaClass.simpleName) }
            .getOrNull()
            ?.let { RustSpiralCallHistory(it, dispatcher) }
    }

    /**
     * Started by the first to ask, which only the Calls tab is. One for the account: Rust writes what it keeps of it from one client, and
     * this app has one client a session, in one process, a push's included (`RustMatrixClientFactory`, `MatrixSessionCache`).
     */
    override val callHistory: SpiralCallHistory? by lazyCallHistory

    /** With the session, before its Rust client is closed. */
    fun destroy() {
        if (lazyCallHistory.isInitialized()) lazyCallHistory.value?.destroy()
    }

    override fun accountKind(userId: String): SpiralAccountKind = when (accountKindOf(userId, ownServerName)) {
        RustSpiralAccountKind.PERSON -> SpiralAccountKind.PERSON
        RustSpiralAccountKind.ASSISTANT -> SpiralAccountKind.ASSISTANT
        RustSpiralAccountKind.AGENT -> SpiralAccountKind.AGENT
        RustSpiralAccountKind.BRIDGE -> SpiralAccountKind.BRIDGE
        RustSpiralAccountKind.SERVICE -> SpiralAccountKind.SERVICE
    }

    override fun nameAnswers(query: String, names: List<String>): Boolean = nameAnswers.invoke(query, names)

    override fun ownServerName(): Result<String> = runCatchingExceptions { client.userIdServerName() }.mapFailure { it.mapClientException() }

    override suspend fun uploadEncryptedMedia(data: ByteArray): Result<SpiralEncryptedUpload> = withContext(dispatcher) {
        runCatchingExceptions {
            val upload = client.uploadEncryptedMedia(data)
            SpiralEncryptedUpload(mxcUri = upload.mxcUri, fileJson = upload.fileJson)
        }.mapFailure { it.mapClientException() }
    }

    override suspend fun fetchPostArtifact(source: MediaSource): Result<ByteArray> = withContext(dispatcher) {
        runCatchingExceptions {
            source.toRustMediaSource().use { client.spiralPostArtifactFetch(it) }
        }.mapFailure { it.mapArtifactFetchException() }
    }

    override suspend fun fetchIgnoredUsers(): Result<List<UserId>> = withContext(dispatcher) {
        runCatchingExceptions {
            client.ignoredUsers().map(::UserId)
        }.mapFailure { it.mapClientException() }
    }

    override suspend fun contactMatchStays(userId: UserId): Boolean = withContext(dispatcher) {
        val answer = runCatchingExceptions { client.getProfile(userId.value) }.fold(
            onSuccess = { SpiralContactProfileAnswer.Found },
            onFailure = { if (it is ClientException.MatrixApi) SpiralContactProfileAnswer.Refused(it.code) else SpiralContactProfileAnswer.NoAnswer },
        )
        matchStays(answer)
    }

    override suspend fun newerAccessToken(rejected: String): String? = withContext(dispatcher) { client.spiralNewerAccessToken(rejected) }
}

private fun Throwable.mapArtifactFetchException(): Throwable = when (this) {
    is RustSpiralArtifactFetchException.TooLarge -> SpiralArtifactFetchException.TooLarge(atLeast.coerceAtMost(Long.MAX_VALUE.toULong()).toLong())
    is RustSpiralArtifactFetchException.NotFound -> SpiralArtifactFetchException.NotFound()
    is RustSpiralArtifactFetchException.Undecryptable -> SpiralArtifactFetchException.Undecryptable()
    is RustSpiralArtifactFetchException.Unavailable -> SpiralArtifactFetchException.Unavailable()
    else -> mapClientException()
}
