/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.verification

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.verifysession.api.SasEmojiNames
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.VerificationRepository
import io.element.android.libraries.agents.api.model.AgentVerification
import io.element.android.libraries.agents.api.model.AgentVerificationState
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.libraries.agents.api.rules.sasEmojiIndex
import io.element.android.libraries.architecture.Presenter
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * The verification page (W5 § 6). It reads itself from the server when it opens, and again only on the person's Retry or pull until
 * R1 brings the stream. «They match» and «They don't match» are each sent once, on a tap over seven emojis this page read, through
 * [VerificationDecider]; what the page says after it is the server's answer.
 */
@AssistedInject
class VerificationPresenter(
    @Assisted private val id: VerificationId,
    private val repository: VerificationRepository,
    private val decider: VerificationDecider,
    private val emojiNames: SasEmojiNames,
) : Presenter<VerificationState> {
    @AssistedFactory
    fun interface Factory {
        fun create(id: VerificationId): VerificationPresenter
    }

    @Composable
    override fun present(): VerificationState {
        val coroutineScope = rememberCoroutineScope()
        // The server's last answer; none while it is unread, or when the last read failed
        var held by remember { mutableStateOf<AgentVerification?>(null) }
        var readFailure by remember { mutableStateOf<AgentsError?>(null) }
        var isReading by remember { mutableStateOf(false) }
        var requester by remember { mutableStateOf<VerificationRequester?>(null) }
        // This page's own decision, from the tap until its answer is shown
        var deciding by remember { mutableStateOf<VerificationChoice?>(null) }
        var hasRejected by remember { mutableStateOf(false) }
        var alert by remember { mutableStateOf<VerificationAlert?>(null) }
        var isClosed by remember { mutableStateOf(false) }
        val sending by decider.sending.collectAsState()
        val sentElsewhere = sending[id]

        suspend fun readNow() {
            when (val result = repository.fetch(id)) {
                is AgentsResult.Success -> {
                    held = result.value
                    requester = result.value.toRequester()
                }
                is AgentsResult.Failure -> {
                    Timber.w("Couldn't read a verification %s: %s", id.value, result.error::class.simpleName)
                    held = null
                    readFailure = result.error
                }
            }
            isReading = false
        }

        // Taken at once, so that nothing can be decided over what this read replaces
        fun read() {
            isReading = true
            readFailure = null
            coroutineScope.launch { readNow() }
        }

        LaunchedEffect(Unit) { read() }

        // A decision of an earlier opening was on its way: once it is answered, what became of it is read, not guessed. This page's own
        // decision is not one: its answer comes to it
        var wasSentElsewhere by remember { mutableStateOf(false) }
        LaunchedEffect(sentElsewhere) {
            if (sentElsewhere != null) {
                if (deciding == null) wasSentElsewhere = true
            } else if (wasSentElsewhere && deciding == null) {
                wasSentElsewhere = false
                read()
            }
        }

        val emojis = (held?.state as? AgentVerificationState.Review)?.emojis?.map { emoji ->
            VerificationEmoji(glyph = emoji.glyph, nameRes = sasEmojiIndex(emoji.name)?.let(emojiNames::nameOf), wireName = emoji.name)
        }?.toImmutableList()
        val step = step(held, readFailure, deciding ?: sentElsewhere, emojis, hasRejected)

        fun canDecide(): Boolean = step is VerificationStep.Review && step.emojis.size == SAS_EMOJI_COUNT &&
            !isReading && deciding == null && decider.sending.value[id] == null && alert == null && !isClosed

        // Nothing to read while a read or a decision is out, nor of a verification that is over
        fun canRead(): Boolean = !isReading && deciding == null && decider.sending.value[id] == null && !step.isTerminal()

        fun decide(choice: VerificationChoice) {
            val verification = held ?: return
            if (!canDecide()) return
            val answer = decider.decide(id, verification.agentId, choice) ?: return
            deciding = choice
            coroutineScope.launch {
                when (val result = answer.await()) {
                    is AgentsResult.Success -> {
                        held = result.value
                        requester = result.value.toRequester()
                        when (choice) {
                            VerificationChoice.Confirm -> if (result.value.state.isConfirmedHere()) isClosed = true
                            VerificationChoice.Reject -> if (result.value.state is AgentVerificationState.Cancelled) {
                                hasRejected = true
                                isClosed = true
                            }
                        }
                    }
                    is AgentsResult.Failure -> when (result.error) {
                        // Gone from the server: cancelled, by nobody it can name
                        AgentsError.NotFound -> {
                            held = null
                            readFailure = AgentsError.NotFound
                        }
                        // Not pending any more, by another device, the other side or this very decision: the server says which
                        AgentsError.Conflict -> {
                            deciding = null
                            read()
                        }
                        // Unclear whether it was taken: said, and the verification read again once the person has read that
                        else -> alert = when (choice) {
                            VerificationChoice.Confirm -> VerificationAlert.ConfirmFailed
                            VerificationChoice.Reject -> VerificationAlert.RejectFailed
                        }
                    }
                }
                deciding = null
            }
        }

        fun handleEvent(event: VerificationEvent) {
            when (event) {
                VerificationEvent.Refresh -> if (canRead()) read()
                VerificationEvent.Confirm -> decide(VerificationChoice.Confirm)
                VerificationEvent.Reject -> decide(VerificationChoice.Reject)
                VerificationEvent.Done -> isClosed = true
                VerificationEvent.ClearAlert -> if (alert != null) {
                    alert = null
                    if (!isReading) read()
                }
            }
        }

        return VerificationState(
            step = step,
            requester = requester,
            isRefreshing = isReading && step.canPull(),
            alert = alert,
            isClosed = isClosed,
            eventSink = ::handleEvent,
        )
    }
}

