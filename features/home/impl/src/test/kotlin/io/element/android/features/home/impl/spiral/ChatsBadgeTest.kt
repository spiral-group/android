/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.features.invite.test.InMemorySeenInvitesStore
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The vectors are iOS's, SpiralBadgeCountTests.swift, and a muted room marked as unread, and spaces, which its list does not have. */
class ChatsBadgeTest {
    @Test
    fun `counts rooms, not messages`() = check(expected = 2, aRoom(notifications = 7), aRoom(isMarkedUnread = true), aRoom())

    @Test
    fun `unread messages that don't notify don't count`() = check(expected = 0, aRoom(messages = 3))

    @Test
    fun `a muted room doesn't count`() = check(expected = 0, aRoom(notifications = 5, mode = RoomNotificationMode.MUTE))

    @Test
    fun `a mention in a muted room doesn't count`() = check(expected = 0, aRoom(mentions = 1, mode = RoomNotificationMode.MUTE))

    @Test
    fun `a mention in a room on mentions only counts`() = check(
        expected = 1,
        aRoom(mentions = 1, mode = RoomNotificationMode.MENTIONS_AND_KEYWORDS_ONLY),
    )

    @Test
    fun `a room marked as unread counts`() = check(expected = 1, aRoom(isMarkedUnread = true))

    @Test
    fun `an invite counts until it is seen`() = check(
        expected = 1,
        aRoom(id = "!seen:domain", membership = CurrentUserMembership.INVITED),
        aRoom(id = "!unseen:domain", membership = CurrentUserMembership.INVITED),
        seenInvites = setOf(RoomId("!seen:domain")),
    )

    @Test
    fun `only the room that notifies counts`() = check(
        expected = 1,
        aRoom(messages = 3),
        aRoom(notifications = 2, mode = RoomNotificationMode.MUTE),
        aRoom(notifications = 1),
    )

    @Test
    fun `nothing unread is no badge`() = check(expected = 0, aRoom(), aRoom())

    @Test
    fun `a muted room that is marked as unread counts`() = check(
        expected = 1,
        aRoom(notifications = 4, isMarkedUnread = true, mode = RoomNotificationMode.MUTE),
    )

    @Test
    fun `a space doesn't count, whatever it has`() = check(
        expected = 0,
        aRoom(notifications = 4, isMarkedUnread = true, isSpace = true),
        aRoom(membership = CurrentUserMembership.INVITED, isSpace = true),
    )

    @Test
    fun `opening an invite changes the badge alone, without the list`() = runTest {
        val seenInvitesStore = InMemorySeenInvitesStore()
        val badge = createBadge(
            rooms = listOf(
                aRoom(id = "!one:domain", membership = CurrentUserMembership.INVITED),
                aRoom(id = "!two:domain", membership = CurrentUserMembership.INVITED),
            ),
            seenInvitesStore = seenInvitesStore,
        )
        badge.count.test {
            assertThat(awaitItem()).isEqualTo(2)
            seenInvitesStore.markAsSeen(RoomId("!one:domain"))
            assertThat(awaitItem()).isEqualTo(1)
        }
    }

    @Test
    fun `the same number is told once`() = runTest {
        val rooms = MutableStateFlow(listOf(aRoom(id = "!one:domain", notifications = 1)))
        val badge = createBadge(rooms = rooms)
        badge.count.test {
            assertThat(awaitItem()).isEqualTo(1)
            rooms.value = listOf(aRoom(id = "!one:domain", notifications = 2))
            expectNoEvents()
            rooms.value = emptyList()
            assertThat(awaitItem()).isEqualTo(0)
        }
    }

    private fun check(expected: Int, vararg rooms: RoomSummary, seenInvites: Set<RoomId> = emptySet()) = runTest {
        val badge = createBadge(rooms = rooms.toList(), seenInvitesStore = InMemorySeenInvitesStore(seenInvites))
        assertThat(badge.count.first()).isEqualTo(expected)
    }

    private fun createBadge(
        rooms: List<RoomSummary>,
        seenInvitesStore: InMemorySeenInvitesStore = InMemorySeenInvitesStore(),
    ) = createBadge(MutableStateFlow(rooms), seenInvitesStore)

    private fun createBadge(
        rooms: MutableStateFlow<List<RoomSummary>>,
        seenInvitesStore: InMemorySeenInvitesStore = InMemorySeenInvitesStore(),
    ) = ChatsBadge(
        roomListService = FakeRoomListService(allRooms = FakeDynamicRoomList(summaries = rooms)),
        seenInvitesStore = seenInvitesStore,
    )

    private var nextId = 0

    private fun aRoom(
        id: String = "!room${nextId++}:domain",
        messages: Long = 0,
        notifications: Long = 0,
        mentions: Long = 0,
        isMarkedUnread: Boolean = false,
        mode: RoomNotificationMode? = null,
        membership: CurrentUserMembership = CurrentUserMembership.JOINED,
        isSpace: Boolean = false,
    ): RoomSummary = aRoomSummary(
        info = aRoomInfo(
            id = RoomId(id),
            numUnreadMessages = messages,
            numUnreadNotifications = notifications,
            numUnreadMentions = mentions,
            isMarkedUnread = isMarkedUnread,
            userDefinedNotificationMode = mode,
            currentUserMembership = membership,
            isSpace = isSpace,
        ),
    )
}
