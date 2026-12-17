/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.hub

import androidx.lifecycle.Lifecycle
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agents.impl.approval.ApprovalDecider
import io.element.android.features.agents.impl.approval.FakeApprovalActionQueue
import io.element.android.features.agents.impl.blocked.LoadMore
import io.element.android.features.agents.impl.common.ActivityListState
import io.element.android.features.agents.impl.common.ProfileNames
import io.element.android.features.agents.impl.common.RoomLabel
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.ApprovalDecision
import io.element.android.libraries.agents.api.DecideOutcome
import io.element.android.libraries.agents.api.Delivery
import io.element.android.libraries.agents.api.model.ActivityRow
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.api.model.NeedsActionItem
import io.element.android.libraries.agents.api.model.Paged
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.libraries.agents.api.model.VisitorMessageKind
import io.element.android.libraries.agents.api.rules.ApprovalContext
import io.element.android.libraries.agents.test.AN_AGENTS_INSTANT
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.AN_APPROVAL_ID
import io.element.android.libraries.agents.test.FakeAgentsRepository
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.FakeApprovalDecisions
import io.element.android.libraries.agents.test.aNeedsAction
import io.element.android.libraries.agents.test.aVisitorMessage
import io.element.android.libraries.agents.test.anActivityRow
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.agents.test.anAgentSpace
import io.element.android.libraries.agents.test.anAgentVerification
import io.element.android.libraries.agents.test.anApproval
import io.element.android.libraries.agents.test.someAgentSpaces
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
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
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
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class NotificationsHubPresenterTest {
    private var loadMoreResult: AgentsResult<Unit> = AgentsResult.Success(Unit)
    private var spacesAfterReread: (() -> Unit)? = null
    private val store = FakeAgentsStore(
        rereadResult = { if (it == AgentsResource.Spaces) spacesAfterReread?.invoke() },
        loadMoreResult = { loadMoreResult },
    )
    private var seenCount = 0
    private var seenResult: AgentsResult<Unit> = AgentsResult.Success(Unit)
    private var dismissResult: AgentsResult<Unit> = AgentsResult.Success(Unit)
    private val dismissed = mutableListOf<String>()
    private val repository = FakeAgentsRepository(
        markNotificationsSeenResult = {
            seenCount++
            seenResult
        },
        dismissVisitorMessageResult = {
            dismissed += it
            dismissResult
        },
    )
    private val summaries = MutableStateFlow(
        listOf(
            aRoomSummary(roomId = RoomId("!family:spiral.md"), name = "Family"),
            aRoomSummary(roomId = RoomId("!dm:spiral.md"), name = "Bob"),
            aRoomSummary(roomId = RoomId("!invited:spiral.md"), name = "Invited", currentUserMembership = CurrentUserMembership.INVITED),
        )
    )
    private val client = FakeMatrixClient(roomListService = FakeRoomListService(allRooms = FakeDynamicRoomList(summaries = summaries)))
    private val clock = FakeSystemClock(epochMillisResult = AN_AGENTS_INSTANT.toEpochMilliseconds())
    private val snackbarDispatcher = SnackbarDispatcher()
    private val navigated = mutableListOf<Any>()
    private val navigator = object : NotificationsHubNavigator {
        override fun openApproval(id: ApprovalId) {
            navigated += id
        }

        override fun openVerification(id: VerificationId) {
            navigated += id
        }

        override fun openRoom(roomId: RoomId) {
            navigated += roomId
        }

        override fun openPeopleSettings(agentId: AgentId) {
            navigated += "people:${agentId.value}"
        }
    }

    private fun givenSpaces() = store.givenLoaded(
        AgentsResource.Spaces,
        someAgentSpaces(spaces = listOf(anAgentSpace(agents = listOf(anAgentCard(displayName = "Ann's assistant"))))),
    )

    private fun givenActivity(vararg rows: ActivityRow, nextCursor: String? = null) =
        store.givenLoaded(AgentsResource.HubActivity, Paged(persistentListOf(*rows), nextCursor))

    @Test
    fun `opening the hub is the seen gesture, once, and what waits is refreshed`() = runTest {
        createPresenter().testOnScreen {
            awaitLast()
            awaitLast()
            assertThat(seenCount).isEqualTo(1)
            assertThat(store.refreshed).contains(AgentsResource.NeedsAction)
            assertThat(store.shown).containsAtLeast(AgentsResource.NeedsAction, AgentsResource.HubActivity, AgentsResource.Spaces)
        }
    }

    @Test
    fun `a failed seen is only logged`() = runTest {
        seenResult = AgentsResult.Failure(AgentsError.Transport)
        store.givenLoaded(AgentsResource.NeedsAction, aNeedsAction())
        givenActivity()
        createPresenter().testOnScreen {
            val state = awaitLast()
            assertThat(seenCount).isEqualTo(1)
            assertThat(state.snackbarMessage).isNull()
            assertThat(state.isEmpty).isTrue()
        }
    }

    @Test
    fun `cards and verifications newest first, the preview cut at 160, whom it is about by name, then MXID, then room`() = runTest {
        givenSpaces()
        client.givenGetProfileResult(UserId("@olena:spiral.md"), Result.success(MatrixUser(UserId("@olena:spiral.md"), displayName = "Olena")))
        val long = "  " + "a".repeat(200) + "  "
        val named = anApproval(
            id = ApprovalId.of("01933f2a-7c2e-7b44-9a51-000000000001"),
            draftBody = long,
            context = ApprovalContext.FirstContact("@olena:spiral.md"),
            createdAt = AN_AGENTS_INSTANT - 3.minutes,
        )
        val unnamed = anApproval(
            id = ApprovalId.of("01933f2a-7c2e-7b44-9a51-000000000002"),
            draftBody = " Hi ",
            context = ApprovalContext.Generic("@x:example.org"),
            createdAt = AN_AGENTS_INSTANT - 1.minutes,
        )
        val roomOnly = anApproval(
            id = ApprovalId.of("01933f2a-7c2e-7b44-9a51-000000000003"),
            context = ApprovalContext.Generic(null),
            targetRoomId = "!family:spiral.md",
            createdAt = AN_AGENTS_INSTANT - 5.minutes,
        )
        val unknownRoom = anApproval(
            id = ApprovalId.of("01933f2a-7c2e-7b44-9a51-000000000004"),
            context = ApprovalContext.Generic(null),
            targetRoomId = "!elsewhere:spiral.md",
            createdAt = AN_AGENTS_INSTANT - 6.minutes,
        )
        val verification = anAgentVerification(createdAt = AN_AGENTS_INSTANT - 2.minutes)
        store.givenLoaded(
            AgentsResource.NeedsAction,
            aNeedsAction(
                items = listOf(
                    NeedsActionItem.ApprovalCard(roomOnly),
                    NeedsActionItem.ApprovalCard(named),
                    NeedsActionItem.VerificationRequest(verification),
                    NeedsActionItem.ApprovalCard(unknownRoom),
                    NeedsActionItem.ApprovalCard(unnamed),
                )
            ),
        )
        createPresenter().testOnScreen {
            val rows = (awaitLast().needsAction as HubNeedsAction.Rows).items
            assertThat(rows.map { it.createdAt }).isInOrder(Comparator.reverseOrder<Instant>())
            val byId = rows.filterIsInstance<NeedsActionRow.Approval>().associateBy { it.id }
            assertThat(byId.getValue(named.id).preview).isEqualTo("a".repeat(160) + "…")
            assertThat(byId.getValue(named.id).detail).isEqualTo(ApprovalRowDetail.Person("Olena"))
            assertThat(byId.getValue(named.id).agentName).isEqualTo("Ann's assistant")
            assertThat(byId.getValue(unnamed.id).preview).isEqualTo("Hi")
            assertThat(byId.getValue(unnamed.id).detail).isEqualTo(ApprovalRowDetail.Person("@x:example.org"))
            assertThat(byId.getValue(roomOnly.id).detail).isEqualTo(ApprovalRowDetail.Room(RoomLabel.Named("Family")))
            assertThat(byId.getValue(unknownRoom.id).detail).isEqualTo(ApprovalRowDetail.Room(RoomLabel.AConversation))
            val verificationRow = rows.filterIsInstance<NeedsActionRow.Verification>().single()
            assertThat(verificationRow.requesterId).isEqualTo("@bob:spiral.md")
            assertThat(verificationRow.deviceId).isEqualTo("DEVICE")
        }
    }

    @Test
    fun `the MXID stands until the name is read, and each MXID is read once`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var reads = 0
        val slowClient = object : MatrixClient by client {
            override suspend fun getProfile(userId: UserId): Result<MatrixUser> {
                reads++
                gate.await()
                return Result.success(MatrixUser(userId, displayName = "Olena"))
            }
        }
        store.givenLoaded(
            AgentsResource.NeedsAction,
            aNeedsAction(
                items = listOf(NeedsActionItem.ApprovalCard(anApproval(context = ApprovalContext.FirstContact("@olena:spiral.md")))),
                visitors = listOf(aVisitorMessage(visitorId = "@olena:spiral.md")),
            ),
        )
        createPresenter(matrixClient = slowClient).testOnScreen {
            val before = awaitLast()
            assertThat((before.needsAction as HubNeedsAction.Rows).items.single().let { (it as NeedsActionRow.Approval).detail })
                .isEqualTo(ApprovalRowDetail.Person("@olena:spiral.md"))
            assertThat(before.visitors.single().visitorName).isEqualTo("@olena:spiral.md")
            gate.complete(Unit)
            val after = awaitLast()
            assertThat((after.needsAction as HubNeedsAction.Rows).items.single().let { (it as NeedsActionRow.Approval).detail })
                .isEqualTo(ApprovalRowDetail.Person("Olena"))
            assertThat(after.visitors.single().visitorName).isEqualTo("Olena")
            assertThat(reads).isEqualTo(1)
        }
    }

    @Test
    fun `what waits failed with nothing held, Retry reads it and the activity again`() = runTest {
        store.givenRead(AgentsResource.NeedsAction, AgentsRead.Failed(AgentsError.Transport))
        createPresenter().testOnScreen {
            val state = awaitLast()
            assertThat(state.needsAction).isEqualTo(HubNeedsAction.Failed)
            assertThat(state.activity).isEqualTo(ActivityListState.Loading)
            assertThat(state.isEmpty).isFalse()
            state.eventSink(NotificationsHubEvent.Retry)
            awaitLast()
            assertThat(store.reread).containsExactly(AgentsResource.NeedsAction, AgentsResource.HubActivity)
        }
    }

    @Test
    fun `empty only once everything is read, and the activity is whole`() = runTest {
        store.givenLoaded(AgentsResource.NeedsAction, aNeedsAction())
        createPresenter().testOnScreen {
            // The activity is still read
            assertThat(awaitLast().isEmpty).isFalse()
            givenActivity(nextCursor = "c1")
            // A page follows
            assertThat(awaitLast().isEmpty).isFalse()
            givenActivity()
            assertThat(awaitLast().isEmpty).isTrue()
            store.givenLoaded(AgentsResource.NeedsAction, aNeedsAction(visitors = listOf(aVisitorMessage())))
            assertThat(awaitLast().isEmpty).isFalse()
        }
    }

    @Test
    fun `a visitor's row has the title by kind, the text cut, none for a missed call`() = runTest {
        givenSpaces()
        store.givenLoaded(
            AgentsResource.NeedsAction,
            aNeedsAction(
                visitors = listOf(
                    aVisitorMessage(id = "m", body = " " + "b".repeat(170)),
                    aVisitorMessage(id = "c", kind = VisitorMessageKind.MissedCall, body = "ignored"),
                    aVisitorMessage(id = "e", body = "   "),
                )
            ),
        )
        createPresenter().testOnScreen {
            val visitors = awaitLast().visitors
            assertThat(visitors.map { it.text }).containsExactly("b".repeat(160) + "…", null, null).inOrder()
            assertThat(
                visitors.map { it.kind }
            ).containsExactly(VisitorMessageKind.Message, VisitorMessageKind.MissedCall, VisitorMessageKind.Message).inOrder()
            assertThat(visitors.first().agentName).isEqualTo("Ann's assistant")
        }
    }

    @Test
    fun `a dismissed visitor's row is gone at once and stays gone when the server took it`() = runTest {
        val message = aVisitorMessage()
        store.givenLoaded(AgentsResource.NeedsAction, aNeedsAction(visitors = listOf(message)))
        createPresenter().testOnScreen {
            awaitLast().eventSink(NotificationsHubEvent.DismissVisitor(message))
            awaitLast()
            assertThat(store.removedVisitorMessages).containsExactly(message.id)
            assertThat(dismissed).containsExactly(message.id)
            assertThat(store.restoredVisitorMessages).isEmpty()
        }
    }

    @Test
    fun `a dismiss the server refused puts the row back, with a toast`() = runTest {
        dismissResult = AgentsResult.Failure(AgentsError.Server(500))
        val message = aVisitorMessage()
        store.givenLoaded(AgentsResource.NeedsAction, aNeedsAction(visitors = listOf(message)))
        createPresenter().testOnScreen {
            awaitLast().eventSink(NotificationsHubEvent.DismissVisitor(message))
            val state = awaitLast()
            assertThat(store.removedVisitorMessages).containsExactly(message.id)
            assertThat(store.restoredVisitorMessages).containsExactly(message)
            assertThat(state.snackbarMessage?.messageResId).isEqualTo(SpiralStrings.screen_notifications_hub_visitor_dismiss_failed)
        }
    }

    @Test
    fun `a visitor in a chat this device joined opens it, otherwise the agent's people settings`() = runTest {
        givenSpaces()
        store.givenLoaded(AgentsResource.NeedsAction, aNeedsAction())
        createPresenter().testOnScreen {
            val state = awaitLast()
            state.eventSink(NotificationsHubEvent.SelectVisitor(aVisitorMessage(roomId = "!dm:spiral.md")))
            state.eventSink(NotificationsHubEvent.SelectVisitor(aVisitorMessage(roomId = "!invited:spiral.md")))
            state.eventSink(NotificationsHubEvent.SelectVisitor(aVisitorMessage(roomId = "!unknown:spiral.md")))
            awaitLast()
            assertThat(navigated).containsExactly(
                RoomId("!dm:spiral.md"),
                "people:${AN_AGENT_ID.value}",
                "people:${AN_AGENT_ID.value}",
            ).inOrder()
            assertThat(store.reread).isEmpty()
        }
    }

    @Test
    fun `an agent missing from the spaces is read once more, then a toast`() = runTest {
        store.givenLoaded(AgentsResource.Spaces, someAgentSpaces(spaces = emptyList()))
        store.givenLoaded(AgentsResource.NeedsAction, aNeedsAction())
        createPresenter().testOnScreen {
            awaitLast().eventSink(NotificationsHubEvent.SelectVisitor(aVisitorMessage(roomId = "!unknown:spiral.md")))
            val state = awaitLast()
            assertThat(store.reread).containsExactly(AgentsResource.Spaces)
            assertThat(navigated).isEmpty()
            assertThat(state.snackbarMessage?.messageResId).isEqualTo(CommonStrings.error_unknown)
            // The second read found it
            spacesAfterReread = { givenSpaces() }
            state.eventSink(NotificationsHubEvent.SelectVisitor(aVisitorMessage(roomId = "!unknown:spiral.md")))
            awaitLast()
            assertThat(navigated).containsExactly("people:${AN_AGENT_ID.value}")
        }
    }

    @Test
    fun `a card and a verification open theirs`() = runTest {
        createPresenter().testOnScreen {
            val state = awaitLast()
            state.eventSink(NotificationsHubEvent.SelectApproval(ApprovalId.of("01933f2a-7c2e-7b44-9a51-00000000000a")))
            state.eventSink(NotificationsHubEvent.SelectVerification(VerificationId.of("01933f2a-7c2e-7b44-9a51-00000000000b")))
            assertThat(navigated).containsExactly(
                ApprovalId.of("01933f2a-7c2e-7b44-9a51-00000000000a"),
                VerificationId.of("01933f2a-7c2e-7b44-9a51-00000000000b"),
            ).inOrder()
        }
    }

    @Test
    fun `the activity starts with the agent's name, and a next page that failed is tried again`() = runTest {
        givenSpaces()
        store.givenLoaded(AgentsResource.NeedsAction, aNeedsAction())
        givenActivity(anActivityRow(roomId = "!family:spiral.md"), nextCursor = "c1")
        loadMoreResult = AgentsResult.Failure(AgentsError.Transport)
        createPresenter().testOnScreen {
            val rows = awaitLast().activity as ActivityListState.Rows
            assertThat(rows.items.single().agentName).isEqualTo("Ann's assistant")
            assertThat(rows.items.single().room).isEqualTo(RoomLabel.Named("Family"))
            assertThat(rows.more).isEqualTo(LoadMore.Ready)
            awaitLast().eventSink(NotificationsHubEvent.LoadMore)
            assertThat((awaitLast().activity as ActivityListState.Rows).more).isEqualTo(LoadMore.Failed)
            loadMoreResult = AgentsResult.Success(Unit)
            awaitLast().eventSink(NotificationsHubEvent.LoadMore)
            assertThat((awaitLast().activity as ActivityListState.Rows).more).isEqualTo(LoadMore.Ready)
        }
    }

    @Test
    fun `the activity failed has its own error`() = runTest {
        store.givenLoaded(AgentsResource.NeedsAction, aNeedsAction())
        store.givenRead(AgentsResource.HubActivity, AgentsRead.Failed(AgentsError.Transport))
        createPresenter().testOnScreen {
            assertThat(awaitLast().activity).isEqualTo(ActivityListState.Failed)
        }
    }

    @Test
    fun `the clock moves every 30 s while the hub is open`() = runTest {
        createPresenter().testOnScreen {
            assertThat(awaitLast().now).isEqualTo(AN_AGENTS_INSTANT)
            clock.epochMillisResult = (AN_AGENTS_INSTANT + 1.minutes).toEpochMilliseconds()
            advanceTimeBy(31.seconds)
            assertThat(awaitLast().now).isEqualTo(AN_AGENTS_INSTANT + 1.minutes)
        }
    }

    private var profileNames: ProfileNames? = null
    private var decider: ApprovalDecider? = null
    private val decisions = FakeApprovalDecisions(decideResult = { _, _ -> DecideOutcome.Recorded(Delivery.SendFailed) })

    @Test
    fun `a decision recorded but not delivered whose card was left is said here, once`() = runTest {
        // Sent, and the card left before the answer: no card saw it
        createPresenter()
        decider!!.decide(AN_APPROVAL_ID, AN_AGENT_ID, ApprovalDecision.Approve)
        advanceTimeBy(1.seconds)
        assertThat(snackbarDispatcher.snackbarMessage.first()).isNull()
        createPresenter().testOnScreen {
            assertThat(awaitLast().snackbarMessage?.messageResId).isEqualTo(SpiralStrings.screen_approval_detail_send_failed_subtitle)
        }
        assertThat(decider!!.undelivered.value).isEmpty()
        snackbarDispatcher.clear()
        createPresenter().testOnScreen { assertThat(awaitLast().snackbarMessage).isNull() }
    }

    /** [profileNames] is the session's: one for every opening of a test. */
    private fun TestScope.createPresenter(matrixClient: MatrixClient = client) = NotificationsHubPresenter(
        navigator = navigator,
        store = store,
        repository = repository,
        matrixClient = matrixClient,
        profileNames = profileNames ?: ProfileNames(matrixClient, sessionCoroutineScope = backgroundScope).also { profileNames = it },
        decider = decider ?: ApprovalDecider(
            decisions = decisions,
            store = store,
            actionQueue = FakeApprovalActionQueue(),
            matrixClient = FakeMatrixClient(),
            sessionCoroutineScope = backgroundScope,
        ).also { decider = it },
        systemClock = clock,
        snackbarDispatcher = snackbarDispatcher,
    )

    @Test
    fun `coming back from a card is no new opening - seen once, what waits refreshed again`() = runTest {
        val presenter = createPresenter()
        presenter.testOnScreen { awaitLast() }
        // The card over the hub took it out of composition; Back brings it in again
        presenter.testOnScreen { awaitLast() }
        assertThat(seenCount).isEqualTo(1)
        assertThat(store.refreshed.count { it == AgentsResource.NeedsAction }).isEqualTo(2)
    }

    @Test
    fun `a name read once is there at once when the hub is opened again`() = runTest {
        var reads = 0
        val countingClient = object : MatrixClient by client {
            override suspend fun getProfile(userId: UserId): Result<MatrixUser> {
                reads++
                return Result.success(MatrixUser(userId, displayName = "Olena"))
            }
        }
        store.givenLoaded(AgentsResource.NeedsAction, aNeedsAction(visitors = listOf(aVisitorMessage(visitorId = "@olena:spiral.md"))))
        createPresenter(matrixClient = countingClient).testOnScreen { assertThat(awaitLast().visitors.single().visitorName).isEqualTo("Olena") }
        createPresenter(matrixClient = countingClient).testOnScreen {
            // The first state already has the name: no MXID first
            assertThat(awaitItem().visitors.single().visitorName).isEqualTo("Olena")
        }
        assertThat(reads).isEqualTo(1)
    }

    private var last: NotificationsHubState? = null

    private suspend fun NotificationsHubPresenter.testOnScreen(block: suspend TurbineTestContext<NotificationsHubState>.() -> Unit) {
        last = null
        testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED)) {
            block()
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun TurbineTestContext<NotificationsHubState>.awaitLast(): NotificationsHubState {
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
