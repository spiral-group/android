/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.approval

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.agents.impl.common.ProfileName
import io.element.android.features.agents.impl.common.ProfileNames
import io.element.android.features.agents.impl.common.RoomOnDevice
import io.element.android.features.agents.impl.common.rememberProfileNames
import io.element.android.features.agents.impl.common.rememberRoomsOnDevice
import io.element.android.features.agents.impl.common.roomLabel
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRepository
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.ApprovalDecision
import io.element.android.libraries.agents.api.ApprovalDecisions
import io.element.android.libraries.agents.api.model.Approval
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.api.model.ApprovalMessageDelivery
import io.element.android.libraries.agents.api.rules.AfterAlert
import io.element.android.libraries.agents.api.rules.ApprovalAlert
import io.element.android.libraries.agents.api.rules.ApprovalContext
import io.element.android.libraries.agents.api.rules.DecideCardResult
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.spiralpush.api.ApprovalActionQueue
import io.element.android.libraries.spiralpush.api.NotificationDecision
import io.element.android.libraries.spiralpush.api.QueuedApprovalAction
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import io.element.android.libraries.agents.api.model.ApprovalState as CardState

/**
 * The card (W5 § 5, the implementation plan § 6). It reads itself, not the store; a decision is sent once, on a tap, over the card as
 * this opening read it, and an answer that doesn't say what happened is never taken for a result: the card reads itself again.
 */