private fun step(
    held: AgentVerification?,
    readFailure: AgentsError?,
    deciding: VerificationChoice?,
    emojis: ImmutableList<VerificationEmoji>?,
    hasRejected: Boolean,
): VerificationStep = when {
    // Gone from the server: it was cancelled, by nobody it can name
    readFailure == AgentsError.NotFound -> VerificationStep.Cancelled(hasCode = false)
    readFailure != null -> VerificationStep.Failed
    held == null -> VerificationStep.Loading
    else -> when (val state = held.state) {
        AgentVerificationState.Waiting -> VerificationStep.Waiting
        is AgentVerificationState.Review -> when {
            emojis == null -> VerificationStep.Waiting
            deciding == VerificationChoice.Confirm -> VerificationStep.Confirming(emojis)
            deciding == VerificationChoice.Reject -> VerificationStep.Rejecting(emojis)
            else -> VerificationStep.Review(emojis)
        }
        AgentVerificationState.AwaitingRemoteDone -> VerificationStep.AwaitingRemote
        AgentVerificationState.Confirmed -> VerificationStep.Confirmed
        is AgentVerificationState.Cancelled -> if (hasRejected) VerificationStep.Rejected else VerificationStep.Cancelled(hasCode = state.code != null)
        AgentVerificationState.Unknown -> VerificationStep.Failed
    }
}

/** Pulled down, it is read again: while the keys are exchanged, and over the emojis, whose comparison may have ended elsewhere. */
internal fun VerificationStep.canPull(): Boolean = this == VerificationStep.Waiting || this is VerificationStep.Review

/** Nothing more to read of it here: it is over, or the server took the owner's part. */
private fun VerificationStep.isTerminal(): Boolean = when (this) {
    VerificationStep.AwaitingRemote,
    VerificationStep.Confirmed,
    VerificationStep.Rejected,
    is VerificationStep.Cancelled -> true
    else -> false
}

private fun AgentVerificationState.isConfirmedHere(): Boolean =
    this == AgentVerificationState.AwaitingRemoteDone || this == AgentVerificationState.Confirmed

private fun AgentVerification.toRequester() = VerificationRequester(userId = requesterId, deviceId = requesterDeviceId)

private const val SAS_EMOJI_COUNT = 7
