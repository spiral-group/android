/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.yourdata

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.features.spiralaccount.impl.security.SignInMethodsCache
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.CacheDirectory
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.spiral.PerClientMemory
import io.element.android.libraries.matrix.ui.spiral.SpiralSessionTask
import io.element.android.libraries.sessionstorage.api.observer.SessionListener
import io.element.android.libraries.sessionstorage.api.observer.SessionObserver
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import okhttp3.ResponseBody
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/** An export older than this is a leftover: its sheet is long gone, or the screen went away before it opened (as iOS). */
internal val EXPORT_LEFTOVER_AGE: Duration = 1.hours

/**
 * Exports of the person's data written for the share sheet (W10 § 8.5): each in its own folder, removed when the sheet closes, or as a
 * leftover later. All of them are in the account's own folder, in its session's cache directory, which the app's FileProvider covers (it is
 * under the app's cache): one account's sign-out removes its own exports and no other account's, and the session's directory, which every
 * end of the session deletes, takes them along even when the listener below didn't run.
 */
@SingleIn(SessionScope::class)
@Inject
class PersonalDataExports(
    @CacheDirectory private val appCache: File,
    private val dispatchers: CoroutineDispatchers,
    matrixClient: MatrixClient,
    sessionObserver: SessionObserver,
    memory: PersonalDataExportsMemory,
) {
    private val folder = File(matrixClient.sessionPaths.cacheDirectory, FOLDER)

    init {
        // Exports go with the account's session, a sign-out or a deletion; the listener goes with them. One listener per client: a
        // recreated activity's session graph makes this anew, and the listener holds nothing of it
        if (memory.of(matrixClient).startListening()) {
            sessionObserver.addListener(RemoveWithSession(matrixClient.sessionId.value, folder, dispatchers, sessionObserver))
        }
    }

    private class RemoveWithSession(
        private val ownUserId: String,
        private val folder: File,
        private val dispatchers: CoroutineDispatchers,
        private val sessionObserver: SessionObserver,
    ) : SessionListener {
        override suspend fun onSessionDeleted(userId: String, wasLastSession: Boolean) {
            if (userId != ownUserId) return
            sessionObserver.removeListener(this)
            withContext(dispatchers.io) { folder.deleteRecursively() }
        }
    }

    sealed interface Kind {
        data object Account : Kind

        data class Call(val startedAt: Instant) : Kind
    }

    /** The body as it came, if it is a JSON object (a proxy's error page is not an export). Throws when it can't be read or written. */
    suspend fun write(body: ResponseBody, kind: Kind, now: Instant = Instant.now()): File = withContext(dispatchers.io) {
        removeLeftovers(now)
        val target = File(File(folder, UUID.randomUUID().toString()).apply { mkdirs() }, fileName(kind, now))
        try {
            body.use { response -> response.byteStream().use { input -> target.outputStream().use { input.copyTo(it) } } }
            if (!target.startsWithJsonObject()) throw IOException("The export isn't a JSON object")
        } catch (failure: Exception) {
            // A cancelled or failed write leaves nothing behind, a part of the person's data least of all
            withContext(NonCancellable) { target.parentFile?.deleteRecursively() }
            throw failure
        }
        target
    }

    /** The sheet is gone: so is the file, with its folder. */
    suspend fun discard(file: File) = withContext(dispatchers.io) {
        runCatchingExceptions { file.parentFile?.takeIf { it.parentFile == folder }?.deleteRecursively() ?: file.delete() }
            .onFailure { Timber.w(it, "Could not remove an export") }
        Unit
    }

    suspend fun removeLeftovers(now: Instant = Instant.now()) = withContext(dispatchers.io) {
        // Where builds before hardening 6b kept every account's exports together: whatever is left there goes
        File(appCache, FOLDER).takeIf { it.exists() }?.deleteRecursively()
        folder.listFiles().orEmpty()
            .filter { now.toEpochMilli() - it.lastModified() > EXPORT_LEFTOVER_AGE.inWholeMilliseconds }
            .forEach { it.deleteRecursively() }
    }

    private fun File.startsWithJsonObject(): Boolean = inputStream().buffered().use { input ->
        generateSequence { input.read().takeIf { it >= 0 } }
            .firstOrNull { !Character.isWhitespace(it) }
            ?.let { it == '{'.code } == true
    }

    internal companion object {
        const val FOLDER = "spiral-exports"

        fun fileName(kind: Kind, now: Instant): String = when (kind) {
            Kind.Account -> "spiral-data-${DateTimeFormatter.ISO_LOCAL_DATE.format(now.atOffset(ZoneOffset.UTC))}.json"
            is Kind.Call -> "spiral-call-${DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssX").format(kind.startedAt.atOffset(ZoneOffset.UTC))}.json"
        }
    }
}

/** One client's exports: whether the listener that removes them with the account's session is there. */
class ClientExports {
    private var isListening = false

    /** True once, for the first graph over the client: the one that adds the listener. */
    @Synchronized
    fun startListening(): Boolean = !isListening.also { isListening = true }
}

/**
 * Each client's [ClientExports] ([PerClientMemory]): one listener per client, not one more with every recreated activity's session graph,
 * each holding its graph until the session ends.
 */
@SingleIn(AppScope::class)
@Inject
class PersonalDataExportsMemory : PerClientMemory<ClientExports>(::ClientExports)

/**
 * With the session: leftover exports go, and the sign-in methods' cache is opened, so that it is removed with the account even when
 * Security wasn't opened in this run.
 */
@ContributesIntoSet(SessionScope::class, binding = binding<SpiralSessionTask>())
class SpiralAccountSessionTask(
    private val exports: PersonalDataExports,
    @Suppress("unused") private val signInMethodsCache: SignInMethodsCache,
) : SpiralSessionTask {
    override suspend fun run() {
        exports.removeLeftovers()
    }
}
