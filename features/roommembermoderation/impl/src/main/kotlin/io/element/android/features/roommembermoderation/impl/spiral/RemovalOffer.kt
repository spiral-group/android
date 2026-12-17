/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roommembermoderation.impl.spiral

import io.element.android.features.roommembermoderation.api.ModerationAction
import io.element.android.features.roommembermoderation.api.ModerationActionState
import io.element.android.libraries.agents.api.AssistantChatGuard
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private val removals = setOf(ModerationAction.KickUser, ModerationAction.BanUser)

/**
 * Offers [actions] for [userId] through [publish]. A person's go at once. An agent's Remove and Ban are drawn disabled while
 * [guard] reads whose it is (W10 § 7.4), then enabled as upstream had them, or taken out: the own assistant stays in its rooms.
 * An answer that comes when the actions for [userId] are no longer [shown] is dropped.
 */
internal fun CoroutineScope.offerRemoval(
    userId: UserId,
    actions: ImmutableList<ModerationActionState>,
    guard: AssistantChatGuard,
    shown: () -> Boolean,
    publish: (ImmutableList<ModerationActionState>) -> Unit,
) {
    if (SpiralAgentId.kind(userId.value) == null || actions.none { it.action in removals }) {
        publish(actions)
        return
    }
    publish(actions.map { if (it.action in removals) it.copy(isEnabled = false) else it }.toImmutableList())
    launch {
        val allowed = guard.allowsRemove(userId)
        if (!shown()) return@launch
        publish(if (allowed) actions else actions.filterNot { it.action in removals }.toImmutableList())
    }
}

/** A kick or a ban of the person's own assistant, asked for anyway: the guard said no. */
class RemovalRefusedException : IllegalStateException("The person's own assistant is not removed from a room")
