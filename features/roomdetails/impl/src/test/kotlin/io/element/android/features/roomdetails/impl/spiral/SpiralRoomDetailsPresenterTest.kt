/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomdetails.impl.spiral

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.appconfig.SpiralEnvironment
import io.element.android.features.call.api.CurrentCall
import io.element.android.features.call.test.FakeCurrentCallService
import io.element.android.features.roomcall.api.RoomCallState
import io.element.android.features.roomcall.api.aStandByCallState
import io.element.android.features.roomdetails.impl.FakeRoomDetailsNavigator
import io.element.android.features.roomdetails.impl.RoomDetailsNavigator
import io.element.android.features.roomdetails.impl.RoomDetailsPresenter
import io.element.android.features.roomdetails.impl.aJoinedRoom
import io.element.android.features.roomdetails.impl.aLeaveRoomState
import io.element.android.features.roomdetails.impl.members.aRoomMember
import io.element.android.features.roomdetails.impl.members.details.RoomMemberDetailsPresenter
import io.element.android.features.userprofile.shared.aUserProfileState
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.api.model.RoomToolsAgent
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.androidutils.clipboard.FakeClipboardHelper
import io.element.android.libraries.androidutils.toast.FakeToastHelper
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.StateEventType
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.core.aBuildMeta
import io.element.android.libraries.matrix.test.encryption.FakeEncryptionService
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.powerlevels.FakeRoomPermissions
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.libraries.matrix.test.spiral.accountKinds
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallRules
import io.element.android.libraries.preferences.test.InMemoryAppPreferencesStore
import io.element.android.libraries.preferences.test.InMemorySessionPreferencesStore
import io.element.android.libraries.push.test.notifications.FakeNotificationCleaner
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.testCoroutineDispatchers
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

