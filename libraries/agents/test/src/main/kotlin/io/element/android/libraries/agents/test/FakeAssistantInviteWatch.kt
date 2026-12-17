/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.test

import io.element.android.libraries.agents.api.AssistantChatGuard
import io.element.android.libraries.agents.api.AssistantInviteCandidate
import io.element.android.libraries.agents.api.AssistantInviteGuard
import io.element.android.libraries.agents.api.AssistantInviteWatch
import io.element.android.libraries.agents.api.rules.AssistantInvite
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach

/** Answers a candidate only once something is given for its room, as the watch has no answer before its first read; records what it was asked about. */
class FakeAssistantInviteWatch : AssistantInviteWatch {
    val given = MutableStateFlow<Map<RoomId, AssistantInvite>>(emptyMap())

    /** The last candidates asked about. */
    var candidates: List<AssistantInviteCandidate>? = null
        private set

    fun givenState(roomId: RoomId, invite: AssistantInvite) = given.value.let { given.value = it + (roomId to invite) }

    override fun states(candidates: Flow<List<AssistantInviteCandidate>>): Flow<ImmutableMap<RoomId, AssistantInvite>> =
        combine(candidates.onEach { this.candidates = it }, given) { asked, states ->
            asked.mapNotNull { candidate -> states[candidate.roomId]?.let { candidate.roomId to it } }.toMap().toImmutableMap()
        }
}

class FakeAssistantInviteGuard(
    var result: (RoomId) -> AssistantInvite = { AssistantInvite.None },
) : AssistantInviteGuard {
    private val _checked = mutableListOf<RoomId>()
    val checked: List<RoomId> get() = _checked

    override suspend fun check(roomId: RoomId): AssistantInvite {
        _checked += roomId
        return result(roomId)
    }
}

class FakeAssistantChatGuard(
    var result: suspend (RoomId) -> Boolean = { true },
    var blockResult: suspend (UserId) -> Boolean = { true },
    var removeResult: suspend (UserId) -> Boolean = { true },
) : AssistantChatGuard {
    private val _blockChecked = mutableListOf<UserId>()
    val blockChecked: List<UserId> get() = _blockChecked

    private val _removeChecked = mutableListOf<UserId>()
    val removeChecked: List<UserId> get() = _removeChecked

    private val _checked = mutableListOf<RoomId>()
    val checked: List<RoomId> get() = _checked

    private val _readsAgain = mutableListOf<Boolean>()

    /** For each check, whether it read the agent spaces again. */
    val readsAgain: List<Boolean> get() = _readsAgain

    override suspend fun allowsLeave(roomId: RoomId, readsAgain: Boolean): Boolean {
        _checked += roomId
        _readsAgain += readsAgain
        return result(roomId)
    }

    override suspend fun allowsBlock(userId: UserId): Boolean {
        _blockChecked += userId
        return blockResult(userId)
    }

    override suspend fun allowsRemove(userId: UserId): Boolean {
        _removeChecked += userId
        return removeResult(userId)
    }
}
