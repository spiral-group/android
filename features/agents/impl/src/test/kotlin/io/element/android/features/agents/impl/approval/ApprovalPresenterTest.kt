/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.approval

import androidx.lifecycle.Lifecycle
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agents.impl.common.ProfileName
import io.element.android.features.agents.impl.common.ProfileNames
import io.element.android.features.agents.impl.common.RoomLabel
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.ApprovalDecision
import io.element.android.libraries.agents.api.ApprovalDecisions
import io.element.android.libraries.agents.api.DecideOutcome
import io.element.android.libraries.agents.api.Delivery
import io.element.android.libraries.agents.api.SettledOutcome
import io.element.android.libraries.agents.api.model.ActivityFilter
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.Approval
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.api.model.ApprovalMessageDelivery
import io.element.android.libraries.agents.api.model.NeedsActionItem
import io.element.android.libraries.agents.api.model.Paged
import io.element.android.libraries.agents.api.rules.AfterAlert
import io.element.android.libraries.agents.api.rules.ApprovalAlert
import io.element.android.libraries.agents.api.rules.ApprovalContext
import io.element.android.libraries.agents.test.AN_AGENTS_INSTANT
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.AN_APPROVAL_ID
import io.element.android.libraries.agents.test.FakeAgentsRepository
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.aNeedsAction
import io.element.android.libraries.agents.test.anApproval
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.spiralpush.api.NotificationDecision
import io.element.android.libraries.spiralpush.api.QueuedApprovalAction
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.hours
import io.element.android.libraries.agents.api.model.ApprovalState as CardState

class ApprovalPresenterTest {
    private val store = FakeAgentsStore()
    private val summaries = MutableStateFlow(
        listOf(
            aRoomSummary(roomId = RoomId("!dm:spiral.md"), name = "Olena"),
            aRoomSummary(roomId = RoomId("!club:spiral.md"), name = "Book club"),
            aRoomSummary(roomId = RoomId("!left:spiral.md"), name = "Left", currentUserMembership = CurrentUserMembership.LEFT),
        )
    )
    private val client = FakeMatrixClient(roomListService = FakeRoomListService(allRooms = FakeDynamicRoomList(summaries = summaries)))

    /** What the server holds; each read answers it. */
    private var card: Approval = anApproval(draftBody = "Hi there", context = ApprovalContext.FirstContact("@olena:spiral.md"))
    private var fetchResult: () -> AgentsResult<Approval> = { AgentsResult.Success(card) }
    private var fetchGate: CompletableDeferred<Unit>? = null
    private var fetches = 0

    /** When set, each read waits for the next of these and answers it, in order. */
    private var fetchAnswers: ArrayDeque<CompletableDeferred<AgentsResult<Approval>>>? = null
    private val decided = mutableListOf<ApprovalDecision>()
    private var decideGate: CompletableDeferred<Unit>? = null
    private var outcomes = ArrayDeque<DecideOutcome>()
    private val decisions = object : ApprovalDecisions {
        override suspend fun fetch(id: ApprovalId): AgentsResult<Approval> {
            assertThat(id).isEqualTo(AN_APPROVAL_ID)
            fetches++
            fetchGate?.await()
            fetchAnswers?.let { return it.removeFirst().await() }
            return fetchResult()
        }

        override suspend fun decide(id: ApprovalId, decision: ApprovalDecision): DecideOutcome {
            assertThat(id).isEqualTo(AN_APPROVAL_ID)
            decided += decision
            decideGate?.await()
            return outcomes.removeFirstOrNull() ?: DecideOutcome.Recorded(Delivery.Sent)
        }

        override suspend fun settle(id: ApprovalId, decision: ApprovalDecision, me: UserId): SettledOutcome =
            error("The card never settles: it reads itself")
    }

    @Test
    fun `the card is read on opening, and nothing can be decided before it is`() = runTest {
        fetchGate = CompletableDeferred()
        createPresenter().testOnScreen {
            val loading = awaitLast()
            assertThat(loading.load).isEqualTo(ApprovalLoad.Loading)
            assertThat(loading.canDecide).isFalse()
            loading.eventSink(ApprovalEvent.Approve)
            loading.eventSink(ApprovalEvent.Reject)
            loading.eventSink(ApprovalEvent.BeginEdit)
            fetchGate!!.complete(Unit)
            val loaded = awaitLast()
            assertThat(loaded.load).isInstanceOf(ApprovalLoad.Loaded::class.java)
            assertThat(loaded.canDecide).isTrue()
            assertThat(loaded.canApprove).isTrue()
            assertThat(loaded.canEdit).isTrue()
            assertThat(loaded.editing).isNull()
            assertThat(decided).isEmpty()
            assertThat(fetches).isEqualTo(1)
        }
    }