/** A16-2 commit 2: Spiral's part of room details, over Element's presenter. */
class SpiralRoomDetailsPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val lifecycleOwner = FakeLifecycleOwner().apply { givenState(Lifecycle.State.RESUMED) }
    private val assistant = UserId("@assistant-me:spiral.md")

    @Test
    fun `no row is drawn before the rights are known, and the page is whole as soon as they are`() = runTest {
        createPresenter(aJoinedRoom()).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            val first = awaitItem()
            assertThat(first.details.arePermissionsKnown).isFalse()
            assertThat(first.showsBody).isFalse()
            runCurrent()
            val known = expectMostRecentItem()
            assertThat(known.details.arePermissionsKnown).isTrue()
            assertThat(known.showsBody).isTrue()
            // Read: nothing waits
            assertThat(known.end.report).isEqualTo(EndRow.Shown)
            assertThat(known.securityFacts.first()).isEqualTo(SecurityFact.Encrypted)
            // A group's sound slot is Mute or Unmute only
            assertThat(known.isAgentChat).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a slow read shows the page after the hold, its waiting rows as placeholders`() = runTest {
        // Whether the room is encrypted isn't known yet
        val room = aJoinedRoom().apply { givenRoomInfo(aRoomInfo().copy(isEncrypted = null)) }
        createPresenter(room).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            runCurrent()
            assertThat(expectMostRecentItem().showsBody).isFalse()
            advanceTimeBy(249)
            runCurrent()
            assertThat(expectMostRecentItem().showsBody).isFalse()
            advanceTimeBy(2)
            runCurrent()
            val shown = expectMostRecentItem()
            assertThat(shown.showsBody).isTrue()
            assertThat(shown.securityFacts.first()).isEqualTo(SecurityFact.EncryptionWaiting)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a chat with an agent being read holds Settings' place, then becomes the own agent's`() = runTest {
        val store = FakeAgentsStore()
        createPresenter(anAgentChat(), agentsStore = store).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            runCurrent()
            val reading = expectMostRecentItem()
            assertThat(store.shown).contains(AgentsResource.Spaces)
            assertThat(reading.ownAgent).isEqualTo(OwnAgentSlot.Reading)
            assertThat(reading.actions.takeLast(2)).containsExactly(RoomAction.Placeholder, RoomAction.More).inOrder()
            assertThat(reading.end.leave).isEqualTo(EndRow.Waiting)
            // Its sound slot may become Settings, from the first frame
            assertThat(reading.isAgentChat).isTrue()
            val card = anAgentCard(userId = assistant)
            store.givenOwnership(assistant, AgentOwnership.Own(card))
            runCurrent()
            val own = expectMostRecentItem()
            assertThat(own.ownAgent).isEqualTo(OwnAgentSlot.Own(card.id, assistant))
            assertThat(own.actions.takeLast(2)).containsExactly(RoomAction.AgentSettings, RoomAction.More).inOrder()
            // The own assistant is never left (W10 § 7.4)
            assertThat(own.end.leave).isEqualTo(EndRow.Hidden)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // P1: W10 § 7.2 (406), § 7.5
    @Test
    fun `a direct chat's hero has its other person's presence, asked as the screen's person`() = runTest {
        val bob = UserId("@bob:spiral.md")
        val presence = FakePeoplePresence().apply { known.value = mapOf(bob to anOnlinePresence()) }
        createPresenter(aPersonChat(canCall = true), peoplePresence = presence).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            runCurrent()
            assertThat(expectMostRecentItem().presence?.isOnline).isTrue()
            assertThat(presence.people.toSet()).containsExactly(bob)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a direct chat's hero has a presence line unless Rust calls the other side a bridge`() = runTest {
        val bob = UserId("@bob:spiral.md")
        for ((kind, hasLine) in listOf(SpiralAccountKind.BRIDGE to false, SpiralAccountKind.PERSON to true, SpiralAccountKind.ASSISTANT to true)) {
            val presenter = createPresenter(aPersonChat(canCall = true), accountKind = accountKinds(bob.value to kind))
            presenter.testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
                runCurrent()
                assertWithMessage("$kind").that(expectMostRecentItem().hasPresenceLine).isEqualTo(hasLine)
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    @Test
    fun `a direct chat's other person is asked only while the details are on the screen`() = runTest {
        val bob = UserId("@bob:spiral.md")
        val presence = FakePeoplePresence().apply { known.value = mapOf(bob to anOnlinePresence()) }
        val lifecycle = FakeLifecycleOwner(Lifecycle.State.RESUMED)
        createPresenter(aPersonChat(canCall = true), peoplePresence = presence).testWithLifecycleOwner(lifecycleOwner = lifecycle) {
            runCurrent()
            assertThat(presence.peopleAskedNow).containsExactly(bob)

            // Notification settings or a member's profile over the details
            lifecycle.givenState(Lifecycle.State.CREATED)
            runCurrent()
            assertThat(presence.peopleAskedNow).isEmpty()
            assertThat(expectMostRecentItem().presence?.isOnline).isTrue()

            lifecycle.givenState(Lifecycle.State.RESUMED)
            runCurrent()
            assertThat(presence.peopleAskedNow).containsExactly(bob)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the owner's paused agent is marked paused, whatever its presence says`() = runTest {
        val store = FakeAgentsStore()
        val presence = FakePeoplePresence().apply { known.value = mapOf(assistant to anOnlinePresence(isAgent = true)) }
        createPresenter(anAgentChat(), agentsStore = store, peoplePresence = presence).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            store.givenOwnership(assistant, AgentOwnership.Own(anAgentCard(userId = assistant, isPaused = true)))
            runCurrent()
            val paused = expectMostRecentItem().presence
            assertThat(paused?.isAgentPaused).isTrue()
            assertThat(paused?.isOnline).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `someone else's agent is never marked paused`() = runTest {
        val store = FakeAgentsStore()
        val presence = FakePeoplePresence().apply { known.value = mapOf(assistant to anOnlinePresence(isAgent = true)) }
        createPresenter(anAgentChat(), agentsStore = store, peoplePresence = presence).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            store.givenOwnership(assistant, AgentOwnership.SomeoneElses)
            runCurrent()
            assertThat(expectMostRecentItem().presence?.isOnline).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a failed ownership read is never «mine»`() = runTest {
        val store = FakeAgentsStore()
        createPresenter(anAgentChat(), agentsStore = store).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            store.givenOwnership(assistant, AgentOwnership.Unknown(isReading = false))
            runCurrent()
            val failed = expectMostRecentItem()
            assertThat(failed.ownAgent).isEqualTo(OwnAgentSlot.None)
            assertThat(failed.actions).doesNotContain(RoomAction.AgentSettings)
            assertThat(failed.end.leave).isEqualTo(EndRow.Hidden)
            // Still a chat with an agent: the slot keeps Settings' room it had while the owner was read
            assertThat(failed.isAgentChat).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a group reads its agents each time the page shows, and counts them only once read`() = runTest {
        val store = FakeAgentsStore()
        val room = aJoinedRoom()
        val resource = AgentsResource.RoomTools(room.roomId)
        createPresenter(room, agentsStore = store).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            runCurrent()
            assertThat(store.shown).contains(resource)
            assertThat(store.refreshed).contains(resource)
            // Read: no number, never 0
            assertThat(expectMostRecentItem().agentsCount).isNull()
            store.givenLoaded(resource, RoomToolsRead(room.roomId, persistentListOf(aRoomToolsAgent("a"), aRoomToolsAgent("b"))))
            runCurrent()
            assertThat(expectMostRecentItem().agentsCount).isEqualTo(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a failed first read shows no number, a failed re-read keeps the count the chat's tools list, and none is 0`() = runTest {
        val store = FakeAgentsStore()
        val room = aJoinedRoom()
        val resource = AgentsResource.RoomTools(room.roomId)
        val two = RoomToolsRead(room.roomId, persistentListOf(aRoomToolsAgent("a"), aRoomToolsAgent("b")))
        createPresenter(room, agentsStore = store).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            runCurrent()
            store.givenRead(resource, AgentsRead.Failed(AgentsError.Transport))
            runCurrent()
            assertThat(expectMostRecentItem().agentsCount).isNull()
            store.givenLoaded(resource, two)
            runCurrent()
            assertThat(expectMostRecentItem().agentsCount).isEqualTo(2)
            // The store keeps a value after a failed read (stale, read again later), as the tools sheet behind the row shows it
            store.givenLoaded(resource, two, isStale = true)
            runCurrent()
            assertThat(expectMostRecentItem().agentsCount).isEqualTo(2)
            // A room the platform answers without agents, as after the last one was removed (S17's 0)
            store.givenLoaded(resource, RoomToolsRead(room.roomId, persistentListOf()))
            runCurrent()
            assertThat(expectMostRecentItem().agentsCount).isEqualTo(0)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `back on the page, from the chat's tools say, its agents are read again`() = runTest {
        val store = FakeAgentsStore()
        val room = aJoinedRoom()
        val resource = AgentsResource.RoomTools(room.roomId)
        createPresenter(room, agentsStore = store).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            runCurrent()
            assertThat(store.refreshed.count { it == resource }).isEqualTo(1)
            // Another page over this one, then back
            lifecycleOwner.givenState(Lifecycle.State.CREATED)
            runCurrent()
            lifecycleOwner.givenState(Lifecycle.State.RESUMED)
            runCurrent()
            assertThat(store.refreshed.count { it == resource }).isEqualTo(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a one-to-one chat has no Agents row, and reads nothing for one`() = runTest {
        val store = FakeAgentsStore()
        val room = anAgentChat()
        createPresenter(room, agentsStore = store).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            runCurrent()
            assertThat(store.shown).doesNotContain(AgentsResource.RoomTools(room.roomId))
            assertThat(store.refreshed).doesNotContain(AgentsResource.RoomTools(room.roomId))
            store.givenLoaded(AgentsResource.RoomTools(room.roomId), RoomToolsRead(room.roomId, persistentListOf(aRoomToolsAgent("a"))))
            runCurrent()
            assertThat(expectMostRecentItem().agentsCount).isNull()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `People counts a group's people, the members the room's hint names left out`() = runTest {
        val server = SpiralEnvironment.SERVER_NAME
        val members = persistentListOf(
            aRoomMember(A_SESSION_ID),
            aRoomMember(UserId("@peer:$server")),
            aRoomMember(UserId("@assistant-me:$server"), isServiceMember = true),
            aRoomMember(UserId("@agent-acme-1:$server"), isServiceMember = true),
            // An agent the hint doesn't name (an old room) is counted, as the room's name counts it
            aRoomMember(UserId("@assistant-old:$server")),
            // Not in the room
            aRoomMember(UserId("@left:$server"), membership = RoomMembershipState.LEAVE),
        )
        val room = aJoinedRoom().apply {
            givenRoomInfo(aRoomInfo(isEncrypted = true, joinedMembersCount = 5))
            givenRoomMembersState(RoomMembersState.Unknown)
        }
        createPresenter(room).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            runCurrent()
            // Not read: no number, never the server's count, which has the agents
            assertThat(expectMostRecentItem().peopleCount).isNull()
            room.givenRoomMembersState(RoomMembersState.Ready(members))
            runCurrent()
            assertThat(expectMostRecentItem().peopleCount).isEqualTo(3)
            // A failed re-read keeps the members it had
            room.givenRoomMembersState(RoomMembersState.Error(IllegalStateException(), members))
            runCurrent()
            assertThat(expectMostRecentItem().peopleCount).isEqualTo(3)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a member list with less than half the joined members gives no count`() = runTest {
        val room = aJoinedRoom().apply {
            givenRoomInfo(aRoomInfo(isEncrypted = true, joinedMembersCount = 6))
            // From the timeline's membership events: two of six
            givenRoomMembersState(RoomMembersState.Ready(persistentListOf(aRoomMember(A_SESSION_ID), aRoomMember(UserId("@peer:spiral.md")))))
        }
        createPresenter(room).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            runCurrent()
            assertThat(expectMostRecentItem().peopleCount).isNull()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a one-to-one chat with an agent has no People count to change`() = runTest {
        createPresenter(anAgentChat()).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            runCurrent()
            assertThat(expectMostRecentItem().peopleCount).isNull()
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun aRoomToolsAgent(name: String) = RoomToolsAgent(
        agentId = AgentId.of(name),
        matrixUserId = "@agent-$name:spiral.md",
        displayName = name,
        ownerMatrixUserId = null,
        isMine = false,
        tools = persistentListOf(),
    )

    @Test
    fun `debug info only in a debuggable build`() = runTest {
        val prefs = InMemoryAppPreferencesStore(isDeveloperModeEnabled = true)
        createPresenter(aJoinedRoom(), appPreferences = prefs, isDebuggable = false).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            runCurrent()
            val state = expectMostRecentItem()
            assertThat(state.details.showDebugInfo).isTrue()
            assertThat(state.showsDebugInfo).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    // ANDROID-PLAN K3: the call slots are reserved from the first frame. The page's rights and the call presenter's own read of the
    // right to call are two reads: whichever lands first, the slots never leave the row and come back
    @Test
    fun `call slots stay reserved while the call presenter's own read of the right to call is still on its way`() = runTest {
        val callState = mutableStateOf<RoomCallState>(aStandByCallState(canStartCall = false, isDM = true))
        createPresenter(aPersonChat(canCall = true), callState = callState).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            assertThat(awaitItem().actions.take(2)).containsExactly(RoomAction.CallWaiting, RoomAction.VideoWaiting).inOrder()
            runCurrent()
            // The page's rights are read; the call presenter still says it can't start a call, as before its own read lands
            val rightsRead = expectMostRecentItem()
            assertThat(rightsRead.details.arePermissionsKnown).isTrue()
            assertThat(rightsRead.actions.take(2)).containsExactly(RoomAction.CallWaiting, RoomAction.VideoWaiting).inOrder()
            callState.value = aStandByCallState(canStartCall = true, isDM = true)
            runCurrent()
            assertThat(expectMostRecentItem().actions.take(2)).containsExactly(RoomAction.Call, RoomAction.Video).inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    // D12 (operator 2026-12-22): while the call state is read, the slots stand for what Rust says a tap will do in the room's call
    @Test
    fun `with a call in the room, the slots reserved are Join with somebody to join, and Call and Video otherwise`() = runTest {
        val bob = UserId("@bob:spiral.md")
        val assistant = UserId("@assistant-me:spiral.md")
        for ((inCall, rings, reserved) in listOf(
            Triple(listOf(assistant), true, listOf(RoomAction.CallWaiting, RoomAction.VideoWaiting)),
            Triple(listOf(assistant, bob), false, listOf(RoomAction.JoinWaiting)),
        )) {
            val room = aPersonChat(canCall = true, inCall = inCall)
            val rules = FakeSpiralCallRules(startRingsLambda = { isAnswer, participants, ownUserId ->
                assertThat(Triple(isAnswer, participants, ownUserId)).isEqualTo(Triple(false, inCall, A_SESSION_ID))
                rings
            })
            createPresenter(room, callState = mutableStateOf(RoomCallState.Unavailable), callRules = rules)
                .testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
                    assertThat(awaitItem().actions.take(reserved.size)).isEqualTo(reserved)
                    cancelAndIgnoreRemainingEvents()
                }
        }
    }

    // The parity batch's review: the call's state says Join for the call this device is in, whoever else is in it
    @Test
    fun `in one's own call with one's assistant, the slot reserved is Join, which stays when the call state is read`() = runTest {
        val callState = mutableStateOf<RoomCallState>(RoomCallState.Unavailable)
        for (held in listOf(false, true)) {
            callState.value = RoomCallState.Unavailable
            val room = aPersonChat(canCall = true, inCall = listOf(A_SESSION_ID, UserId("@assistant-me:spiral.md")))
            val call = if (held) CurrentCall.RoomCall(RoomId("!another:spiral.md"), heldRoomId = room.roomId) else CurrentCall.RoomCall(room.roomId)
            createPresenter(
                room,
                callState = callState,
                callRules = FakeSpiralCallRules(startRingsLambda = { _, _, _ -> true }),
                currentCall = call,
            ).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
                assertThat(awaitItem().actions.first()).isEqualTo(RoomAction.JoinWaiting)
                callState.value = RoomCallState.OnGoing(canJoinCall = true, isAudioCall = true, isUserInTheCall = true, isUserLocallyInTheCall = true)
                runCurrent()
                val actions = expectMostRecentItem().actions
                assertThat(actions.first()).isEqualTo(RoomAction.Join)
                assertThat(actions).containsNoneOf(RoomAction.Call, RoomAction.Video)
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    @Test
    fun `without the right to call, the reserved call slots go once the rights are read`() = runTest {
        val callState = mutableStateOf<RoomCallState>(aStandByCallState(canStartCall = false, isDM = true))
        createPresenter(aPersonChat(canCall = false), callState = callState).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            assertThat(awaitItem().actions.take(2)).containsExactly(RoomAction.CallWaiting, RoomAction.VideoWaiting).inOrder()
            runCurrent()
            assertThat(expectMostRecentItem().actions).containsNoneOf(RoomAction.CallWaiting, RoomAction.VideoWaiting, RoomAction.Call, RoomAction.Video)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a direct chat the other side has left offers no call, whatever the right says`() = runTest {
        val callState = mutableStateOf<RoomCallState>(aStandByCallState(canStartCall = false, isDM = true))
        createPresenter(aPersonChat(canCall = true, joined = 1), callState = callState).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            runCurrent()
            assertThat(expectMostRecentItem().actions).containsNoneOf(RoomAction.CallWaiting, RoomAction.VideoWaiting, RoomAction.Call, RoomAction.Video)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // Hardening 5: only the call presenter's read of the right failed (a failed read is no right there, and nothing reads it again until
    // the power levels change), while the page's own read has the right
    @Test
    fun `when only the call presenter's read failed, the reserved slots become Call and Video in their places after the wait`() = runTest {
        val callState = mutableStateOf<RoomCallState>(aStandByCallState(canStartCall = false, isDM = true))
        createPresenter(aPersonChat(canCall = true), callState = callState).testWithLifecycleOwner(lifecycleOwner = lifecycleOwner) {
            runCurrent()
            val waiting = expectMostRecentItem().actions
            assertThat(waiting.take(2)).containsExactly(RoomAction.CallWaiting, RoomAction.VideoWaiting).inOrder()
            advanceTimeBy(SpiralRoomDetailsPresenter.CALL_STATE_WAIT - 1.milliseconds)
            // Other slots may settle meanwhile (the sound slot's read); the call slots keep waiting
            val beforeWait = try {
                expectMostRecentItem().actions
            } catch (_: AssertionError) {
                waiting
            }
            assertThat(beforeWait.take(2)).containsExactly(RoomAction.CallWaiting, RoomAction.VideoWaiting).inOrder()
            advanceTimeBy(2.milliseconds)
            val settled = expectMostRecentItem().actions
            assertThat(settled.take(2)).containsExactly(RoomAction.Call, RoomAction.Video).inOrder()
            // The same slots: nothing in the row moves
            assertThat(settled.drop(2)).isEqualTo(beforeWait.drop(2))
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun aPersonChat(canCall: Boolean, joined: Long = 2, inCall: List<UserId> = emptyList()): JoinedRoom {
        val me = aRoomMember(A_SESSION_ID)
        val bob = aRoomMember(UserId("@bob:spiral.md"))
        return aJoinedRoom(
            getUpdatedMemberResult = { Result.success(if (it == A_SESSION_ID) me else bob) },
            roomPermissions = FakeRoomPermissions(canSendState = { canCall && it == StateEventType.CallMember }),
            // Read by the member's details a moment after the page opens
            userDisplayNameResult = { Result.success(null) },
            userAvatarUrlResult = { Result.success(null) },
        ).apply {
            givenRoomMembersState(RoomMembersState.Ready(persistentListOf(me, bob)))
            givenRoomInfo(
                aRoomInfo(
                    isEncrypted = true,
                    isDm = true,
                    joinedMembersCount = joined,
                    hasRoomCall = inCall.isNotEmpty(),
                    activeRoomCallParticipants = inCall,
                )
            )
        }
    }

    private fun anAgentChat(): JoinedRoom {
        val me = aRoomMember(A_SESSION_ID)
        val agent = aRoomMember(assistant)
        return aJoinedRoom(getUpdatedMemberResult = { Result.success(if (it == A_SESSION_ID) me else agent) }).apply {
            givenRoomMembersState(RoomMembersState.Ready(persistentListOf(me, agent)))
            givenRoomInfo(aRoomInfo(isEncrypted = true, isDm = true))
        }
    }

    private fun TestScope.createPresenter(
        room: JoinedRoom,
        agentsStore: FakeAgentsStore = FakeAgentsStore(),
        appPreferences: InMemoryAppPreferencesStore = InMemoryAppPreferencesStore(),
        isDebuggable: Boolean = true,
        callState: MutableState<RoomCallState> = mutableStateOf(aStandByCallState()),
        peoplePresence: FakePeoplePresence = FakePeoplePresence(),
        accountKind: (String) -> SpiralAccountKind = accountKinds(),
        callRules: FakeSpiralCallRules = FakeSpiralCallRules(),
        currentCall: CurrentCall = CurrentCall.None,
    ) = run {
        val client = FakeMatrixClient(canReportRoomLambda = { true }, spiral = FakeSpiralClient(accountKindResult = accountKind))
        val upstream = object : RoomDetailsPresenter.Factory {
            override fun create(navigator: RoomDetailsNavigator) = RoomDetailsPresenter(
                navigator = navigator,
                client = client,
                room = room,
                notificationSettingsService = client.notificationSettingsService,
                roomMembersDetailsPresenterFactory = object : RoomMemberDetailsPresenter.Factory {
                    override fun create(roomMemberId: UserId) = RoomMemberDetailsPresenter(
                        roomMemberId = roomMemberId,
                        room = room,
                        userProfilePresenterFactory = { Presenter { aUserProfileState() } },
                        encryptionService = FakeEncryptionService(getUserIdentityResult = { Result.success(null) }),
                        clipboardHelper = FakeClipboardHelper(),
                    )
                },
                leaveRoomPresenter = { aLeaveRoomState() },
                roomCallStatePresenter = { callState.value },
                dispatchers = testCoroutineDispatchers(),
                analyticsService = FakeAnalyticsService(),
                clipboardHelper = FakeClipboardHelper(),
                toastHelper = FakeToastHelper(),
                appPreferencesStore = appPreferences,
                notificationCleaner = FakeNotificationCleaner(),
                sessionPreferencesStore = InMemorySessionPreferencesStore(),
                agentsStore = agentsStore,
            )
        }
        SpiralRoomDetailsPresenter(
            navigator = FakeRoomDetailsNavigator(),
            upstream = upstream,
            client = client,
            room = room,
            agentsStore = agentsStore,
            buildMeta = aBuildMeta(isDebuggable = isDebuggable),
            peoplePresence = peoplePresence,
            callRules = callRules,
            currentCallService = FakeCurrentCallService(MutableStateFlow(currentCall)),
        )
    }
}
