/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.room.roomMembers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import timber.log.Timber

/** A person of the call's room as the room knows them; null where it doesn't. */
data class MemberProfile(val displayName: String?, val avatarUrl: String?)

/** The names and pictures of a group call's people (iOS `memberProfiles`), by user id. */
fun interface CallMembers {
    /**
     * The room's members as they are known now and as they come: a room opened cold knows few, and a name that arrives later
     * replaces the screen's fallback. Nothing while the room can't be opened: the screen names people by their ids.
     */
    fun profiles(sessionId: SessionId, roomId: RoomId): Flow<Map<String, MemberProfile>>
}

@ContributesBinding(AppScope::class)
class MatrixCallMembers(private val matrixClientProvider: MatrixClientProvider) : CallMembers {
    override fun profiles(sessionId: SessionId, roomId: RoomId): Flow<Map<String, MemberProfile>> = flow {
        val room = matrixClientProvider.getOrRestore(sessionId).getOrNull()?.getRoom(roomId) ?: return@flow
        room.use {
            coroutineScope {
                // The store's members first, then the server's: both land in the members' flow
                launch {
                    runCatchingExceptions { room.updateMembers() }
                        .onFailure { Timber.w("The call room's members couldn't be loaded: %s", it.javaClass.simpleName) }
                }
                emitAll(
                    room.membersStateFlow
                        .mapNotNull { it.roomMembers() }
                        .map { members -> members.associate { it.userId.value to MemberProfile(it.displayName, it.avatarUrl) } }
                        .distinctUntilChanged()
                )
            }
        }
    }
}
