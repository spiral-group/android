/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomdetails.impl.members

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.LifecycleStartEffect
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.ui.spiral.PeoplePresence
import io.element.android.libraries.spiralrules.presence.Presence
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds

/** A row that shows its member's presence: a joined one's, as on iOS. */
private const val PRESENCE_ROW = "presence:"

/** A row that shows none: an invited or a banned member's. */
private const val QUIET_ROW = "quiet:"

/** How long the rows on the screen stay the same before their members are asked for: a scroll asks once, where it stops. */
internal val VISIBLE_ROWS_DEBOUNCE = 250.milliseconds

/** The key of a member's row, which says whether the row shows their presence (W10 § 7.2). */
internal fun memberKey(userId: UserId, showsPresence: Boolean): String = (if (showsPresence) PRESENCE_ROW else QUIET_ROW) + userId.value

/**
 * Tells [onChange] whose rows that show presence are on the screen, each time that changes (W10 § 7.2, § 7.5). The screen shows nobody
 * while it isn't started (another screen over it, or the app in the background) and once it is gone, so nobody is asked for then. The
 * empty set before the first rows are drawn is not told: the presenter starts with nobody on the screen.
 */
@Composable
internal fun ReportVisibleMembers(listState: LazyListState, onChange: (Set<UserId>) -> Unit) {
    val latestOnChange by rememberUpdatedState(onChange)
    var isStarted by remember { mutableStateOf(false) }
    LifecycleStartEffect(Unit) {
        isStarted = true
        onStopOrDispose { isStarted = false }
    }
    LaunchedEffect(listState) {
        snapshotFlow { if (isStarted) listState.membersShowingPresence() else emptySet() }
            .distinctUntilChanged()
            .dropWhile { it.isEmpty() }
            .collect { latestOnChange(it) }
    }
    DisposableEffect(Unit) {
        onDispose { latestOnChange(emptySet()) }
    }
}

private fun LazyListState.membersShowingPresence(): Set<UserId> = layoutInfo.visibleItemsInfo.mapNotNullTo(mutableSetOf()) { item ->
    (item.key as? String)?.takeIf { it.startsWith(PRESENCE_ROW) }?.let { UserId(it.removePrefix(PRESENCE_ROW)) }
}

/**
 * What is known of the members on the screen, asked for [VISIBLE_ROWS_DEBOUNCE] after the rows stop changing. Rows scrolled away keep what
 * was known of them, so nothing blinks when they come back; nobody on the screen asks for nobody.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@Composable
internal fun PeoplePresence.rememberRowsPresence(visible: () -> Set<UserId>): ImmutableMap<UserId, Presence> {
    val latestVisible by rememberUpdatedState(visible)
    val presences by produceState<ImmutableMap<UserId, Presence>>(persistentMapOf(), this) {
        snapshotFlow { latestVisible() }
            .debounce(VISIBLE_ROWS_DEBOUNCE)
            .distinctUntilChanged()
            .flatMapLatest { users -> if (users.isEmpty()) emptyFlow() else observeRows(users).map { users to it } }
            .collect { (users, known) -> value = (value.filterKeys { it !in users } + known).toImmutableMap() }
    }
    return presences
}

/**
 * Rows with presence (W10 § 7.2): online with the dot, last seen, a coarse answer, an agent that isn't online and one not known yet; an
 * invited member keeps the handle, even when their presence is known.
 */
@PreviewsDayNight
@Composable
internal fun MemberRowsPresencePreview() = ElementPreview {
    fun presence(state: Presence.State, lastActiveAgoMillis: Long? = null, isActive: Boolean = false, bucket: Presence.LastSeenBucket? = null) =
        Presence(state, lastActiveAgoMillis, isActive, bucket, receivedAt = Instant.now())
    fun row(member: RoomMember) = RoomMemberWithIdentityState(member, identityState = null, isInCall = false)
    val assistant = aRoomMember(userId = UserId("@assistant-olena:server.org"), displayName = "Olena's assistant")
    RoomMemberListView(
        state = aRoomMemberListState(
            roomMembers = AsyncData.Success(
                RoomMembers(
                    invited = persistentListOf(row(anInvitedVictor())),
                    joined = persistentListOf(row(anAlice()), row(aBob()), row(aCarol()), row(aDavid()), row(assistant)),
                    banned = persistentListOf(),
                )
            ),
            presences = persistentMapOf(
                anAlice().userId to presence(Presence.State.Online, lastActiveAgoMillis = 1_000, isActive = true),
                aBob().userId to presence(Presence.State.Offline, lastActiveAgoMillis = 5 * 60_000L),
                aCarol().userId to presence(Presence.State.Offline, bucket = Presence.LastSeenBucket.WithinWeek),
                anInvitedVictor().userId to presence(Presence.State.Online, lastActiveAgoMillis = 1_000, isActive = true),
                assistant.userId to presence(Presence.State.Offline, lastActiveAgoMillis = 60 * 60_000L).copy(isAgent = true),
            ),
        ),
        navigator = object : RoomMemberListNavigator {
            override fun exitRoomMemberList() = Unit
            override fun openRoomMemberDetails(roomMemberId: UserId) = Unit
            override fun openInviteMembers() = Unit
        },
    )
}
