/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.sendfailure

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.VerifiedUserSendFailureIterator
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.libraries.core.extensions.flatMap
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.timeline.item.SendTarget
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import timber.log.Timber

/**
 * What Element's resolve sheet answers through (1.0.5; iOS `VerifiedUserSendFailureResolver`): Element's own resolver for a message's own
 * send, which goes again by its send handle, or [SpiralPendingSendResolver] for anything else on a message.
 */
interface SpiralSendFailureResolver {
    /** The user whose part of the refusal the sheet asks about now; none once it's done. */
    val currentSendFailure: State<LocalEventSendState.Failed.VerifiedUser?>

    suspend fun resend(): Result<Unit>

    suspend fun resolveAndResend(): Result<Unit>

    /** Whether the sheet has a third way out, dropping what was refused. */
    val canDiscard: Boolean get() = false

    suspend fun discard(): Result<Unit> = Result.failure(IllegalStateException("Nothing to discard"))
}

/**
 * How the timeline that shows a message sends again, or drops, what is pending on it by its [target]: the timeline finds the request
 * through its item, so it is that timeline's, not the room's. Both answer whether there was still something there.
 */
class SpiralPendingSend(
    val target: SendTarget,
    val retry: suspend () -> Result<Boolean>,
    val abort: suspend () -> Result<Boolean>,
)

/**
 * What is pending on this item besides its own send, through the timeline's [retry] and [abort]; none when nothing is, or when it is the
 * message's own send, which Element's resolver sends again by its send handle.
 */
fun TimelineItem.Event.spiralPendingSend(
    retry: suspend (EventOrTransactionId, SendTarget) -> Result<Boolean>,
    abort: suspend (EventOrTransactionId, SendTarget) -> Result<Boolean>,
): SpiralPendingSend? {
    val (target, _) = pendingSend()?.takeIf { it.first != SendTarget.Event } ?: return null
    val id = eventOrTransactionId
    return SpiralPendingSend(target = target, retry = { retry(id, target) }, abort = { abort(id, target) })
}

/** A refusal that names nobody, which the sheet can't be put up for. */
fun LocalEventSendState.Failed.VerifiedUser.namesNoOne(): Boolean = when (this) {
    is LocalEventSendState.Failed.VerifiedUserHasUnsignedDevice -> devices.isEmpty()
    is LocalEventSendState.Failed.VerifiedUserChangedIdentity -> users.isEmpty()
}

/**
 * A sent message's edit, removal or reaction that encryption refused for a verified user's problem (1.0.5; iOS
 * `VerifiedUserSendFailureResolver.pendingSend`). It has no send handle, so Element's resolver can't take it, and until it goes or is
 * dropped it blocks everything sent after it in the room. Each «send anyway» sets aside its own user's part, as a draft's does; the last
 * one sends it again, and so does Retry. Discard drops it, for a person who won't lower anyone's trust. A retry or a discard that finds
 * nothing left (it went out, or went away) has done its work.
 */
class SpiralPendingSendResolver(
    private val room: BaseRoom,
    failure: LocalEventSendState.Failed.VerifiedUser,
    private val pendingSend: SpiralPendingSend,
) : SpiralSendFailureResolver {
    private val iterator = VerifiedUserSendFailureIterator.from(failure)

    override val currentSendFailure = mutableStateOf(if (iterator.hasNext()) iterator.next() else null)

    override val canDiscard = true

    override suspend fun resend(): Result<Unit> = pendingSend.retry()
        .map { }
        .onSuccess { currentSendFailure.value = null }
        .onFailure { Timber.e(it, "Failed to send ${pendingSend.target.kind()} again") }

    override suspend fun resolveAndResend(): Result<Unit> {
        val failure = currentSendFailure.value ?: return Result.failure(IllegalStateException("Nothing to resolve"))
        val setAside = when (failure) {
            is LocalEventSendState.Failed.VerifiedUserHasUnsignedDevice -> room.spiral.events.ignoreDeviceTrust(failure.devices)
            is LocalEventSendState.Failed.VerifiedUserChangedIdentity -> room.spiral.events.withdrawVerification(failure.users)
        }
        return setAside
            .flatMap { if (iterator.hasNext()) Result.success(Unit) else pendingSend.retry().map { } }
            .onSuccess { currentSendFailure.value = if (iterator.hasNext()) iterator.next() else null }
            .onFailure { Timber.e(it, "Failed to resolve and send ${pendingSend.target.kind()} again") }
    }

    override suspend fun discard(): Result<Unit> = pendingSend.abort()
        .map { }
        .onSuccess { currentSendFailure.value = null }
        .onFailure { Timber.e(it, "Failed to discard ${pendingSend.target.kind()}") }
}

/**
 * The resolver for what [event]'s mark stands for, when it isn't the message's own send (Element's, by its send handle): a refusal of a
 * verified user's on an edit, removal or reaction pending on it, which [pendingSend] sends again or drops. None for anything else.
 */
fun spiralPendingSendResolver(room: BaseRoom, event: TimelineItem.Event, pendingSend: SpiralPendingSend?): SpiralPendingSendResolver? {
    pendingSend?.takeIf { it.target != SendTarget.Event } ?: return null
    val failure = event.pendingSend()?.second as? LocalEventSendState.Failed.VerifiedUser ?: return null
    if (failure.namesNoOne()) return null
    return SpiralPendingSendResolver(room, failure, pendingSend)
}