@AssistedInject
class ApprovalPresenter(
    @Assisted private val id: ApprovalId,
    private val decisions: ApprovalDecisions,
    private val decider: ApprovalDecider,
    private val repository: AgentsRepository,
    private val actionQueue: ApprovalActionQueue,
    private val profileNames: ProfileNames,
    private val matrixClient: MatrixClient,
    private val systemClock: SystemClock,
) : Presenter<ApprovalState> {
    @AssistedFactory
    fun interface Factory {
        fun create(id: ApprovalId): ApprovalPresenter
    }

    @Composable
    override fun present(): ApprovalState {
        val coroutineScope = rememberCoroutineScope()
        var approval by remember { mutableStateOf<Approval?>(null) }
        var read by remember { mutableStateOf(Read.Reading) }
        // What the card shows of an answer; a decision on its way is the session's (ApprovalDecider)
        var decision by remember { mutableStateOf<ApprovalDecisionState>(ApprovalDecisionState.Idle) }
        var editing by rememberSaveable { mutableStateOf<String?>(null) }
        var isClosed by remember { mutableStateOf(false) }
        // What Retry of a failed block sends again: the same, on the person's tap
        var lastDecision by remember { mutableStateOf<ApprovalDecision?>(null) }
        val runs by decider.runs.collectAsState()
        val run = runs[id]
        // A tap on Approve or Reject of the card's notification, kept until what it decided is known (W5 § 11.2)
        val queued by remember {
            actionQueue.actions(matrixClient.sessionId)
                .map { it[id.value] }
                // Unreadable: what was known stays; the platform records one decision only, so a second tap is refused there
                .catch { Timber.w("Couldn't read the notification taps: %s", it.javaClass.simpleName) }
        }.collectAsState(initial = null)
        // A closed block request: whether its agent blocks the person now, by the platform's blocks
        var agentBlocksThemNow by remember { mutableStateOf<Boolean?>(null) }
        var isReadingBlocks by remember { mutableStateOf(false) }
        val now by produceState(now()) {
            while (true) {
                delay(CLOCK_TICK)
                value = now()
            }
        }
        val rooms = rememberRoomsOnDevice(matrixClient)
        val names = rememberProfileNames(profileNames, setOfNotNull(approval?.context?.counterpart).toImmutableSet())

        // The session knows a card of it is open: an answer while it is goes to it
        DisposableEffect(id) {
            val watch = decider.watch(id)
            onDispose { watch.close() }
        }

        // Each read and each decision started: a quiet read's answer that left before one of them says nothing any more
        var generation by remember { mutableIntStateOf(0) }
        // The card was seen pending in this opening: its close is said to a screen reader when it happens on screen
        var sawPending by remember { mutableStateOf(false) }
        if (approval?.state == CardState.Pending) sawPending = true

        fun readCard() = coroutineScope.launch {
            generation++
            read = Read.Reading
            when (val result = decisions.fetch(id)) {
                is AgentsResult.Success -> {
                    approval = result.value
                    read = Read.Done
                    // Nothing to edit on a card that is closed
                    if (result.value.state != CardState.Pending) editing = null
                }
                is AgentsResult.Failure -> {
                    Timber.w("Couldn't read an approval %s: %s", id.value, result.error::class.simpleName)
                    read = Read.Failed
                    // Final: there is nothing to show or decide
                    if (result.error == AgentsError.ApprovalNotFound) decision = ApprovalDecisionState.Alert(ApprovalAlert.NotFound, AfterAlert.Close)
                }
            }
        }

        LaunchedEffect(Unit) { readCard() }

        // A read nobody waits for: what is shown stays when it fails. Not over a read or a decision on its way
        fun refresh() = coroutineScope.launch {
            if (read == Read.Reading || decider.runs.value[id] != null) return@launch
            val started = generation
            val result = decisions.fetch(id)
            if (generation != started || decider.runs.value[id] != null) return@launch
            when (result) {
                is AgentsResult.Success -> {
                    approval = result.value
                    read = Read.Done
                    if (result.value.state != CardState.Pending) editing = null
                }
                is AgentsResult.Failure -> Timber.w("Couldn't read an approval again %s: %s", id.value, result.error::class.simpleName)
            }
        }

        // Until the sync stream (R1) says when a card changed, it is read again when the screen comes back, and a while after a
        // decision while its message is still on its way, as iOS reads it on `approval.changed`
        var hasResumed by remember { mutableStateOf(false) }
        LifecycleResumeEffect(Unit) {
            if (hasResumed) refresh()
            hasResumed = true
            onPauseOrDispose {}
        }
        val isSending = approval?.messageDelivery == ApprovalMessageDelivery.Sending
        LaunchedEffect(isSending) {
            if (!isSending) return@LaunchedEffect
            for (wait in SENDING_REREADS) {
                delay(wait)
                refresh().join()
            }
        }

        fun canDecide(): Boolean = read == Read.Done &&
            approval?.state == CardState.Pending &&
            decision == ApprovalDecisionState.Idle &&
            decider.runs.value[id] == null &&
            !queued.isRunNowSending() &&
            !isClosed

        fun canApprove(): Boolean = canDecide() && approval?.context?.allowsApprove == true

        fun canEdit(): Boolean = canApprove() && approval?.context?.allowsEdit == true

        // A closed block request whose person is blocked has the "Blocked" banner and Done, as one approved here
        fun isClosedAndBlocked(): Boolean = approval?.let { ApprovalCard(it, null, null, null, agentBlocksThemNow).isBlocked } == true

        fun close() {
            editing = null
            isClosed = true
        }

        fun send(choice: ApprovalDecision) {
            generation++
            val card = approval ?: return
            lastDecision = choice
            decider.decide(id, card.agentId, choice)
        }

        // A notification's decision that was on its way is answered: the card reads what it decided, as after an unclear answer. One that
        // only waited changed nothing on the platform
        var wasSending by remember { mutableStateOf(false) }
        LaunchedEffect(queued) {
            if (queued?.isSending == true) {
                wasSending = true
            } else if (wasSending) {
                wasSending = false
                readCard()
            }
        }

        // One sending that no run holds (its run was killed, or its answer kept for later): nothing is on its way, so the card doesn't wait
        // for it; it is settled now, once in this opening, and the card read again. In the presenter's scope: the claim it takes changes
        // what is seen, which must not cancel it
        var hasSettled by remember { mutableStateOf(false) }
        val isUnheld = queued?.isSending == true && queued?.isRunning == false
        LaunchedEffect(isUnheld) {
            if (!isUnheld || hasSettled) return@LaunchedEffect
            hasSettled = true
            coroutineScope.launch {
                runCatchingExceptions { actionQueue.settleUnheld(matrixClient.sessionId, id.value) }
                    .onFailure { Timber.w("Couldn't settle a notification's tap of approval %s: %s", id.value, it.javaClass.simpleName) }
                readCard()
            }
        }

        // Each read of a closed block request: does its agent block the person now? The first holds the top, for a while at most
        val shownApproval = approval
        LaunchedEffect(shownApproval) {
            val request = shownApproval?.context as? ApprovalContext.BlockRequest ?: return@LaunchedEffect
            if (shownApproval.state != CardState.Approved && shownApproval.state != CardState.Expired) return@LaunchedEffect
            // This opening's own approve blocked them
            if (decision == ApprovalDecisionState.Blocked) return@LaunchedEffect
            val holds = agentBlocksThemNow == null
            val hold = if (holds) {
                isReadingBlocks = true
                launch {
                    delay(BLOCKS_HOLD)
                    isReadingBlocks = false
                }
            } else {
                null
            }
            when (val blocks = repository.agentsBlocking(request.counterpart)) {
                is AgentsResult.Success -> agentBlocksThemNow = shownApproval.agentId in blocks.value
                // What was known stays: never a guess
                is AgentsResult.Failure -> Timber.w("Couldn't read the blocks of approval %s: %s", id.value, blocks.error::class.simpleName)
            }
            hold?.cancel()
            if (holds) isReadingBlocks = false
        }

        // The answer to a decision of this card, sent from this opening or an earlier one
        // A card opened again while its decision was out takes the answer once it has read itself: what it means depends on the card
        val context = approval?.context
        LaunchedEffect(run, context) {
            if (run !is DecisionRun.Answered || context == null) return@LaunchedEffect
            val answer = decider.takeAnswer(id) ?: return@LaunchedEffect
            when (val result = DecideCardResult.of(context, answer.decision, answer.outcome, answer.wasUnclear)) {
                DecideCardResult.Close -> close()
                DecideCardResult.StayBlocked -> {
                    editing = null
                    decision = ApprovalDecisionState.Blocked
                }
                is DecideCardResult.Alert -> decision = ApprovalDecisionState.Alert(result.alert, result.then)
                // What happened is read, not said
                DecideCardResult.ReadAgain,
                // Another decision of this card is on its way: the card says what became of it once it was read
                DecideCardResult.Nothing -> readCard()
            }
        }

        fun afterAlert(then: AfterAlert, isRetry: Boolean) {
            decision = ApprovalDecisionState.Idle
            when (then) {
                AfterAlert.Close -> close()
                AfterAlert.Stay -> Unit
                AfterAlert.ReadAgain -> readCard()
                // A second request needs the person's own tap: this one
                AfterAlert.Retry -> if (isRetry) lastDecision?.let { if (canDecide()) send(it) }
            }
        }

        fun handleEvent(event: ApprovalEvent) {
            when (event) {
                ApprovalEvent.Approve -> if (canApprove() && editing == null) send(ApprovalDecision.Approve)
                ApprovalEvent.Reject -> if (canDecide() && editing == null) send(ApprovalDecision.Reject)
                ApprovalEvent.BeginEdit -> if (canEdit() && editing == null) editing = approval?.draftBody
                is ApprovalEvent.EditChanged -> if (editing != null) editing = event.text
                ApprovalEvent.CancelEdit -> if (decider.runs.value[id] !is DecisionRun.Sending) editing = null
                ApprovalEvent.CommitEdit -> {
                    val text = editing?.trim().orEmpty()
                    if (canEdit() && text.isNotEmpty()) send(ApprovalDecision.Edit(text))
                }
                ApprovalEvent.RetryRead -> if (read != Read.Reading) readCard()
                ApprovalEvent.AlertConfirmed -> (decision as? ApprovalDecisionState.Alert)?.let { afterAlert(it.then, isRetry = true) }
                ApprovalEvent.AlertDismissed -> (decision as? ApprovalDecisionState.Alert)?.let { afterAlert(it.then, isRetry = false) }
                ApprovalEvent.Done -> if (decision == ApprovalDecisionState.Blocked || isClosedAndBlocked()) close()
            }
        }

        val shown = approval
        val isEditable = shown?.state == CardState.Pending && decision != ApprovalDecisionState.Blocked && !isClosed
        return ApprovalState(
            load = when {
                shown != null -> ApprovalLoad.Loaded(
                    card = shown.toCard(names, rooms, agentBlocksThemNow, isReadingBlocks),
                    reread = when (read) {
                        Read.Done -> CardReread.None
                        Read.Reading -> CardReread.Reading
                        Read.Failed -> CardReread.Failed
                    },
                )
                read == Read.Failed -> ApprovalLoad.Failed
                else -> ApprovalLoad.Loading
            },
            editing = editing?.takeIf { isEditable }?.let(::ApprovalEditing),
            decision = (run as? DecisionRun.Sending)?.let { ApprovalDecisionState.Submitting(it.decision) }
                // A notification's decision on its way over a card still pending: its button spins as the card's own would
                ?: queued?.takeIf { it.isRunNowSending() && shown?.state == CardState.Pending }
                    ?.let { ApprovalDecisionState.Submitting(it.decision.toDecision()) }
                ?: decision,
            canDecide = canDecide(),
            canApprove = canApprove(),
            canEdit = canEdit(),
            now = now,
            isClosed = isClosed,
            isClosedOnScreen = sawPending && shown != null && shown.state != CardState.Pending && shown.state !is CardState.Unknown,
            eventSink = ::handleEvent,
        )
    }

    private fun now(): Instant = Instant.fromEpochMilliseconds(systemClock.epochMillis())
}