    @Test
    fun `a card is read again when the screen comes back, and a failed read keeps what is shown`() = runTest {
        card = card.copy(state = CardState.Approved, messageDelivery = ApprovalMessageDelivery.Sent)
        val owner = FakeLifecycleOwner(Lifecycle.State.RESUMED)
        createPresenter().testOnScreen(owner) {
            awaitLast()
            assertThat(fetches).isEqualTo(1)
            owner.givenState(Lifecycle.State.STARTED)
            card = card.copy(messageDelivery = ApprovalMessageDelivery.NotSent)
            owner.givenState(Lifecycle.State.RESUMED)
            val reread = awaitLast()
            assertThat(fetches).isEqualTo(2)
            assertThat(reread.shownCard().closedOutcome).isEqualTo(ClosedOutcome.ApprovedNotSent)
            // A read that fails changes nothing shown
            owner.givenState(Lifecycle.State.STARTED)
            fetchResult = { AgentsResult.Failure(AgentsError.Transport) }
            owner.givenState(Lifecycle.State.RESUMED)
            val kept = awaitLast()
            assertThat(fetches).isEqualTo(3)
            assertThat(kept.shownCard().closedOutcome).isEqualTo(ClosedOutcome.ApprovedNotSent)
            assertThat((kept.load as ApprovalLoad.Loaded).reread).isEqualTo(CardReread.None)
        }
    }

    @Test
    fun `a card seen pending that a later read finds closed is said to have closed, once, and one opened closed never is`() = runTest {
        val owner = FakeLifecycleOwner(Lifecycle.State.RESUMED)
        createPresenter().testOnScreen(owner) {
            assertThat(awaitLast().isClosedOnScreen).isFalse()
            card = card.copy(state = CardState.Approved, messageDelivery = ApprovalMessageDelivery.Sent)
            owner.givenState(Lifecycle.State.STARTED)
            owner.givenState(Lifecycle.State.RESUMED)
            assertThat(awaitLast().isClosedOnScreen).isTrue()
            // The time ticks: the same word, so nothing new is said
            advanceTimeBy(31_000)
            assertThat(awaitLast().isClosedOnScreen).isTrue()
        }
        createPresenter().testOnScreen {
            assertThat(awaitLast().isClosedOnScreen).isFalse()
        }
    }

    @Test
    fun `a quiet read that left before a newer read never brings back what that one replaced`() = runTest {
        val owner = FakeLifecycleOwner(Lifecycle.State.RESUMED)
        createPresenter().testOnScreen(owner) {
            awaitLast()
            val pending = card
            val quiet = CompletableDeferred<AgentsResult<Approval>>()
            val newer = CompletableDeferred<AgentsResult<Approval>>()
            fetchAnswers = ArrayDeque(listOf(quiet, newer))
            owner.givenState(Lifecycle.State.STARTED)
            owner.givenState(Lifecycle.State.RESUMED)
            awaitLast().eventSink(ApprovalEvent.RetryRead)
            newer.complete(AgentsResult.Success(pending.copy(state = CardState.Rejected)))
            assertThat(awaitLast().canDecide).isFalse()
            // The older answer lands last
            quiet.complete(AgentsResult.Success(pending))
            val shown = awaitLast()
            assertThat(shown.shownCard().approval.state).isEqualTo(CardState.Rejected)
            assertThat(shown.canDecide).isFalse()
        }
    }

    @Test
    fun `a card whose message is sending is read again after 3, 6 and 12 seconds until it says what came of it`() = runTest {
        card = card.copy(state = CardState.Approved, messageDelivery = ApprovalMessageDelivery.Sending)
        val reads = mutableListOf<Long>()
        fetchResult = {
            reads += testScheduler.currentTime
            AgentsResult.Success(card)
        }
        createPresenter().testOnScreen {
            awaitLast()
            advanceTimeBy(9_100)
            assertThat(reads).hasSize(3)
            card = card.copy(messageDelivery = ApprovalMessageDelivery.Sent)
            advanceTimeBy(12_100)
            val sent = awaitLast()
            assertThat(reads).hasSize(4)
            assertThat(sent.shownCard().isMessageSent).isTrue()
            // Then no more
            advanceTimeBy(60_000)
            assertThat(reads).hasSize(4)
        }
    }

    @Test
    fun `a card still sending after three reads is read no more until the screen comes back`() = runTest {
        card = card.copy(state = CardState.Approved, messageDelivery = ApprovalMessageDelivery.Sending)
        createPresenter().testOnScreen {
            awaitLast()
            advanceTimeBy(120_000)
            awaitLast()
            assertThat(fetches).isEqualTo(4)
        }
    }

    @Test
    fun `a read that failed shows its error, can't be decided, and Retry reads again`() = runTest {
        fetchResult = { AgentsResult.Failure(AgentsError.Transport) }
        createPresenter().testOnScreen {
            val failed = awaitLast()
            assertThat(failed.load).isEqualTo(ApprovalLoad.Failed)
            assertThat(failed.canDecide).isFalse()
            failed.eventSink(ApprovalEvent.Approve)
            fetchResult = { AgentsResult.Success(card) }
            failed.eventSink(ApprovalEvent.RetryRead)
            val loaded = awaitLast()
            assertThat(loaded.canDecide).isTrue()
            assertThat(fetches).isEqualTo(2)
            assertThat(decided).isEmpty()
        }
    }

