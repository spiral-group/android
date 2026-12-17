/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.roomdetails.impl.members

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomdetails.impl.spiral.FakePeoplePresence
import io.element.android.features.roomdetails.impl.spiral.anOnlinePresence
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.encryption.FakeEncryptionService
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.powerlevels.FakeRoomPermissions
import io.element.android.libraries.spiralrules.presence.Presence
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.test
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import io.element.android.libraries.matrix.test.room.aRoomMember as aMatrixRoomMember

/**
 * W10 § 7.2 (432), § 7.5: each joined member's row says their presence where it would say their handle; an invited or a banned member
 * keeps the handle; the rows on the screen are asked for as list rows are, once the scrolling settles, and only while the list is on the
 * screen.
 */
class SpiralMemberListPresenceTest : RobolectricTest() {
    private val alice = UserId("@alice:spiral.md")
    private val bob = UserId("@bob:spiral.md")
    private val mallory = UserId("@mallory:spiral.md")
    private val victor = UserId("@victor:spiral.md")

    private val navigator = object : RoomMemberListNavigator {
        override fun exitRoomMemberList() = Unit
        override fun openRoomMemberDetails(roomMemberId: UserId) = Unit
        override fun openInviteMembers() = Unit
    }

    @Test
    fun `the joined members on the screen are asked as list rows, and their presence is in the state`() = runTest {
        val presence = FakePeoplePresence().apply { known.value = mapOf(alice to anOnlinePresence()) }
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(updateMembersResult = {}, roomPermissions = FakeRoomPermissions()).apply {
                givenRoomInfo(aRoomInfo(joinedMembersCount = 3))
                givenRoomMembersState(
                    RoomMembersState.Ready(
                        persistentListOf(aMatrixRoomMember(A_SESSION_ID), aMatrixRoomMember(alice), aMatrixRoomMember(bob))
                    )
                )
            }
        )
        val presenter = RoomMemberListPresenter(
            room = room,
            coroutineDispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = true),
            roomMembersModerationPresenter = Presenter { aRoomMemberModerationState() },
            encryptionService = FakeEncryptionService(),
            snackbarDispatcher = SnackbarDispatcher(),
            peoplePresence = presence,
        )
        presenter.test {
            // The rows on the screen, as the list reports them: only they are asked for
            awaitItem().eventSink(RoomMemberListEvent.VisibleMembersChanged(setOf(alice, bob)))
            val state = consumeItemsUntilPredicate(ignoreTimeoutError = true) { it.presences.isNotEmpty() }.last()
            assertThat(state.presences[alice]?.isOnline).isTrue()
            assertThat(presence.rows).containsExactly(setOf(alice, bob))
            assertThat(presence.people).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a burst of changes to the rows on the screen asks once, for where the scrolling stops`() = runTest {
        val presence = FakePeoplePresence()
        presenter(presence).test {
            val eventSink = awaitItem().eventSink
            eventSink(RoomMemberListEvent.VisibleMembersChanged(setOf(alice)))
            delay(100.milliseconds)
            eventSink(RoomMemberListEvent.VisibleMembersChanged(setOf(alice, bob)))
            delay(100.milliseconds)
            eventSink(RoomMemberListEvent.VisibleMembersChanged(setOf(bob)))
            delay(249.milliseconds)
            assertThat(presence.rows).isEmpty()
            delay(2.milliseconds)
            assertThat(presence.rows).containsExactly(setOf(bob))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `nobody on the screen asks for nobody, and what was known stays`() = runTest {
        val presence = FakePeoplePresence().apply { known.value = mapOf(alice to anOnlinePresence()) }
        presenter(presence).test {
            val eventSink = awaitItem().eventSink
            eventSink(RoomMemberListEvent.VisibleMembersChanged(setOf(alice)))
            delay(300.milliseconds)
            assertThat(presence.rowsAskedNow).containsExactly(setOf(alice))

            // The screen left, or every row scrolled away
            eventSink(RoomMemberListEvent.VisibleMembersChanged(emptySet()))
            delay(300.milliseconds)
            assertThat(presence.rowsAskedNow).isEmpty()
            assertThat(expectMostRecentItem().presences[alice]?.isOnline).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the list tells the joined rows on the screen, not the invited`() = runAndroidComposeUiTest<ComponentActivity> {
        val told = mutableListOf<Set<UserId>>()
        show(
            invited = listOf(member(victor, "Victor", RoomMembershipState.INVITE)),
            joined = listOf(member(alice, "Alice"), member(bob, "Bob")),
            presences = mapOf(victor to anOnlinePresence(), alice to anOnlinePresence()),
            onEvent = { (it as? RoomMemberListEvent.VisibleMembersChanged)?.let { event -> told += event.userIds } },
        )
        waitForIdle()
        assertThat(told.last()).containsExactly(alice, bob)
        assertThat(told.flatten()).doesNotContain(victor)
        // An invited member keeps the handle, whatever their presence
        onAllNodes(hasText("online"), useUnmergedTree = true).assertCountEquals(1)
        onAllNodes(hasText(victor.value), useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `the list never tells a banned member's row`() = runAndroidComposeUiTest<ComponentActivity> {
        val told = mutableListOf<Set<UserId>>()
        show(
            banned = listOf(member(mallory, "Mallory", RoomMembershipState.BAN)),
            presences = emptyMap(),
            section = SelectedSection.BANNED,
            onEvent = { (it as? RoomMemberListEvent.VisibleMembersChanged)?.let { event -> told += event.userIds } },
        )
        waitForIdle()
        onAllNodes(hasText(mallory.value), useUnmergedTree = true).assertCountEquals(1)
        assertThat(told.flatten()).doesNotContain(mallory)
    }

    @Test
    fun `the list tells nobody while it isn't on the screen, and its rows again on return`() = runAndroidComposeUiTest<ComponentActivity> {
        val told = mutableListOf<Set<UserId>>()
        val lifecycle = FakeLifecycleOwner(Lifecycle.State.RESUMED)
        show(
            joined = listOf(member(alice, "Alice")),
            presences = emptyMap(),
            onEvent = { (it as? RoomMemberListEvent.VisibleMembersChanged)?.let { event -> told += event.userIds } },
            lifecycleOwner = lifecycle,
        )
        waitForIdle()
        assertThat(told.last()).containsExactly(alice)

        // A member's details over the list, or the app in the background
        runOnIdle { lifecycle.givenState(Lifecycle.State.CREATED) }
        waitForIdle()
        assertThat(told.last()).isEmpty()

        runOnIdle { lifecycle.givenState(Lifecycle.State.RESUMED) }
        waitForIdle()
        assertThat(told.last()).containsExactly(alice)
    }

    @Test
    fun `a member's row says their presence instead of their handle`() = runAndroidComposeUiTest<ComponentActivity> {
        show(joined = listOf(member(alice, "Alice"), member(bob, "Bob")), presences = mapOf(alice to anOnlinePresence()))
        onAllNodes(hasText("online"), useUnmergedTree = true).assertCountEquals(1)
        onAllNodes(hasText(alice.value), useUnmergedTree = true).assertCountEquals(0)
        // Nothing known of Bob: his handle, as before
        onAllNodes(hasText(bob.value), useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `a member last seen a while ago says so`() = runAndroidComposeUiTest<ComponentActivity> {
        val coarse = anOnlinePresence().copy(
            state = Presence.State.Offline,
            currentlyActive = false,
            lastActiveAgoMillis = null,
            lastSeenBucket = Presence.LastSeenBucket.Recently
        )
        show(joined = listOf(member(alice, "Alice")), presences = mapOf(alice to coarse))
        onAllNodes(hasText("last seen recently"), useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `a banned member keeps the handle, whatever their presence`() = runAndroidComposeUiTest<ComponentActivity> {
        show(
            banned = listOf(member(mallory, "Mallory", RoomMembershipState.BAN)),
            presences = mapOf(mallory to anOnlinePresence()),
            section = SelectedSection.BANNED,
        )
        onAllNodes(hasText("online"), useUnmergedTree = true).assertCountEquals(0)
        onAllNodes(hasText(mallory.value), useUnmergedTree = true).assertCountEquals(1)
    }

    private fun member(userId: UserId, name: String, membership: RoomMembershipState = RoomMembershipState.JOIN) =
        RoomMemberWithIdentityState(aRoomMember(userId = userId, displayName = name, membership = membership), identityState = null, isInCall = false)

    private fun AndroidComposeUiTest<ComponentActivity>.show(
        invited: List<RoomMemberWithIdentityState> = emptyList(),
        joined: List<RoomMemberWithIdentityState> = emptyList(),
        banned: List<RoomMemberWithIdentityState> = emptyList(),
        presences: Map<UserId, Presence>,
        section: SelectedSection = SelectedSection.MEMBERS,
        onEvent: (RoomMemberListEvent) -> Unit = {},
        lifecycleOwner: LifecycleOwner? = null,
    ) {
        val members = RoomMembers(
            invited = persistentListOf(*invited.toTypedArray()),
            joined = persistentListOf(*joined.toTypedArray()),
            banned = persistentListOf(*banned.toTypedArray()),
        )
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides (lifecycleOwner ?: LocalLifecycleOwner.current)) {
                RoomMemberListView(
                    state = aRoomMemberListState(
                        roomMembers = AsyncData.Success(members),
                        selectedSection = section,
                        moderationState = aRoomMemberModerationState(canBan = true),
                        eventSink = onEvent,
                        presences = presences.toImmutableMap(),
                    ),
                    navigator = navigator,
                )
            }
        }
    }

    private fun TestScope.presenter(presence: FakePeoplePresence) = RoomMemberListPresenter(
        room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(updateMembersResult = {}, roomPermissions = FakeRoomPermissions()).apply {
                givenRoomInfo(aRoomInfo(joinedMembersCount = 3))
                givenRoomMembersState(
                    RoomMembersState.Ready(persistentListOf(aMatrixRoomMember(A_SESSION_ID), aMatrixRoomMember(alice), aMatrixRoomMember(bob)))
                )
            }
        ),
        coroutineDispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = true),
        roomMembersModerationPresenter = Presenter { aRoomMemberModerationState() },
        encryptionService = FakeEncryptionService(),
        snackbarDispatcher = SnackbarDispatcher(),
        peoplePresence = presence,
    )
}
