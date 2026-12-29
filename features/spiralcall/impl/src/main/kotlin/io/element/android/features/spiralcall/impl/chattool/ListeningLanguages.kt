/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.chattool

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.features.spiralcall.api.ListeningLanguage
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import io.element.android.libraries.sessionstorage.api.SessionRemovalCleanup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import timber.log.Timber

/** «In calls here I listen in …», a voice catalog code a chat (W8 § 3.2): on this phone only, and gone with the account. */
interface ListeningLanguages {
    fun follow(sessionId: SessionId, roomId: RoomId): Flow<String?>

    /** Null when none is kept; a failure when it couldn't be read, which isn't none. */
    suspend fun read(sessionId: SessionId, roomId: RoomId): Result<String?>

    /** Null forgets it. */
    suspend fun keep(sessionId: SessionId, roomId: RoomId, language: String?): Result<Unit>
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<ListeningLanguages>())
@ContributesIntoSet(AppScope::class, binding = binding<SessionRemovalCleanup>())
class DataStoreListeningLanguages(
    preferenceDataStoreFactory: PreferenceDataStoreFactory,
) : ListeningLanguages, SessionRemovalCleanup {
    private val words = ChatWords(preferenceDataStoreFactory, name = "spiral_listening_languages", what = "listening language")

    override suspend fun onSessionRemoved(userId: String) = words.onSessionRemoved(userId)

    override fun follow(sessionId: SessionId, roomId: RoomId): Flow<String?> = words.follow(sessionId, roomId)

    override suspend fun read(sessionId: SessionId, roomId: RoomId): Result<String?> = words.read(sessionId, roomId)

    override suspend fun keep(sessionId: SessionId, roomId: RoomId, language: String?): Result<Unit> = words.keep(sessionId, roomId, language)
}

@ContributesBinding(SessionScope::class)
class DefaultListeningLanguage(
    private val matrixClient: MatrixClient,
    private val languages: ListeningLanguages,
) : ListeningLanguage {
    override fun follow(roomId: RoomId): Flow<String?> = languages.follow(matrixClient.sessionId, roomId)
        .catch { Timber.w("The chat's listening language couldn't be followed: %s", it.javaClass.simpleName) }
}