    @Test
    fun `a card the server doesn't have says so and closes`() = runTest {
        fetchResult = { AgentsResult.Failure(AgentsError.ApprovalNotFound) }
        createPresenter().testOnScreen {
            val state = awaitLast()
            assertThat(state.decision).isEqualTo(ApprovalDecisionState.Alert(ApprovalAlert.NotFound, AfterAlert.Close))
            state.eventSink(ApprovalEvent.AlertConfirmed)
            assertThat(awaitLast().isClosed).isTrue()
        }
    }

    @Test
    fun `a first contact names the person by MXID until their name is read, and the room by its name`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val slowClient = object : MatrixClient by client {
            override suspend fun getProfile(userId: UserId): Result<MatrixUser> {
                gate.await()
                return Result.success(MatrixUser(userId, displayName = "Olena"))
            }
        }
        card = anApproval(context = ApprovalContext.FirstContact("@olena:spiral.md"), targetRoomId = "!dm:spiral.md")
        createPresenter(matrixClient = slowClient).testOnScreen {
            val before = awaitLast().loadedCard()
            assertThat(before.counterpart).isEqualTo(Counterpart("@olena:spiral.md", ProfileName.Reading))
            assertThat(before.room).isEqualTo(RoomLabel.Named("Olena"))
            gate.complete(Unit)
            assertThat(awaitLast().loadedCard().counterpart).isEqualTo(Counterpart("@olena:spiral.md", ProfileName.Name("Olena")))
        }
    }

    @Test
    fun `a block request says where they wrote, by name only in a group the owner is in`() = runTest {
        fun request(roomId: String, isDirect: Boolean) = anApproval(
            context = ApprovalContext.BlockRequest("@spam:example.org", roomId, isDirect, reason = "Spam", message = null),
            escalationReason = "block_sender",
        )
        card = request("!club:spiral.md", isDirect = false)
        createPresenter().testOnScreen {
            val state = awaitLast()
            assertThat(state.loadedCard().blockRoom).isEqualTo(BlockRoom.Named("Book club"))
            assertThat(state.loadedCard().counterpart?.userId).isEqualTo("@spam:example.org")
            // Blocking has no draft to edit
            assertThat(state.canApprove).isTrue()
            assertThat(state.canEdit).isFalse()
            state.eventSink(ApprovalEvent.BeginEdit)
            assertThat(awaitLast().editing).isNull()
        }
        card = request("!left:spiral.md", isDirect = false)
        createPresenter().testOnScreen { assertThat(awaitLast().loadedCard().blockRoom).isEqualTo(BlockRoom.Group) }
        card = request("!dm:spiral.md", isDirect = true)
        createPresenter().testOnScreen { assertThat(awaitLast().loadedCard().blockRoom).isEqualTo(BlockRoom.Direct) }
    }

    @Test
    fun `a block request that doesn't say whom can only be rejected`() = runTest {
        card = anApproval(context = ApprovalContext.Unknown("block_sender"), escalationReason = "block_sender")
        createPresenter().testOnScreen {
            val state = awaitLast()
            assertThat(state.canDecide).isTrue()
            assertThat(state.canApprove).isFalse()
            assertThat(state.canEdit).isFalse()
            state.eventSink(ApprovalEvent.Approve)
            state.eventSink(ApprovalEvent.BeginEdit)
            state.eventSink(ApprovalEvent.Reject)
            awaitLast()
            assertThat(decided).containsExactly(ApprovalDecision.Reject)
        }
    }

    @Test
    fun `a decided card has nothing to decide and shows what was sent`() = runTest {
        card = anApproval(draftBody = "Draft", state = CardState.Edited("Edited words"))
        createPresenter().testOnScreen {
            val state = awaitLast()
            assertThat(state.loadedCard().status).isEqualTo(CardStatus.Closed(finalText = "Edited words"))
            assertThat(state.canDecide).isFalse()
            assertThat(state.canApprove).isFalse()
            assertThat(state.canEdit).isFalse()
            state.eventSink(ApprovalEvent.Approve)
            state.eventSink(ApprovalEvent.Reject)
            awaitLast()
            assertThat(decided).isEmpty()
        }
        card = anApproval(draftBody = "Draft", state = CardState.Approved)
        createPresenter().testOnScreen { assertThat(awaitLast().loadedCard().status).isEqualTo(CardStatus.Closed(finalText = "Draft")) }
        card = anApproval(state = CardState.Rejected)
        createPresenter().testOnScreen { assertThat(awaitLast().loadedCard().status).isEqualTo(CardStatus.Closed(finalText = null)) }
    }

    @Test
    fun `a state newer than this build is not pending`() = runTest {
        card = anApproval(state = CardState.Unknown("withdrawn"))
        createPresenter().testOnScreen {
            val state = awaitLast()
            assertThat(state.loadedCard().status).isEqualTo(CardStatus.Unknown)
            assertThat(state.canDecide).isFalse()
        }
    }

    @Test
    fun `a pending card past its time can still be decided, the clock decides nothing`() = runTest {
        card = anApproval(expiresAt = AN_AGENTS_INSTANT - 2.hours)
        createPresenter().testOnScreen {
            val state = awaitLast()
            assertThat(state.canDecide).isTrue()
            state.eventSink(ApprovalEvent.Approve)
            awaitLast()
            assertThat(decided).containsExactly(ApprovalDecision.Approve)
        }
    }

    @Test
    fun `two taps and a third on the other button send one decision`() = runTest {
        decideGate = CompletableDeferred()
        createPresenter().testOnScreen {
            val state = awaitLast()
            state.eventSink(ApprovalEvent.Approve)
            state.eventSink(ApprovalEvent.Approve)
            state.eventSink(ApprovalEvent.Reject)
            val submitting = awaitLast()
            assertThat(submitting.decision).isEqualTo(ApprovalDecisionState.Submitting(ApprovalDecision.Approve))
            assertThat(submitting.canDecide).isFalse()
            submitting.eventSink(ApprovalEvent.Approve)
            decideGate!!.complete(Unit)
            assertThat(awaitLast().isClosed).isTrue()
            assertThat(decided).containsExactly(ApprovalDecision.Approve)
        }
    }

    @Test
    fun `edit starts from the draft, refuses blank, and sends what the field shows, trimmed`() = runTest {
        createPresenter().testOnScreen {
            awaitLast().eventSink(ApprovalEvent.BeginEdit)
            val editing = awaitLast()
            assertThat(editing.editing).isEqualTo(ApprovalEditing("Hi there"))
            // While editing, the bar is Cancel and Save
            editing.eventSink(ApprovalEvent.Approve)
            editing.eventSink(ApprovalEvent.Reject)
            editing.eventSink(ApprovalEvent.EditChanged("   "))
            val blank = awaitLast()
            assertThat(blank.editing?.canSave).isFalse()
            blank.eventSink(ApprovalEvent.CommitEdit)
            blank.eventSink(ApprovalEvent.EditChanged("  New words \n"))
            awaitLast().eventSink(ApprovalEvent.CommitEdit)
            awaitLast()
            assertThat(decided).containsExactly(ApprovalDecision.Edit("New words"))
        }
    }

    @Test
    fun `cancelling an edit leaves the draft as it was`() = runTest {
        createPresenter().testOnScreen {
            awaitLast().eventSink(ApprovalEvent.BeginEdit)
            awaitLast().eventSink(ApprovalEvent.EditChanged("Other"))
            awaitLast().eventSink(ApprovalEvent.CancelEdit)
            val state = awaitLast()
            assertThat(state.editing).isNull()
            state.eventSink(ApprovalEvent.Approve)
            awaitLast()
            assertThat(decided).containsExactly(ApprovalDecision.Approve)
        }
    }

    @Test
    fun `a decision sent or not sent closes the card`() = runTest {
        for (delivery in listOf(Delivery.Sent, Delivery.NotSent, Delivery.Deferred, Delivery.Applied, Delivery.Unknown("queued"))) {
            outcomes += DecideOutcome.Recorded(delivery)
            createPresenter().testOnScreen {
                awaitLast().eventSink(ApprovalEvent.Reject)
                assertThat(awaitLast().isClosed).isTrue()
            }
        }
        assertThat(decided).hasSize(5)
    }

    @Test
    fun `an approved block stays, says Blocked, and Done closes it`() = runTest {
        card = anApproval(context = ApprovalContext.BlockRequest("@spam:example.org", "!dm:spiral.md", true, "Spam", null))
        outcomes += DecideOutcome.Recorded(Delivery.Applied)
        createPresenter().testOnScreen {
            awaitLast().eventSink(ApprovalEvent.Approve)
            val blocked = awaitLast()
            assertThat(blocked.decision).isEqualTo(ApprovalDecisionState.Blocked)
            assertThat(blocked.isClosed).isFalse()
            assertThat(blocked.canDecide).isFalse()
            blocked.eventSink(ApprovalEvent.Done)
            assertThat(awaitLast().isClosed).isTrue()
        }
    }

    @Test
    fun `a notification's decision on its way holds the buttons, and when it is answered the card reads what it decided`() = runTest {
        actionQueue.taps.value = mapOf(AN_APPROVAL_ID.value to QueuedApprovalAction(NotificationDecision.Approve, isSending = true, isRunning = true))
        createPresenter().testOnScreen {
            val held = awaitLast()
            assertThat(held.canDecide).isFalse()
            assertThat(held.decision).isEqualTo(ApprovalDecisionState.Submitting(ApprovalDecision.Approve))
            held.eventSink(ApprovalEvent.Reject)
            val readsBefore = fetches
            card = card.copy(state = CardState.Approved, decidedBy = "@alice:server.org")
            actionQueue.taps.value = emptyMap()
            val after = awaitLast()
            assertThat(fetches).isEqualTo(readsBefore + 1)
            assertThat(after.shownCard().closedOutcome).isEqualTo(ClosedOutcome.Approved)
        }
        assertThat(decided).isEmpty()
    }

    @Test
    fun `(a) a sending tap no run holds - a killed run whose answer was kept - never holds the card, which settles it and reads itself`() =
        runTest {
            actionQueue.taps.value = mapOf(AN_APPROVAL_ID.value to aTap(isSending = true, isRunning = false))
            // Its read failed again: the tap is kept
            createPresenter().testOnScreen {
                val card = awaitLast()
                assertThat(actionQueue.settled).containsExactly(AN_APPROVAL_ID.value)
                assertThat(card.decision).isEqualTo(ApprovalDecisionState.Idle)
                assertThat(card.canDecide).isTrue()
            }
            // Once on opening, once after the settle
            assertThat(fetches).isEqualTo(2)
        }

    @Test
    fun `(b) a run that ends with its tap kept (a 504, still sending) stops holding the card, which settles it and reads itself`() = runTest {
        actionQueue.taps.value = mapOf(AN_APPROVAL_ID.value to aTap(isSending = true, isRunning = true))
        createPresenter().testOnScreen {
            assertThat(awaitLast().canDecide).isFalse()
            assertThat(actionQueue.settled).isEmpty()
            val readsBefore = fetches
            actionQueue.taps.value = mapOf(AN_APPROVAL_ID.value to aTap(isSending = true, isRunning = false))
            val card = awaitLast()
            assertThat(actionQueue.settled).containsExactly(AN_APPROVAL_ID.value)
            assertThat(fetches).isEqualTo(readsBefore + 1)
            assertThat(card.decision).isEqualTo(ApprovalDecisionState.Idle)
            assertThat(card.canDecide).isTrue()
        }
    }

    private fun aTap(isSending: Boolean, isRunning: Boolean) = QueuedApprovalAction(NotificationDecision.Approve, isSending, isRunning)

    @Test
    fun `a tap that only waits leaves the card live, and the card's own decision drops it first`() = runTest {
        actionQueue.taps.value = mapOf(AN_APPROVAL_ID.value to QueuedApprovalAction(NotificationDecision.Approve, isSending = false, isRunning = false))
        createPresenter().testOnScreen {
            val live = awaitLast()
            assertThat(live.canDecide).isTrue()
            live.eventSink(ApprovalEvent.Reject)
            awaitLast()
        }
        assertThat(actionQueue.dropped).containsExactly(AN_APPROVAL_ID.value)
        assertThat(actionQueue.taps.value).isEmpty()
        assertThat(decided).containsExactly(ApprovalDecision.Reject)
    }

    @Test
    fun `a closed block request reads the agent's blocks, and says Blocked while they block the person`() = runTest {
        blocks = AgentsResult.Success(setOf(AN_AGENT_ID))
        for (state in listOf(CardState.Approved, CardState.Expired)) {
            card = aBlockRequest(state)
            createPresenter().testOnScreen {
                val blocked = awaitLast().shownCard()
                assertThat(blocked.isBlocked).isTrue()
                assertThat(blocked.isReadingBlocks).isFalse()
                awaitLast().eventSink(ApprovalEvent.Done)
                assertThat(awaitLast().isClosed).isTrue()
            }
        }
    }

    @Test
    fun `a closed block request whose person isn't blocked now says how it ended`() = runTest {
        blocks = AgentsResult.Success(setOf(AgentId.of("another-agent")))
        val table = mapOf(
            CardState.Approved to ClosedOutcome.Approved,
            CardState.Expired to ClosedOutcome.ClosedNobodyBlocked,
            CardState.Rejected to ClosedOutcome.NotBlocked,
        )
        for ((state, outcome) in table) {
            card = aBlockRequest(state)
            createPresenter().testOnScreen {
                val closed = awaitLast().shownCard()
                assertThat(closed.isBlocked).isFalse()
                assertThat(closed.closedOutcome).isEqualTo(outcome)
                // Done is only for a blocked one
                awaitLast().eventSink(ApprovalEvent.Done)
                assertThat(awaitLast().isClosed).isFalse()
            }
        }
        // A rejected request blocked nobody: its blocks aren't read
        assertThat(blocksReads).isEqualTo(2)
    }

    @Test
    fun `blocks that can't be read are no guess - an approved block reads as blocked, an expired one as not`() = runTest {
        blocks = AgentsResult.Failure(AgentsError.Server(500))
        card = aBlockRequest(CardState.Approved)
        createPresenter().testOnScreen { assertThat(awaitLast().shownCard().isBlocked).isTrue() }
        card = aBlockRequest(CardState.Expired)
        createPresenter().testOnScreen {
            val expired = awaitLast().shownCard()
            assertThat(expired.isBlocked).isFalse()
            assertThat(expired.closedOutcome).isEqualTo(ClosedOutcome.ClosedNobodyBlocked)
        }
    }

    @Test
    fun `the first read of the blocks holds the top, for two seconds at most`() = runTest {
        blocksGate = CompletableDeferred()
        card = aBlockRequest(CardState.Approved)
        createPresenter().testOnScreen {
            assertThat(awaitLast().shownCard().isReadingBlocks).isTrue()
            advanceTimeBy(2_100)
            assertThat(awaitLast().shownCard().isReadingBlocks).isFalse()
            blocksGate?.complete(Unit)
        }
    }

    private fun aBlockRequest(state: CardState) = anApproval(
        state = state,
        decidedBy = "@alice:server.org".takeIf { state != CardState.Pending },
        context = ApprovalContext.BlockRequest(SPAMMER, "!dm:spiral.md", true, "Spam", null),
    )

    @Test
    fun `recorded but not delivered has one button, no second decision`() = runTest {
        outcomes += DecideOutcome.Recorded(Delivery.SendFailed)
        createPresenter().testOnScreen {
            awaitLast().eventSink(ApprovalEvent.Approve)
            val alert = awaitLast()
            assertThat(alert.decision).isEqualTo(ApprovalDecisionState.Alert(ApprovalAlert.SendFailed, AfterAlert.Close))
            alert.eventSink(ApprovalEvent.AlertConfirmed)
            assertThat(awaitLast().isClosed).isTrue()
            assertThat(decided).containsExactly(ApprovalDecision.Approve)
        }
    }

    @Test
    fun `the closing alerts close the card`() = runTest {
        val closing = mapOf(
            DecideOutcome.TargetBlocked to ApprovalAlert.TargetBlocked,
            DecideOutcome.NotFound to ApprovalAlert.NotFound,
            DecideOutcome.AlreadyDecided to ApprovalAlert.AlreadyClosed,
        )
        for ((outcome, alert) in closing) {
            outcomes += outcome
            createPresenter().testOnScreen {
                awaitLast().eventSink(ApprovalEvent.Approve)
                val state = awaitLast()
                assertThat(state.decision).isEqualTo(ApprovalDecisionState.Alert(alert, AfterAlert.Close))
                assertThat(state.canDecide).isFalse()
                state.eventSink(ApprovalEvent.AlertDismissed)
                assertThat(awaitLast().isClosed).isTrue()
            }
        }
    }

    @Test
    fun `a paused agent decided nothing, the buttons are live again, without a read`() = runTest {
        outcomes += DecideOutcome.AgentPaused
        createPresenter().testOnScreen {
            awaitLast().eventSink(ApprovalEvent.Approve)
            val alert = awaitLast()
            assertThat(alert.decision).isEqualTo(ApprovalDecisionState.Alert(ApprovalAlert.AgentPaused, AfterAlert.Stay))
            alert.eventSink(ApprovalEvent.AlertConfirmed)
            val after = awaitLast()
            assertThat(after.canDecide).isTrue()
            assertThat(after.isClosed).isFalse()
            assertThat(fetches).isEqualTo(1)
            assertThat(store.reread).isEmpty()
        }
    }

    @Test
    fun `nothing left the device, the generic alert, and the card stays live`() = runTest {
        outcomes += DecideOutcome.NotActed(null)
        createPresenter().testOnScreen {
            awaitLast().eventSink(ApprovalEvent.Reject)
            awaitLast().eventSink(ApprovalEvent.AlertConfirmed)
            val after = awaitLast()
            assertThat(after.canDecide).isTrue()
            assertThat(fetches).isEqualTo(1)
            assertThat(decided).containsExactly(ApprovalDecision.Reject)
        }
    }

    @Test
    fun `an unclear answer is read, never sent again, and the card then says what happened`() = runTest {
        outcomes += DecideOutcome.Unclear(504)
        createPresenter().testOnScreen {
            awaitLast().eventSink(ApprovalEvent.Approve)
            val alert = awaitLast()
            assertThat(alert.decision).isEqualTo(ApprovalDecisionState.Alert(ApprovalAlert.Generic, AfterAlert.ReadAgain))
            // The decision landed after all
            card = card.copy(state = CardState.Approved, decidedBy = "@me:spiral.md")
            alert.eventSink(ApprovalEvent.AlertConfirmed)
            val after = awaitLast()
            assertThat(fetches).isEqualTo(2)
            assertThat(after.loadedCard().status).isInstanceOf(CardStatus.Closed::class.java)
            assertThat(after.canDecide).isFalse()
            assertThat(after.isClosed).isFalse()
            assertThat(decided).containsExactly(ApprovalDecision.Approve)
        }
    }

    @Test
    fun `already decided after an unclear answer of this opening is read, not called closed`() = runTest {
        outcomes += DecideOutcome.Unauthorized
        outcomes += DecideOutcome.Unclear(null)
        outcomes += DecideOutcome.AlreadyDecided
        createPresenter().testOnScreen {
            // An answer that says nothing about the tap, read, still pending
            awaitLast().eventSink(ApprovalEvent.Approve)
            awaitLast().eventSink(ApprovalEvent.AlertConfirmed)
            awaitLast().eventSink(ApprovalEvent.Approve)
            awaitLast().eventSink(ApprovalEvent.AlertDismissed)
            // The person taps again; the server says it is decided: their own earlier tap, maybe
            awaitLast().eventSink(ApprovalEvent.Approve)
            val after = awaitLast()
            assertThat(after.decision).isEqualTo(ApprovalDecisionState.Idle)
            assertThat(fetches).isEqualTo(4)
            assertThat(decided).containsExactly(ApprovalDecision.Approve, ApprovalDecision.Approve, ApprovalDecision.Approve)
        }
    }

    @Test
    fun `a block that failed on the server offers Retry, which sends again only on the tap`() = runTest {
        card = anApproval(context = ApprovalContext.BlockRequest("@spam:example.org", "!dm:spiral.md", true, "Spam", null))
        outcomes += DecideOutcome.Unclear(500)
        outcomes += DecideOutcome.Unclear(500)
        outcomes += DecideOutcome.Recorded(Delivery.Applied)
        createPresenter().testOnScreen {
            awaitLast().eventSink(ApprovalEvent.Approve)
            val first = awaitLast()
            assertThat(first.decision).isEqualTo(ApprovalDecisionState.Alert(ApprovalAlert.BlockFailed, AfterAlert.Retry))
            // Cancel: still pending, nothing sent
            first.eventSink(ApprovalEvent.AlertDismissed)
            val cancelled = awaitLast()
            assertThat(cancelled.canDecide).isTrue()
            assertThat(decided).hasSize(1)
            cancelled.eventSink(ApprovalEvent.Approve)
            awaitLast().eventSink(ApprovalEvent.AlertConfirmed)
            assertThat(awaitLast().decision).isEqualTo(ApprovalDecisionState.Blocked)
            assertThat(decided).containsExactly(ApprovalDecision.Approve, ApprovalDecision.Approve, ApprovalDecision.Approve)
        }
    }

    @Test
    fun `after a decision, what waits and the activity held are read again`() = runTest {
        store.givenLoaded(AgentsResource.NeedsAction, aNeedsAction())
        store.givenLoaded(AgentsResource.Activity(AN_AGENT_ID, ActivityFilter.PendingConsent), Paged(persistentListOf(), null))
        createPresenter().testOnScreen {
            awaitLast().eventSink(ApprovalEvent.Approve)
            assertThat(awaitLast().isClosed).isTrue()
            assertThat(store.reread).containsExactly(AgentsResource.NeedsAction, AgentsResource.Activity(AN_AGENT_ID, ActivityFilter.PendingConsent))
        }
    }

    @Test
    fun `a re-read that failed leaves the card read-only, with Retry`() = runTest {
        outcomes += DecideOutcome.Refused(403)
        createPresenter().testOnScreen {
            awaitLast().eventSink(ApprovalEvent.Reject)
            fetchResult = { AgentsResult.Failure(AgentsError.Transport) }
            awaitLast().eventSink(ApprovalEvent.AlertConfirmed)
            val failed = awaitLast()
            assertThat((failed.load as ApprovalLoad.Loaded).reread).isEqualTo(CardReread.Failed)
            assertThat(failed.canDecide).isFalse()
            failed.eventSink(ApprovalEvent.Reject)
            fetchResult = { AgentsResult.Success(card) }
            failed.eventSink(ApprovalEvent.RetryRead)
            val again = awaitLast()
            assertThat((again.load as ApprovalLoad.Loaded).reread).isEqualTo(CardReread.None)
            assertThat(again.canDecide).isTrue()
            assertThat(decided).containsExactly(ApprovalDecision.Reject)
        }
    }

    /** The card is left while its decision is out: the request is not answered when it goes. */
    private var keepsDecisionOut = false

    @Test
    fun `a card left while its decision is out shows it on its way when opened again, and then closes`() = runTest {
        decideGate = CompletableDeferred()
        keepsDecisionOut = true
        store.givenLoaded(AgentsResource.NeedsAction, aNeedsAction())
        createPresenter().testOnScreen {
            awaitLast().eventSink(ApprovalEvent.Approve)
            assertThat(awaitLast().decision).isEqualTo(ApprovalDecisionState.Submitting(ApprovalDecision.Approve))
        }
        // Back, and the card again from the hub
        createPresenter().testOnScreen {
            val reopened = awaitLast()
            assertThat(reopened.load).isInstanceOf(ApprovalLoad.Loaded::class.java)
            assertThat(reopened.decision).isEqualTo(ApprovalDecisionState.Submitting(ApprovalDecision.Approve))
            assertThat(reopened.canDecide).isFalse()
            reopened.eventSink(ApprovalEvent.Approve)
            reopened.eventSink(ApprovalEvent.Reject)
            decideGate!!.complete(Unit)
            assertThat(awaitLast().isClosed).isTrue()
        }
        assertThat(decided).containsExactly(ApprovalDecision.Approve)
        assertThat(store.reread).contains(AgentsResource.NeedsAction)
    }

    @Test
    fun `an answer that comes when no card is open is followed up all the same, and a failed delivery is said`() = runTest {
        decideGate = CompletableDeferred()
        keepsDecisionOut = true
        outcomes += DecideOutcome.Recorded(Delivery.SendFailed)
        store.givenLoaded(AgentsResource.NeedsAction, aNeedsAction())
        createPresenter().testOnScreen {
            awaitLast().eventSink(ApprovalEvent.Approve)
            awaitLast()
        }
        decideGate!!.complete(Unit)
        delay(100)
        assertThat(store.reread).contains(AgentsResource.NeedsAction)
        // Kept for the hub to say, in the session: never in the app's snackbar, which outlives the session
        assertThat(decider!!.undelivered.value).containsExactly(AN_APPROVAL_ID)
        assertThat(snackbarDispatcher.snackbarMessage.first()).isNull()
        assertThat(decider!!.runs.value).isEmpty()
        // Opened again, the card reads itself and has nothing left over
        createPresenter().testOnScreen {
            val state = awaitLast()
            assertThat(state.decision).isEqualTo(ApprovalDecisionState.Idle)
            assertThat(state.isClosed).isFalse()
        }
        assertThat(decided).containsExactly(ApprovalDecision.Approve)
    }

    @Test
    fun `another decision of the card on its way - the card reads itself, says nothing and sends nothing more`() = runTest {
        outcomes += DecideOutcome.InFlight
        createPresenter().testOnScreen {
            awaitLast().eventSink(ApprovalEvent.Approve)
            val state = awaitLast()
            assertThat(state.decision).isEqualTo(ApprovalDecisionState.Idle)
            assertThat(fetches).isEqualTo(2)
            assertThat(decided).containsExactly(ApprovalDecision.Approve)
        }
    }

    @Test
    fun `the hub's preview of a card is never what is decided over`() = runTest {
        fetchGate = CompletableDeferred()
        store.givenLoaded(AgentsResource.NeedsAction, aNeedsAction(items = listOf(NeedsActionItem.ApprovalCard(card.copy(draftBody = "A preview")))))
        createPresenter().testOnScreen {
            val loading = awaitLast()
            assertThat(loading.load).isEqualTo(ApprovalLoad.Loading)
            assertThat(loading.canDecide).isFalse()
            fetchGate!!.complete(Unit)
            assertThat(awaitLast().loadedCard().approval.draftBody).isEqualTo("Hi there")
        }
    }

    @Test
    fun `a card that turned out closed has no field to edit, only what was sent`() = runTest {
        outcomes += DecideOutcome.Unclear(504)
        createPresenter().testOnScreen {
            awaitLast().eventSink(ApprovalEvent.BeginEdit)
            awaitLast().eventSink(ApprovalEvent.EditChanged("Other words"))
            awaitLast().eventSink(ApprovalEvent.CommitEdit)
            card = card.copy(state = CardState.Edited("Other words"))
            awaitLast().eventSink(ApprovalEvent.AlertConfirmed)
            val after = awaitLast()
            assertThat(after.editing).isNull()
            assertThat(after.loadedCard().status).isEqualTo(CardStatus.Closed(finalText = "Other words"))
        }
    }

    private fun ApprovalState.loadedCard(): ApprovalCard = (load as ApprovalLoad.Loaded).card

    /** The session's: one for every card of a test, as for every card of a session. */
    private var decider: ApprovalDecider? = null
    private val snackbarDispatcher = SnackbarDispatcher()
    private val actionQueue = FakeApprovalActionQueue()
    private var blocksGate: CompletableDeferred<Unit>? = null
    private var blocksReads = 0
    private var blocks: AgentsResult<Set<AgentId>> = AgentsResult.Success(emptySet())

    private suspend fun blocksRead(contact: String): AgentsResult<Set<AgentId>> {
        assertThat(contact).isEqualTo(SPAMMER)
        blocksReads++
        blocksGate?.await()
        return blocks
    }

    private fun TestScope.createPresenter(matrixClient: MatrixClient = client) = ApprovalPresenter(
        id = AN_APPROVAL_ID,
        decisions = decisions,
        decider = decider ?: ApprovalDecider(decisions, store, actionQueue, matrixClient, sessionCoroutineScope = backgroundScope).also { decider = it },
        repository = FakeAgentsRepository(agentsBlockingResult = { contact -> blocksRead(contact) }),
        actionQueue = actionQueue,
        profileNames = ProfileNames(matrixClient, sessionCoroutineScope = backgroundScope),
        matrixClient = matrixClient,
        systemClock = FakeSystemClock(epochMillisResult = AN_AGENTS_INSTANT.toEpochMilliseconds()),
    )

    private var last: ApprovalState? = null

    private suspend fun ApprovalPresenter.testOnScreen(
        lifecycleOwner: FakeLifecycleOwner = FakeLifecycleOwner(Lifecycle.State.RESUMED),
        block: suspend TurbineTestContext<ApprovalState>.() -> Unit,
    ) {
        last = null
        testWithLifecycleOwner(lifecycleOwner) {
            try {
                block()
            } finally {
                fetchGate?.complete(Unit)
                if (!keepsDecisionOut) decideGate?.complete(Unit)
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun TurbineTestContext<ApprovalState>.awaitLast(): ApprovalState {
        delay(100)
        val state = try {
            expectMostRecentItem()
        } catch (_: AssertionError) {
            checkNotNull(last)
        }
        last = state
        return state
    }
}

private const val SPAMMER = "@spam:example.org"

private fun ApprovalState.shownCard(): ApprovalCard = (load as ApprovalLoad.Loaded).card