private enum class Read { Reading, Done, Failed }

private val CLOCK_TICK = 30.seconds

/** How long a closed block request's top waits for the blocks before it shows what it knows (iOS `blockReadTimeout`). */
private val BLOCKS_HOLD = 2.seconds

/** How long after each other a card whose message is sending is read again, then no more until the screen comes back. */
private val SENDING_REREADS = listOf(3.seconds, 6.seconds, 12.seconds)

private fun Approval.toCard(
    names: Map<String, ProfileName>,
    rooms: Map<String, RoomOnDevice>,
    agentBlocksThemNow: Boolean?,
    isReadingBlocks: Boolean = false,
) = ApprovalCard(
    approval = this,
    counterpart = context.counterpart?.let { Counterpart(it, names[it] ?: ProfileName.Reading) },
    room = roomLabel(targetRoomId, rooms),
    blockRoom = (context as? ApprovalContext.BlockRequest)?.let { request ->
        when {
            request.isDirect -> BlockRoom.Direct
            else -> rooms[request.roomId]?.takeIf { it.isJoined }?.name?.let(BlockRoom::Named) ?: BlockRoom.Group
        }
    },
    agentBlocksThemNow = agentBlocksThemNow,
    isReadingBlocks = isReadingBlocks,
)

/** Its decision is on the wire now: a run of this process holds it. */
private fun QueuedApprovalAction?.isRunNowSending(): Boolean = this != null && isSending && isRunning

private fun NotificationDecision.toDecision(): ApprovalDecision = when (this) {
    NotificationDecision.Approve -> ApprovalDecision.Approve
    NotificationDecision.Reject -> ApprovalDecision.Reject
}
