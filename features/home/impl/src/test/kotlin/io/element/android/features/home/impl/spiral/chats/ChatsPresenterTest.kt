/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.cash.turbine.Event
import app.cash.turbine.ReceiveTurbine
import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.api.CurrentCall
import io.element.android.features.call.api.CurrentCallService
import io.element.android.features.call.test.FakeCurrentCallService
import io.element.android.features.home.impl.R
import io.element.android.features.home.impl.filters.RoomListFilter
import io.element.android.features.home.impl.filters.aRoomListFiltersState
import io.element.android.features.home.impl.filters.selection.FilterSelectionState
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.features.home.impl.model.anInviteSender
import io.element.android.features.home.impl.roomlist.RoomListContentState
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.features.home.impl.roomlist.RoomListState
import io.element.android.features.home.impl.roomlist.SecurityBannerState
import io.element.android.features.home.impl.roomlist.aContextMenuShown
import io.element.android.features.home.impl.roomlist.aRoomListState
import io.element.android.features.home.impl.roomlist.aRoomsContentState
import io.element.android.features.home.impl.roomlist.aSkeletonContentState
import io.element.android.features.home.impl.roomlist.anEmptyContentState
import io.element.android.features.home.impl.search.aGlobalSearchState
import io.element.android.features.invite.api.acceptdecline.AcceptDeclineInviteEvent
import io.element.android.features.invite.api.acceptdecline.anAcceptDeclineInviteState
import io.element.android.features.networkmonitor.api.NetworkStatus
import io.element.android.features.networkmonitor.test.FakeNetworkMonitor
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.AssistantInviteCandidate
import io.element.android.libraries.agents.api.AssistantInviteWatch
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.api.rules.AssistantInvite
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.FakeAssistantInviteWatch
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.fullscreenintent.api.FullScreenIntentPermissionsEvent
import io.element.android.libraries.fullscreenintent.api.aFullScreenIntentPermissionsState
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.encryption.RecoveryState
import io.element.android.libraries.matrix.api.roomlist.RoomListService
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRules
import io.element.android.libraries.matrix.api.sync.SyncState
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.encryption.FakeEncryptionService
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallRules
import io.element.android.libraries.matrix.test.sync.FakeSyncService
import io.element.android.libraries.matrix.ui.spiral.PeoplePresence
import io.element.android.libraries.push.api.battery.BatteryOptimizationEvent
import io.element.android.libraries.push.api.battery.aBatteryOptimizationState
import io.element.android.libraries.spiralconnection.SyncConnection
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.test
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatsPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    @Test
    fun `present - a list from the cache shows no placeholder`() = runTest {
        val lists = MutableStateFlow(aRoomListState(contentState = aSkeletonContentState()))
        createChatsPresenter(lists).test {
            assertThat(awaitItem().content).isEqualTo(ChatsContentState.WaitingForCache)
            advanceTimeBy(299)
            expectNoEvents()
            lists.value = aRoomListState(contentState = aRoomsContentState())
            assertThat(awaitItem().content).isInstanceOf(ChatsContentState.Rooms::class.java)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - the placeholders wait, and the rows come after them`() = runTest {
        val lists = MutableStateFlow(aRoomListState(contentState = aSkeletonContentState()))
        createChatsPresenter(lists).test {
            val first = awaitItem()
            assertThat(first.content).isEqualTo(ChatsContentState.WaitingForCache)
            assertThat(first.showsFilters).isFalse()
            val second = awaitItem()
            assertThat(second.content).isEqualTo(ChatsContentState.Placeholders(10))
            assertThat(second.showsFilters).isFalse()
            lists.value = aRoomListState(contentState = aRoomsContentState())
            val rooms = awaitItem()
            assertThat(rooms.content).isInstanceOf(ChatsContentState.Rooms::class.java)
            assertThat(rooms.showsFilters).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - an account without rooms is empty at once, with its banner`() = runTest {
        val list = aRoomListState(contentState = anEmptyContentState(securityBannerState = SecurityBannerState.SetUpRecovery))
        createChatsPresenter(MutableStateFlow(list)).test {
            val state = awaitItem()
            assertThat(state.content).isEqualTo(ChatsContentState.Empty(ChatsBanner.SetUpRecovery))
            assertThat(state.showsFilters).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - an account with nothing but hidden rooms is empty after a while`() = runTest {
        val list = aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf()))
        createChatsPresenter(MutableStateFlow(list)).test {
            assertThat(awaitItem().content).isEqualTo(ChatsContentState.WaitingForCache)
            assertThat(awaitItem().content).isEqualTo(ChatsContentState.Placeholders(10))
            assertThat(awaitItem().content).isEqualTo(ChatsContentState.Empty(banner = null))
            assertThat(testScheduler.currentTime).isEqualTo(2_000)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - rooms that come late are not an empty list first`() = runTest {
        val lists = MutableStateFlow(aRoomListState(contentState = aSkeletonContentState()))
        createChatsPresenter(lists).test {
            awaitItem()
            // A slow first sync: the time before the list is there does not count
            advanceTimeBy(5_000)
            assertThat(awaitItem().content).isEqualTo(ChatsContentState.Placeholders(10))
            lists.value = aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf()))
            advanceTimeBy(1_900)
            lists.value = aRoomListState(contentState = aRoomsContentState())
            runCurrent()
            assertThat(cancelAndConsumeRemainingEvents().map { (it as Event.Item).value.content }.distinct())
                .containsExactly(
                    ChatsContentState.Placeholders(10),
                    (lists.value.contentState as RoomListContentState.Rooms).let {
                        ChatsContentState.Rooms(banner = null, rows = it.toRows(emptySet()) { room -> room.hasRoomCall })
                    },
                )
        }
    }

    @Test
    fun `present - nothing left by the filters says which, and keeps the filters`() = runTest {
        val list = aRoomListState(
            contentState = aRoomsContentState(summaries = persistentListOf()),
            filtersState = aRoomListFiltersState(listOf(FilterSelectionState(RoomListFilter.Favourites, isSelected = true))),
        )
        createChatsPresenter(MutableStateFlow(list)).test {
            val state = awaitItem()
            assertThat(state.content).isEqualTo(
                ChatsContentState.NoMatches(
                    title = R.string.screen_roomlist_filter_favourites_empty_state_title,
                    message = R.string.screen_roomlist_filter_favourites_empty_state_subtitle,
                )
            )
            assertThat(state.showsFilters).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - the last filter that goes leaves what was shown until the list answers`() = runTest {
        val noRooms = aRoomsContentState(summaries = persistentListOf())
        val lists = MutableStateFlow(
            aRoomListState(
                contentState = noRooms,
                filtersState = aRoomListFiltersState(listOf(FilterSelectionState(RoomListFilter.Favourites, isSelected = true))),
            )
        )
        createChatsPresenter(lists).test {
            val noMatches = awaitItem().content
            assertThat(noMatches).isInstanceOf(ChatsContentState.NoMatches::class.java)
            lists.value = aRoomListState(contentState = noRooms)
            val unanswered = awaitItem()
            assertThat(unanswered.content).isEqualTo(noMatches)
            assertThat(unanswered.showsFilters).isTrue()
            advanceTimeBy(1_900)
            lists.value = aRoomListState(contentState = aRoomsContentState())
            runCurrent()
            val states = cancelAndConsumeRemainingEvents().map { (it as Event.Item).value }
            assertThat(states.filter { !it.showsFilters }).isEmpty()
            assertThat(states.last().content).isInstanceOf(ChatsContentState.Rooms::class.java)
        }
    }

    @Test
    fun `present - the first room of an empty list comes without a blank`() = runTest {
        val lists = MutableStateFlow(aRoomListState(contentState = anEmptyContentState()))
        createChatsPresenter(lists).test {
            assertThat(awaitItem().content).isEqualTo(ChatsContentState.Empty(banner = null))
            // The server counts it before the list has it
            lists.value = aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf()))
            advanceTimeBy(1_000)
            lists.value = aRoomListState(contentState = aRoomsContentState())
            runCurrent()
            assertThat(cancelAndConsumeRemainingEvents().map { (it as Event.Item).value.content::class }.distinct())
                .containsExactly(ChatsContentState.Empty::class, ChatsContentState.Rooms::class)
                .inOrder()
        }
    }

    @Test
    fun `present - what is left when every room is hidden is empty after a while`() = runTest {
        val lists = MutableStateFlow(aRoomListState(contentState = aRoomsContentState()))
        createChatsPresenter(lists).test {
            assertThat(awaitItem().content).isInstanceOf(ChatsContentState.Rooms::class.java)
            lists.value = aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf()))
            advanceTimeBy(2_100)
            assertThat(expectMostRecentItem().content).isEqualTo(ChatsContentState.Empty(banner = null))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - the sheet keeps its row when a filter takes the room out`() = runTest {
        val assistant = aDm(0).copy(heroes = listOf(AvatarData(id = "@assistant-x:server", name = null, size = AvatarSize.RoomListItem)).toImmutableList())
        val menu = aContextMenuShown().copy(roomId = assistant.roomId)
        val lists = MutableStateFlow(aRoomListState(contextMenu = menu, contentState = aRoomsContentState(summaries = persistentListOf(assistant, aDm(1)))))
        createChatsPresenter(lists).test {
            assertThat(awaitItem().menuRow?.offersLeave).isFalse()
            lists.value = aRoomListState(contextMenu = menu, contentState = aRoomsContentState(summaries = persistentListOf(aDm(1))))
            runCurrent()
            val without = expectMostRecentItem()
            assertThat(without.rows().map { it.roomId }).containsExactly(aDm(1).roomId)
            assertThat(without.menuRow?.roomId).isEqualTo(assistant.roomId)
            assertThat(without.menuRow?.offersLeave).isFalse()
            // Another sheet is another row
            lists.value = aRoomListState(
                contextMenu = menu.copy(roomId = aDm(1).roomId),
                contentState = aRoomsContentState(summaries = persistentListOf(aDm(1))),
            )
            runCurrent()
            assertThat(expectMostRecentItem().menuRow?.roomId).isEqualTo(aDm(1).roomId)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - the sheet of a chat with a name of its own reads who is on its other side`() = runTest {
        listOf("@bob:server" to true, "@assistant-x:server" to false, null to false).forEach { (other, offersLeave) ->
            val named = aDm(0).copy(heroes = persistentListOf())
            val client = FakeMatrixClient().apply {
                givenGetRoomResult(named.roomId, FakeBaseRoom(getDirectRoomMemberResult = { other?.let { aRoomMember(userId = UserId(it)) } }))
            }
            val contentState = aRoomsContentState(summaries = persistentListOf(named))
            val menu = aContextMenuShown().copy(roomId = named.roomId)
            createChatsPresenter(
                peoplePresence = FakePeoplePresence(),
                client = client,
                roomListPresenter = { aRoomListState(contextMenu = menu, contentState = contentState) },
            ).test {
                // Closed until it is known
                assertThat(awaitItem().menuRow?.offersLeave).isFalse()
                advanceTimeBy(100)
                if (offersLeave) {
                    assertThat(awaitItem().menuRow?.offersLeave).isTrue()
                }
                assertThat(cancelAndConsumeRemainingEvents().map { (it as Event.Item).value.menuRow?.offersLeave }.filter { it != offersLeave }).isEmpty()
            }
        }
    }

    @Test
    fun `present - nobody is asked for while the list is not on the screen, and the dots stay`() = runTest {
        val presence = FakePeoplePresence()
        val rooms = aRoomsContentState(summaries = List(5) { aDm(it) }.toImmutableList())
        val lists = MutableStateFlow(aRoomListState(contentState = rooms))
        createChatsPresenter(lists, peoplePresence = presence).test {
            val state = awaitItem()
            presence.online.value = setOf(UserId("@user0:server"))
            state.eventSink(ChatsEvent.VisibleRowsChanged(0..1))
            advanceTimeBy(1_000)
            assertThat(expectMostRecentItem().rows().first().isOnline).isTrue()
            assertThat(presence.asked).hasSize(4)
            // The search covers it
            lists.value = aRoomListState(contentState = rooms, globalSearchState = aGlobalSearchState(isSearchActive = true))
            advanceTimeBy(1_000)
            assertThat(presence.asked).isEmpty()
            lists.value = aRoomListState(contentState = rooms)
            advanceTimeBy(1_000)
            assertThat(presence.asked).hasSize(4)
            state.eventSink(ChatsEvent.ListHidden)
            advanceTimeBy(1_000)
            assertThat(presence.asked).isEmpty()
            // The dots don't go and come
            state.eventSink(ChatsEvent.VisibleRowsChanged(0..1))
            advanceTimeBy(1_000)
            val states = cancelAndConsumeRemainingEvents().map { (it as Event.Item).value }
            assertThat(states).isNotEmpty()
            assertThat(states.filter { !it.rows().first().isOnline }).isEmpty()
        }
    }

    @Test
    fun `present - the rows have the unread, the seen invites and the online`() = runTest {
        val presence = FakePeoplePresence()
        val invite = aRoomListRoomSummary(id = "!invite:server", displayType = RoomSummaryDisplayType.INVITE)
        val list = aRoomListState(
            contentState = aRoomsContentState(
                summaries = persistentListOf(invite, aDm(1)),
                seenRoomInvites = setOf(invite.roomId),
            ),
        )
        createChatsPresenter(MutableStateFlow(list), peoplePresence = presence).test {
            val state = awaitItem()
            assertThat(state.rows().map { it.unread }).containsExactly(ChatRowUnread.None, ChatRowUnread.None).inOrder()
            assertThat(state.rows().map { it.isOnline }).containsExactly(false, false)
            state.eventSink(ChatsEvent.VisibleRowsChanged(0..1))
            presence.online.value = setOf(UserId("@user1:server"))
            advanceTimeBy(400)
            assertThat(expectMostRecentItem().rows().map { it.isOnline }).containsExactly(false, true).inOrder()
        }
    }

    @Test
    fun `present - only the people on the screen and on the next one are asked for, once it rests`() = runTest {
        val presence = FakePeoplePresence()
        val events = EventsRecorder<RoomListEvent>()
        val list = aRoomListState(
            contentState = aRoomsContentState(summaries = List(40) { aDm(it) }.toImmutableList()),
            eventSink = events,
        )
        createChatsPresenter(MutableStateFlow(list), peoplePresence = presence).test {
            val state = awaitItem()
            state.eventSink(ChatsEvent.VisibleRowsChanged(0..4))
            advanceTimeBy(200)
            state.eventSink(ChatsEvent.VisibleRowsChanged(10..14))
            advanceTimeBy(1_000)
            assertThat(presence.observed.last()).isEqualTo((10..19).map { UserId("@user$it:server") }.toSet())
            assertThat(presence.observed.filter { UserId("@user0:server") in it }).isEmpty()
            events.assertList(listOf(RoomListEvent.UpdateVisibleRange(0..4), RoomListEvent.UpdateVisibleRange(10..14)))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the people on the screen are the other sides of the chats with one`() {
        val rooms = listOf(
            aDm(0),
            aRoomListRoomSummary(id = "!group:server"),
            aRoomListRoomSummary(
                id = "!invite:server",
                isDm = true,
                displayType = RoomSummaryDisplayType.INVITE,
                inviteSender = anInviteSender(),
            ),
            aDm(3),
        )
        assertThat(peopleOnScreen(rooms, 0..0)).containsExactly(UserId("@user0:server"))
        assertThat(peopleOnScreen(rooms, 0..1)).containsExactly(UserId("@user0:server"), UserId("@user3:server"))
        assertThat(peopleOnScreen(rooms, 3..9)).containsExactly(UserId("@user3:server"))
        assertThat(peopleOnScreen(rooms, IntRange.EMPTY)).isEmpty()
        assertThat(peopleOnScreen(emptyList(), 0..9)).isEmpty()
    }

    @Test
    fun `present - the banners, the first that applies`() = runTest {
        val screen = aFullScreenIntentPermissionsState(shouldDisplay = true)
        val battery = aBatteryOptimizationState(shouldDisplayBanner = true)
        val recovery = SecurityBannerState.RecoveryKeyConfirmation
        val all = aRoomsContentState(
            securityBannerState = recovery,
            fullScreenIntentPermissionsState = screen,
            batteryOptimizationState = battery,
        )
        assertThat(all.toChatsBanner()).isEqualTo(ChatsBanner.ConfirmRecoveryKey)
        assertThat(all.copy(securityBannerState = SecurityBannerState.SetUpRecovery).toChatsBanner()).isEqualTo(ChatsBanner.SetUpRecovery)
        val withoutRecovery = all.copy(securityBannerState = SecurityBannerState.None)
        assertThat(withoutRecovery.toChatsBanner()).isEqualTo(ChatsBanner.FullScreenIntentPermission)
        val batteryOnly = withoutRecovery.copy(fullScreenIntentPermissionsState = aFullScreenIntentPermissionsState(shouldDisplay = false))
        assertThat(batteryOnly.toChatsBanner()).isEqualTo(ChatsBanner.BatteryOptimization)
        val none = batteryOnly.copy(
            batteryOptimizationState = aBatteryOptimizationState(shouldDisplayBanner = false),
            showNewNotificationSoundBanner = true,
            showSwipeAvatarBanner = true,
        )
        assertThat(none.toChatsBanner()).isNull()
    }

    @Test
    fun `present - the banners' buttons`() = runTest {
        val events = EventsRecorder<RoomListEvent>()
        val screenEvents = EventsRecorder<FullScreenIntentPermissionsEvent>()
        val batteryEvents = EventsRecorder<BatteryOptimizationEvent>()
        val list = aRoomListState(
            contentState = aRoomsContentState(
                fullScreenIntentPermissionsState = aFullScreenIntentPermissionsState(shouldDisplay = true, eventSink = screenEvents),
                batteryOptimizationState = aBatteryOptimizationState(shouldDisplayBanner = true, eventSink = batteryEvents),
            ),
            eventSink = events,
        )
        createChatsPresenter(MutableStateFlow(list)).test {
            val state = awaitItem()
            listOf(ChatsBanner.FullScreenIntentPermission, ChatsBanner.BatteryOptimization).forEach {
                state.eventSink(ChatsEvent.BannerPrimaryClick(it))
                state.eventSink(ChatsEvent.DismissBanner(it))
            }
            screenEvents.assertList(listOf(FullScreenIntentPermissionsEvent.OpenSettings, FullScreenIntentPermissionsEvent.Dismiss))
            batteryEvents.assertList(listOf(BatteryOptimizationEvent.RequestDisableOptimizations, BatteryOptimizationEvent.Dismiss))
            assertThat(state.isRecoveryBannerDismissed).isFalse()
            events.assertEmpty()
            state.eventSink(ChatsEvent.DismissBanner(ChatsBanner.SetUpRecovery))
            assertThat(awaitItem().isRecoveryBannerDismissed).isTrue()
            events.assertSingle(RoomListEvent.DismissBanner)
        }
    }

    @Test
    fun `present - the own assistant's invite goes on top, the rest keep the server's order`() = runTest {
        val watch = FakeAssistantInviteWatch()
        val invite = anAssistantInvite(2)
        val list = aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf(aDm(0), aDm(1), invite, aDm(3))))
        createChatsPresenter(MutableStateFlow(list), assistantInviteWatch = watch).test {
            val state = awaitItem()
            state.eventSink(ChatsEvent.VisibleRowsChanged(0..3))
            watch.givenState(invite.roomId, AssistantInvite.Own)
            val rows = latest(this).rows()
            assertThat(rows.map { it.roomId }).containsExactly(invite.roomId, aDm(0).roomId, aDm(1).roomId, aDm(3).roomId).inOrder()
            assertThat(rows.first().isOwnAssistantInvite).isTrue()
            assertThat(rows.first().offersDecline).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - whose an assistant's invite is is asked only while the list is on the screen, and no answer offers no Decline`() = runTest {
        val watch = FakeAssistantInviteWatch()
        val invite = anAssistantInvite(1)
        val person = aRoomListRoomSummary(id = "!person:server", displayType = RoomSummaryDisplayType.INVITE, isDirect = true, inviteSender = anInviteSender())
        val list = aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf(aDm(0), invite, person)))
        createChatsPresenter(MutableStateFlow(list), assistantInviteWatch = watch).test {
            val state = awaitItem()
            runCurrent()
            assertThat(watch.candidates).isEmpty()
            assertThat(state.rows().first { it.roomId == invite.roomId }.offersDecline).isFalse()
            assertThat(state.rows().first { it.roomId == person.roomId }.offersDecline).isTrue()
            state.eventSink(ChatsEvent.VisibleRowsChanged(0..2))
            runCurrent()
            assertThat(watch.candidates).containsExactly(AssistantInviteCandidate(invite.roomId, UserId("@assistant-olena:server")))
            // Not answered yet: still no Decline
            assertThat(expectMostRecentItem().rows().first { it.roomId == invite.roomId }.offersDecline).isFalse()
            watch.givenState(invite.roomId, AssistantInvite.None)
            assertThat(latest(this).rows().first { it.roomId == invite.roomId }.assistantInvite).isEqualTo(AssistantInvite.None)
            state.eventSink(ChatsEvent.ListHidden)
            runCurrent()
            assertThat(watch.candidates).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    // The card of the person's own assistant was seen to come 100–130 ms after the rows with «Remove animations» on (2026-12-12): the
    // cold start's logo and the launch's TTFD wait for it, so the rows never move under it
    @Test
    fun `present - the rows wait for whose an assistant's invite is, and are there with its card on top`() = runTest {
        val watch = FakeAssistantInviteWatch()
        val invite = anAssistantInvite(2)
        val list = aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf(aDm(0), aDm(1), invite)))
        createChatsPresenter(MutableStateFlow(list), assistantInviteWatch = watch).test {
            val first = awaitItem()
            assertThat(first.content).isInstanceOf(ChatsContentState.Rooms::class.java)
            assertThat(first.isAwaitingAssistantInvite).isTrue()
            first.eventSink(ChatsEvent.VisibleRowsChanged(0..2))
            runCurrent()
            assertThat(expectMostRecentItem().isAwaitingAssistantInvite).isTrue()
            watch.givenState(invite.roomId, AssistantInvite.Own)
            val answered = latest(this)
            assertThat(answered.isAwaitingAssistantInvite).isFalse()
            assertThat(answered.rows().first().isOwnAssistantInvite).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - a read that failed doesn't hold the rows, and is no answer`() = runTest {
        val watch = FakeAssistantInviteWatch()
        val invite = anAssistantInvite(1)
        val list = aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf(aDm(0), invite)))
        createChatsPresenter(MutableStateFlow(list), assistantInviteWatch = watch).test {
            awaitItem().eventSink(ChatsEvent.VisibleRowsChanged(0..1))
            watch.givenState(invite.roomId, AssistantInvite.Unconfirmed(isReading = false))
            val failed = latest(this)
            assertThat(failed.isAwaitingAssistantInvite).isFalse()
            // Not «not the own assistant's»: still no Decline
            assertThat(failed.rows().first { it.roomId == invite.roomId }.offersDecline).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - a read that doesn't answer holds the rows for a while only`() = runTest {
        val watch = FakeAssistantInviteWatch()
        val invite = anAssistantInvite(1)
        val lists = MutableStateFlow(aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf(aDm(0), invite))))
        createChatsPresenter(lists, assistantInviteWatch = watch).test {
            awaitItem().eventSink(ChatsEvent.VisibleRowsChanged(0..1))
            advanceTimeBy(assistantInviteWait.inWholeMilliseconds - 1)
            assertThat(expectMostRecentItem().isAwaitingAssistantInvite).isTrue()
            advanceTimeBy(2)
            assertThat(latest(this).isAwaitingAssistantInvite).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - once the first rows are there, an invite that comes later doesn't hold them`() = runTest {
        val watch = FakeAssistantInviteWatch()
        val invite = anAssistantInvite(1)
        val later = anAssistantInvite(2)
        val lists = MutableStateFlow(aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf(aDm(0), invite))))
        createChatsPresenter(lists, assistantInviteWatch = watch).test {
            awaitItem().eventSink(ChatsEvent.VisibleRowsChanged(0..1))
            watch.givenState(invite.roomId, AssistantInvite.Own)
            assertThat(latest(this).isAwaitingAssistantInvite).isFalse()
            // Read with the list on the screen, unanswered here
            lists.value = aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf(aDm(0), invite, later)))
            val withLater = latest(this)
            assertThat(withLater.rows().first { it.roomId == later.roomId }.assistantInvite).isEqualTo(AssistantInvite.Unconfirmed(isReading = true))
            assertThat(withLater.isAwaitingAssistantInvite).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    // The way back from a chat: the list leaves the composition and comes again (review, 2026-12-13)
    @Test
    fun `present - the own assistant's card stays on top while the list is away and when it comes back`() = runTest {
        val watch = FakeAssistantInviteWatch()
        val invite = anAssistantInvite(2)
        val other = anAssistantInvite(3)
        val list = aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf(aDm(0), aDm(1), invite, other)))
        createChatsPresenter(MutableStateFlow(list), assistantInviteWatch = watch).test {
            awaitItem().eventSink(ChatsEvent.VisibleRowsChanged(0..3))
            watch.givenState(invite.roomId, AssistantInvite.Own)
            watch.givenState(other.roomId, AssistantInvite.Unconfirmed(isReading = false))
            val shown = latest(this)
            assertThat(shown.rows().first().roomId).isEqualTo(invite.roomId)
            shown.eventSink(ChatsEvent.ListHidden)
            runCurrent()
            // Nothing is asked while the list is away, and what was known stays, a failed read too
            assertThat(watch.candidates).isEmpty()
            val away = states(this).ifEmpty { listOf(shown) }
            away.forEach { state ->
                assertThat(state.rows().first().isOwnAssistantInvite).isTrue()
                assertThat(state.rows().first { it.roomId == other.roomId }.assistantInvite).isEqualTo(AssistantInvite.Unconfirmed(isReading = false))
            }
            // Back: every state has the card on top, also before the watch has answered again
            away.last().eventSink(ChatsEvent.VisibleRowsChanged(0..3))
            runCurrent()
            val back = states(this)
            assertThat(back).isNotEmpty()
            back.forEach { assertThat(it.rows().first().isOwnAssistantInvite).isTrue() }
            cancelAndIgnoreRemainingEvents()
        }
    }

    // The empty answer to «nobody asked» while the list was away lands only after the list is back and asks again (a race of a frame)
    @Test
    fun `present - a late empty answer from while the list was away doesn't move the own assistant's card`() = runTest {
        val watch = HeldBackAssistantInviteWatch()
        val invite = anAssistantInvite(2)
        val candidate = AssistantInviteCandidate(invite.roomId, UserId("@assistant-olena:server"))
        val list = aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf(aDm(0), aDm(1), invite)))
        createChatsPresenter(MutableStateFlow(list), assistantInviteWatch = watch).test {
            awaitItem().eventSink(ChatsEvent.VisibleRowsChanged(0..2))
            runCurrent()
            watch.answer(invite.roomId to AssistantInvite.Own)
            val shown = latest(this)
            assertThat(shown.rows().first().isOwnAssistantInvite).isTrue()
            shown.eventSink(ChatsEvent.ListHidden)
            runCurrent()
            assertThat(watch.asked.last()).isEmpty()
            val away = states(this).lastOrNull() ?: shown
            away.eventSink(ChatsEvent.VisibleRowsChanged(0..2))
            runCurrent()
            assertThat(watch.asked.takeLast(2)).containsExactly(emptyList<AssistantInviteCandidate>(), listOf(candidate)).inOrder()
            // The answer to the empty ask, held back until now
            watch.answer()
            runCurrent()
            val back = states(this)
            assertThat(back).isNotEmpty()
            back.forEach { state ->
                assertThat(state.rows().map { it.roomId }).containsExactly(invite.roomId, aDm(0).roomId, aDm(1).roomId).inOrder()
                assertThat(state.rows().first().assistantInvite).isEqualTo(AssistantInvite.Own)
                assertThat(state.isAwaitingAssistantInvite).isFalse()
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - rows without an assistant's invite wait for nothing`() = runTest {
        val list = aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf(aDm(0), aDm(1))))
        createChatsPresenter(MutableStateFlow(list)).test {
            assertThat(awaitItem().isAwaitingAssistantInvite).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - a decline the invite doesn't offer goes to the dialog that says why, not to the sheet`() = runTest {
        val events = EventsRecorder<RoomListEvent>()
        val dialogEvents = EventsRecorder<AcceptDeclineInviteEvent>()
        val watch = FakeAssistantInviteWatch()
        val unconfirmed = anAssistantInvite(0)
        val undetermined = anAssistantInvite(1)
        val list = aRoomListState(
            contentState = aRoomsContentState(summaries = persistentListOf(unconfirmed, undetermined)),
            acceptDeclineInviteState = anAcceptDeclineInviteState(eventSink = dialogEvents),
            eventSink = events,
        )
        createChatsPresenter(MutableStateFlow(list), assistantInviteWatch = watch).test {
            awaitItem().eventSink(ChatsEvent.VisibleRowsChanged(0..1))
            watch.givenState(unconfirmed.roomId, AssistantInvite.Unconfirmed(isReading = false))
            watch.givenState(undetermined.roomId, AssistantInvite.Undetermined)
            val state = latest(this)
            state.roomListState.eventSink(RoomListEvent.ShowDeclineInviteMenu(unconfirmed))
            state.roomListState.eventSink(RoomListEvent.DeclineInvite(unconfirmed, blockUser = true))
            events.assertSingle(RoomListEvent.UpdateVisibleRange(0..1))
            // The dialog's presenter asks the guard, which refuses and says why
            val asked = AcceptDeclineInviteEvent.DeclineInvite(unconfirmed.toInviteData(), blockUser = false, shouldConfirm = true)
            dialogEvents.assertList(listOf(asked, asked))
            state.roomListState.eventSink(RoomListEvent.ShowDeclineInviteMenu(undetermined))
            state.roomListState.eventSink(RoomListEvent.DeclineInvite(undetermined, blockUser = false))
            events.assertList(
                listOf(
                    RoomListEvent.UpdateVisibleRange(0..1),
                    RoomListEvent.ShowDeclineInviteMenu(undetermined),
                    RoomListEvent.DeclineInvite(undetermined, blockUser = false),
                )
            )
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - the decline sheet warns of a maybe own assistant, and goes when the answer turns to own`() = runTest {
        val events = EventsRecorder<RoomListEvent>()
        val watch = FakeAssistantInviteWatch()
        val invite = anAssistantInvite(0)
        val list = aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf(invite)), eventSink = events)
        val lists = MutableStateFlow(list)
        createChatsPresenter(lists, assistantInviteWatch = watch).test {
            watch.givenState(invite.roomId, AssistantInvite.Undetermined)
            awaitItem().eventSink(ChatsEvent.VisibleRowsChanged(0..0))
            runCurrent()
            // Opened once Decline is allowed, behind the warning
            lists.value = list.copy(declineInviteMenu = RoomListState.DeclineInviteMenu.Shown(invite))
            runCurrent()
            assertThat(expectMostRecentItem().declineMenuWarns).isTrue()
            events.assertSingle(RoomListEvent.UpdateVisibleRange(0..0))
            watch.givenState(invite.roomId, AssistantInvite.Own)
            runCurrent()
            assertThat(expectMostRecentItem().declineMenuWarns).isFalse()
            events.assertList(listOf(RoomListEvent.UpdateVisibleRange(0..0), RoomListEvent.HideDeclineInviteMenu))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - an assistant's chat offers Leave only when it is known not to be the own assistant's`() = runTest {
        val assistant = UserId("@assistant-x:server")
        val chat = aDm(0).copy(heroes = listOf(AvatarData(id = assistant.value, name = null, size = AvatarSize.RoomListItem)).toImmutableList())
        val store = FakeAgentsStore()
        val lists = MutableStateFlow(aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf(chat))))
        createChatsPresenter(lists, agentsStore = store).test {
            assertThat(awaitItem().rows().single().offersLeave).isFalse()
            assertThat(store.shown).isEmpty()
            lists.value = aRoomListState(contextMenu = aContextMenuShown().copy(roomId = chat.roomId), contentState = lists.value.contentState)
            runCurrent()
            assertThat(store.shown).containsExactly(AgentsResource.Spaces)
            store.givenOwnership(assistant, AgentOwnership.Unknown(isReading = false))
            assertThat(latest(this).menuRow?.offersLeave).isFalse()
            store.givenOwnership(assistant, AgentOwnership.Own(anAgentCard(userId = assistant)))
            assertThat(latest(this).menuRow?.offersLeave).isFalse()
            store.givenOwnership(assistant, AgentOwnership.SomeoneElses)
            val someoneElses = latest(this)
            assertThat(someoneElses.menuRow?.offersLeave).isTrue()
            assertThat(someoneElses.rows().single().offersLeave).isTrue()
            lists.value = aRoomListState(contentState = lists.value.contentState)
            runCurrent()
            assertThat(store.shown).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - a direct invite whose sender isn't known offers no Decline`() = runTest {
        val invite = aRoomListRoomSummary(id = "!nobody:server", displayType = RoomSummaryDisplayType.INVITE, isDirect = true, inviteSender = null)
        val list = aRoomListState(contentState = aRoomsContentState(summaries = persistentListOf(invite)))
        createChatsPresenter(MutableStateFlow(list)).test {
            val row = awaitItem().rows().single()
            assertThat(row.assistantInvite).isEqualTo(AssistantInvite.Unconfirmed(isReading = false))
            assertThat(row.offersDecline).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - the sheet of a named chat without heroes reads its members before it offers Leave`() = runTest {
        val assistant = UserId("@assistant-x:server")
        val named = aRoomListRoomSummary(id = "!named:server", isDirect = false, isDm = false, heroes = emptyList(), activeMembersCount = 2)
        val client = FakeMatrixClient().apply {
            givenGetRoomResult(
                named.roomId,
                FakeBaseRoom(getMembersResult = { Result.success(listOf(aRoomMember(userId = A_SESSION_ID), aRoomMember(userId = assistant))) }),
            )
        }
        val store = FakeAgentsStore()
        createChatsPresenter(
            client = client,
            agentsStore = store,
            roomListPresenter = {
                aRoomListState(
                    contextMenu = aContextMenuShown().copy(roomId = named.roomId),
                    contentState = aRoomsContentState(summaries = persistentListOf(named)),
                )
            },
        ).test {
            // Not known yet: no Leave
            assertThat(awaitItem().menuRow?.offersLeave).isFalse()
            store.givenOwnership(assistant, AgentOwnership.Own(anAgentCard(userId = assistant)))
            assertThat(latest(this).menuRow?.offersLeave).isFalse()
            store.givenOwnership(assistant, AgentOwnership.SomeoneElses)
            assertThat(latest(this).menuRow?.offersLeave).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    // The recovery card while the server can't be reached: Element's list says no card whenever sync isn't running (2026-12-13)
    @Test
    fun `present - the recovery card stays while sync waits, in either order of the two answers`() = runTest {
        val encryption = FakeEncryptionService().apply { recoveryStateStateFlow.value = RecoveryState.DISABLED }
        val lists = MutableStateFlow(aRecoveryList(SecurityBannerState.SetUpRecovery))
        createChatsPresenter(lists, encryption = encryption).test {
            assertThat(awaitItem().banner()).isEqualTo(ChatsBanner.SetUpRecovery)
            // Sync stops: Element's list may answer before the recovery state does
            lists.value = aRecoveryList(SecurityBannerState.None)
            runCurrent()
            encryption.recoveryStateStateFlow.value = RecoveryState.WAITING_FOR_SYNC
            runCurrent()
            assertThat(states(this).map { it.banner() }.filter { it != ChatsBanner.SetUpRecovery }).isEmpty()
            // Sync is back, still without a key: the recovery state may answer before Element's list does
            encryption.recoveryStateStateFlow.value = RecoveryState.DISABLED
            runCurrent()
            lists.value = aRecoveryList(SecurityBannerState.SetUpRecovery)
            runCurrent()
            val back = states(this).map { it.banner() }
            assertThat(back).isNotEmpty()
            assertThat(back.filter { it != ChatsBanner.SetUpRecovery }).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - the recovery card that the chats keep goes once the state after the sync says none`() = runTest {
        val encryption = FakeEncryptionService().apply { recoveryStateStateFlow.value = RecoveryState.INCOMPLETE }
        val lists = MutableStateFlow(aRecoveryList(SecurityBannerState.RecoveryKeyConfirmation))
        createChatsPresenter(lists, encryption = encryption).test {
            var state = awaitItem()
            assertThat(state.banner()).isEqualTo(ChatsBanner.ConfirmRecoveryKey)
            encryption.recoveryStateStateFlow.value = RecoveryState.WAITING_FOR_SYNC
            lists.value = aRecoveryList(SecurityBannerState.None)
            state = current(this, state)
            assertThat(state.banner()).isEqualTo(ChatsBanner.ConfirmRecoveryKey)
            // The key was confirmed on another device while this one was offline: the card goes, and the next banner is there
            encryption.recoveryStateStateFlow.value = RecoveryState.ENABLED
            state = current(this, state)
            assertThat(state.banner()).isEqualTo(ChatsBanner.FullScreenIntentPermission)
            // And it stays gone through the next outage
            encryption.recoveryStateStateFlow.value = RecoveryState.WAITING_FOR_SYNC
            state = current(this, state)
            assertThat(state.banner()).isEqualTo(ChatsBanner.FullScreenIntentPermission)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // The key given at sign-in still fetched the backup's when Chats came, and was asked for again (the staging walk, 2026-12-24)
    @Test
    fun `present - no recovery card, nor another in its place, while a given key does its work, and it is back when that fails`() = runTest {
        for (isShownBefore in listOf(true, false)) {
            val encryption = FakeEncryptionService().apply {
                recoveryStateStateFlow.value = RecoveryState.INCOMPLETE
                isRecovering.value = !isShownBefore
            }
            createChatsPresenter(MutableStateFlow(aRecoveryList(SecurityBannerState.RecoveryKeyConfirmation)), encryption = encryption).test {
                var state = awaitItem()
                assertThat(state.banner()).isEqualTo(ChatsBanner.ConfirmRecoveryKey.takeIf { isShownBefore })
                encryption.isRecovering.value = true
                state = current(this, state)
                assertThat(state.banner()).isNull()
                encryption.isRecovering.value = false
                state = current(this, state)
                assertThat(state.banner()).isEqualTo(ChatsBanner.ConfirmRecoveryKey)
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    @Test
    fun `present - a recovery card set up while the list shows no card isn't brought back by the next outage`() = runTest {
        val noMatches = aRoomListState(
            contentState = aRoomsContentState(summaries = persistentListOf()),
            filtersState = aRoomListFiltersState(listOf(FilterSelectionState(RoomListFilter.Favourites, isSelected = true))),
        )
        val cases = listOf(noMatches, aRoomListState(contentState = aSkeletonContentState())).flatMap { cardless ->
            listOf(RecoveryState.ENABLED, RecoveryState.UNKNOWN).map { none -> cardless to none }
        }
        cases.forEach { (cardless, none) ->
            val encryption = FakeEncryptionService().apply { recoveryStateStateFlow.value = RecoveryState.DISABLED }
            val lists = MutableStateFlow(aRecoveryList(SecurityBannerState.SetUpRecovery))
            createChatsPresenter(lists, encryption = encryption).test {
                var state = awaitItem()
                assertThat(state.banner()).isEqualTo(ChatsBanner.SetUpRecovery)
                // Recovery is set up on another device, or its state is lost, while the list has no place for a card
                lists.value = cardless
                encryption.recoveryStateStateFlow.value = none
                runCurrent()
                // Then the server can't be reached, and the list is back
                encryption.recoveryStateStateFlow.value = RecoveryState.WAITING_FOR_SYNC
                lists.value = aRecoveryList(SecurityBannerState.None)
                state = current(this, state)
                assertThat(state.banner()).isEqualTo(ChatsBanner.FullScreenIntentPermission)
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    @Test
    fun `present - a recovery state that isn't known hides the kept card`() = runTest {
        val encryption = FakeEncryptionService().apply { recoveryStateStateFlow.value = RecoveryState.DISABLED }
        val lists = MutableStateFlow(aRecoveryList(SecurityBannerState.SetUpRecovery))
        createChatsPresenter(lists, encryption = encryption).test {
            var state = awaitItem()
            assertThat(state.banner()).isEqualTo(ChatsBanner.SetUpRecovery)
            encryption.recoveryStateStateFlow.value = RecoveryState.UNKNOWN
            lists.value = aRecoveryList(SecurityBannerState.None)
            state = current(this, state)
            assertThat(state.banner()).isEqualTo(ChatsBanner.FullScreenIntentPermission)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - a dismissed recovery card isn't brought back by the kept one`() = runTest {
        val encryption = FakeEncryptionService().apply { recoveryStateStateFlow.value = RecoveryState.DISABLED }
        val lists = MutableStateFlow(aRecoveryList(SecurityBannerState.SetUpRecovery))
        createChatsPresenter(lists, encryption = encryption).test {
            var state = awaitItem()
            assertThat(state.banner()).isEqualTo(ChatsBanner.SetUpRecovery)
            // Offline, the person closes it
            encryption.recoveryStateStateFlow.value = RecoveryState.WAITING_FOR_SYNC
            lists.value = aRecoveryList(SecurityBannerState.None)
            state = current(this, state)
            assertThat(state.banner()).isEqualTo(ChatsBanner.SetUpRecovery)
            state.eventSink(ChatsEvent.DismissBanner(ChatsBanner.SetUpRecovery))
            state = current(this, state)
            assertThat(state.banner()).isEqualTo(ChatsBanner.FullScreenIntentPermission)
            // Back online, still without a key: Element's list keeps its dismissal too
            encryption.recoveryStateStateFlow.value = RecoveryState.DISABLED
            state = current(this, state)
            assertThat(state.banner()).isEqualTo(ChatsBanner.FullScreenIntentPermission)
            encryption.recoveryStateStateFlow.value = RecoveryState.WAITING_FOR_SYNC
            state = current(this, state)
            assertThat(state.banner()).isEqualTo(ChatsBanner.FullScreenIntentPermission)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - a cold start while sync waits shows no recovery card until the state is known`() = runTest {
        val encryption = FakeEncryptionService().apply { recoveryStateStateFlow.value = RecoveryState.WAITING_FOR_SYNC }
        val lists = MutableStateFlow(aRecoveryList(SecurityBannerState.None, fullScreenIntent = false))
        createChatsPresenter(lists, encryption = encryption).test {
            var state = awaitItem()
            assertThat(state.banner()).isNull()
            advanceTimeBy(5_000)
            state = current(this, state)
            assertThat(state.banner()).isNull()
            encryption.recoveryStateStateFlow.value = RecoveryState.DISABLED
            lists.value = aRecoveryList(SecurityBannerState.SetUpRecovery, fullScreenIntent = false)
            state = current(this, state)
            assertThat(state.banner()).isEqualTo(ChatsBanner.SetUpRecovery)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - an empty account keeps its recovery card while sync waits`() = runTest {
        val encryption = FakeEncryptionService().apply { recoveryStateStateFlow.value = RecoveryState.DISABLED }
        val lists = MutableStateFlow(aRoomListState(contentState = anEmptyContentState(securityBannerState = SecurityBannerState.SetUpRecovery)))
        createChatsPresenter(lists, encryption = encryption).test {
            var state = awaitItem()
            assertThat(state.content).isEqualTo(ChatsContentState.Empty(ChatsBanner.SetUpRecovery))
            encryption.recoveryStateStateFlow.value = RecoveryState.WAITING_FOR_SYNC
            lists.value = aRoomListState(contentState = anEmptyContentState(securityBannerState = SecurityBannerState.None))
            state = current(this, state)
            assertThat(state.content).isEqualTo(ChatsContentState.Empty(ChatsBanner.SetUpRecovery))
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** A list with rooms, and the full screen intent's banner under the recovery card when [fullScreenIntent]. */
    private fun aRecoveryList(security: SecurityBannerState, fullScreenIntent: Boolean = true) = aRoomListState(
        contentState = aRoomsContentState(
            securityBannerState = security,
            fullScreenIntentPermissionsState = aFullScreenIntentPermissionsState(shouldDisplay = fullScreenIntent),
        ),
    )

    /** The latest state, [last] when nothing was emitted since. */
    private fun TestScope.current(turbine: ReceiveTurbine<ChatsState>, last: ChatsState): ChatsState {
        runCurrent()
        return states(turbine).lastOrNull() ?: last
    }

    private fun ChatsState.banner(): ChatsBanner? = when (val content = content) {
        is ChatsContentState.Rooms -> content.banner
        is ChatsContentState.Empty -> content.banner
        else -> null
    }

    /** Every state emitted since the last look. */
    private fun states(turbine: ReceiveTurbine<ChatsState>): List<ChatsState> =
        generateSequence { turbine.asChannel().tryReceive().getOrNull() }.toList()

    private fun TestScope.latest(turbine: ReceiveTurbine<ChatsState>): ChatsState {
        runCurrent()
        return turbine.expectMostRecentItem()
    }

    private fun anAssistantInvite(index: Int) = aRoomListRoomSummary(
        id = "!assistant$index:server",
        displayType = RoomSummaryDisplayType.INVITE,
        isDirect = true,
        isDm = true,
        inviteSender = anInviteSender(userId = UserId("@assistant-olena:server")),
    )

    private fun ChatsState.rows() = (content as ChatsContentState.Rooms).rows

    private fun aDm(index: Int): RoomListRoomSummary = aRoomListRoomSummary(
        id = "!room$index:server",
        isDirect = true,
        isDm = true,
        heroes = listOf(AvatarData(id = "@user$index:server", name = null, size = AvatarSize.RoomListItem)),
    )

    // The chats' title says «Connecting…» from the same source as the room header (operator, 2026-12-12)
    @Test
    fun `present - the title isn't connecting by default, and is from the first state when opened offline`() = runTest {
        createChatsPresenter(MutableStateFlow(aRoomListState())).test {
            assertThat(awaitItem().isConnecting).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
        val network = FakeNetworkMonitor(NetworkStatus.Disconnected)
        val offline = SyncConnection(FakeSyncService(SyncState.Running), FakeRoomListService(), network)
        createChatsPresenter(MutableStateFlow(aRoomListState()), syncConnection = offline).test {
            assertThat(awaitItem().isConnecting).isTrue()
            network.connectivity.value = NetworkStatus.Connected
            runCurrent()
            assertThat(expectMostRecentItem().isConnecting).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - the title says connecting after a second without a network, and the sync indicator at once`() = runTest {
        val network = FakeNetworkMonitor()
        val roomListService = FakeRoomListService()
        val connection = SyncConnection(FakeSyncService(SyncState.Running), roomListService, network)
        createChatsPresenter(MutableStateFlow(aRoomListState()), syncConnection = connection).test {
            var isConnecting = awaitItem().isConnecting
            assertThat(isConnecting).isFalse()
            network.connectivity.value = NetworkStatus.Disconnected
            advanceTimeBy(999)
            runCurrent()
            isConnecting = latestIsConnecting(isConnecting)
            assertThat(isConnecting).isFalse()
            advanceTimeBy(1)
            runCurrent()
            isConnecting = latestIsConnecting(isConnecting)
            assertThat(isConnecting).isTrue()
            network.connectivity.value = NetworkStatus.Connected
            runCurrent()
            isConnecting = latestIsConnecting(isConnecting)
            assertThat(isConnecting).isFalse()
            roomListService.postSyncIndicator(RoomListService.SyncIndicator.Show)
            runCurrent()
            assertThat(latestIsConnecting(isConnecting)).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - a recomposition during the grace doesn't show connecting early`() = runTest {
        val network = FakeNetworkMonitor()
        val lists = MutableStateFlow(aRoomListState())
        val connection = SyncConnection(FakeSyncService(SyncState.Running), FakeRoomListService(), network)
        createChatsPresenter(lists, syncConnection = connection).test {
            var isConnecting = awaitItem().isConnecting
            network.connectivity.value = NetworkStatus.Disconnected
            advanceTimeBy(500)
            runCurrent()
            // Anything that recomposes the presenter, here the list: a stream started anew would begin at «offline» without its grace
            lists.value = aRoomListState(contentState = aRoomsContentState())
            runCurrent()
            advanceTimeBy(499)
            runCurrent()
            isConnecting = latestIsConnecting(isConnecting)
            assertThat(isConnecting).isFalse()
            advanceTimeBy(1)
            runCurrent()
            assertThat(latestIsConnecting(isConnecting)).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** The title's state after what was emitted so far, [last] when nothing was. */
    private fun ReceiveTurbine<ChatsState>.latestIsConnecting(last: Boolean): Boolean {
        var isConnecting = last
        while (true) {
            isConnecting = asChannel().tryReceive().getOrNull()?.isConnecting ?: return isConnecting
        }
    }

    /** An assistant that stays after everybody hung up is no call to join: its chat says none, unless this device is in it. */
    @Test
    fun `present - a chat's call badge goes by the rule its call button goes by, and follows who is in the call and whether I am`() = runTest {
        val people = listOf(A_USER_ID_2, UserId("@assistant-a:server.org"))
        fun list(members: List<UserId>) = aRoomListState(
            contentState = aRoomsContentState(
                summaries = persistentListOf(
                    aRoomListRoomSummary(id = "!call:server", hasRoomCall = true, callMembers = members),
                    aRoomListRoomSummary(id = "!quiet:server"),
                ),
            ),
        )
        val lists = MutableStateFlow(list(people))
        val currentCall = MutableStateFlow<CurrentCall>(CurrentCall.None)
        val asked = mutableListOf<Triple<Boolean, List<UserId>?, UserId>>()
        createChatsPresenter(
            client = FakeMatrixClient(sessionId = A_SESSION_ID),
            callRules = FakeSpiralCallRules(startRingsLambda = { isAnswer, participants, ownUserId ->
                asked += Triple(isAnswer, participants, ownUserId)
                participants?.contains(A_USER_ID_2) != true
            }),
            currentCallService = FakeCurrentCallService(currentCall),
            roomListPresenter = {
                val state by lists.collectAsState()
                state
            },
        ).test {
            suspend fun awaitBadges(vararg wanted: Boolean) {
                do {
                    val rows = (awaitItem().content as? ChatsContentState.Rooms)?.rows
                } while (rows?.map { it.showsCallBadge } != wanted.toList())
            }
            awaitBadges(true, false)
            // Only the room with a call is asked about, with its members as they are
            assertThat(asked.distinct()).containsExactly(Triple(false, people, A_SESSION_ID))
            lists.value = list(people.drop(1))
            awaitBadges(false, false)
            currentCall.value = CurrentCall.RoomCall(RoomId("!other:server"), heldRoomId = RoomId("!call:server"))
            awaitBadges(true, false)
            currentCall.value = CurrentCall.None
            awaitBadges(false, false)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun createChatsPresenter(
        lists: MutableStateFlow<RoomListState>,
        peoplePresence: PeoplePresence = FakePeoplePresence(),
        agentsStore: AgentsStore = FakeAgentsStore(),
        assistantInviteWatch: AssistantInviteWatch = FakeAssistantInviteWatch(),
        syncConnection: SyncConnection = aSyncConnection(),
        encryption: FakeEncryptionService = FakeEncryptionService(),
    ) = createChatsPresenter(
        peoplePresence = peoplePresence,
        client = FakeMatrixClient(encryptionService = encryption),
        agentsStore = agentsStore,
        assistantInviteWatch = assistantInviteWatch,
        syncConnection = syncConnection,
        roomListPresenter = {
            val state by lists.collectAsState()
            state
        },
    )
}

internal fun createChatsPresenter(
    peoplePresence: PeoplePresence = FakePeoplePresence(),
    client: MatrixClient = FakeMatrixClient(),
    agentsStore: AgentsStore = FakeAgentsStore(),
    assistantInviteWatch: AssistantInviteWatch = FakeAssistantInviteWatch(),
    syncConnection: SyncConnection = aSyncConnection(),
    callRules: SpiralCallRules = FakeSpiralCallRules(),
    currentCallService: CurrentCallService = FakeCurrentCallService(),
    roomListPresenter: Presenter<RoomListState>,
) = ChatsPresenter(
    roomListPresenter = roomListPresenter,
    peoplePresence = peoplePresence,
    client = client,
    agentsStore = agentsStore,
    assistantInviteWatch = assistantInviteWatch,
    syncConnection = syncConnection,
    callRules = callRules,
    currentCallService = currentCallService,
)

/** Sync live and a network: not connecting. */
internal fun aSyncConnection() = SyncConnection(FakeSyncService(SyncState.Running), FakeRoomListService(), FakeNetworkMonitor())

/** Answers only when the test says, in the order it says: an answer can land after the candidates it was for have changed. */
private class HeldBackAssistantInviteWatch : AssistantInviteWatch {
    private val _asked = mutableListOf<List<AssistantInviteCandidate>>()

    /** Each list of candidates it was asked about, in order. */
    val asked: List<List<AssistantInviteCandidate>> get() = _asked
    private val answers = Channel<ImmutableMap<RoomId, AssistantInvite>>(Channel.UNLIMITED)

    fun answer(vararg states: Pair<RoomId, AssistantInvite>) {
        answers.trySend(states.toMap().toImmutableMap())
    }

    override fun states(candidates: Flow<List<AssistantInviteCandidate>>): Flow<ImmutableMap<RoomId, AssistantInvite>> = channelFlow {
        launch { candidates.collect { _asked += it } }
        for (answer in answers) send(answer)
    }
}
