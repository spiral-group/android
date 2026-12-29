/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.callstab.api.CallsChip
import io.element.android.features.callstab.api.CallsContacts
import io.element.android.features.callstab.api.ContactsAnswer
import io.element.android.features.callstab.impl.list.CallRowState
import io.element.android.features.callstab.impl.search.CallsAnswer
import io.element.android.features.callstab.impl.search.CallsResults
import io.element.android.features.callstab.impl.search.CallsSearch
import io.element.android.features.callstab.impl.search.ResultsEnd
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFilter
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet

/** The board's calls: every kind of row, the newest on top. */
internal fun boardRows(): List<CallRowState> = listOf(
    aCallRowState(1, "Design team", aCall(aRunningCall(isGroup = true)), time = "9:30", tap = SpiralCallTap.OpenChat, isGroup = true, canDelete = false),
    aCallRowState(2, "Iryna Bondar", aCall(SpiralCall.Outcome.Missed), time = "9:12", count = 2),
    aCallRowState(3, "Kateryna Moroz", aCall(SpiralCall.Outcome.Missed, SpiralCall.Kind.Video), time = "8:55"),
    aCallRowState(4, "Olena Koval", aCall(SpiralCall.Outcome.Answered(250), SpiralCall.Kind.Video, SpiralCall.Direction.Outgoing), time = "8:40"),
    aCallRowState(5, "Taras Melnyk", aCall(SpiralCall.Outcome.Answered(89)), time = PreviewTimes.YESTERDAY),
    aCallRowState(6, "Maksym Hnatiuk", aCall(SpiralCall.Outcome.Declined(isByMe = true)), time = PreviewTimes.YESTERDAY),
    aCallRowState(7, "Oksana Tkach", aCall(SpiralCall.Outcome.Declined(isByMe = false), direction = SpiralCall.Direction.Outgoing), time = "2026-12-19"),
    aCallRowState(8, "Sofia Hrytsenko", aCall(SpiralCall.Outcome.Cancelled, direction = SpiralCall.Direction.Outgoing), time = "2026-12-19"),
    aCallRowState(
        9,
        "Trip to Lviv",
        aCall(SpiralCall.Outcome.Group(1503, isOwnJoined = true)),
        time = "2026-12-18",
        tap = SpiralCallTap.OpenChat,
        isGroup = true
    ),
    aCallRowState(
        id = 10,
        name = "Nova",
        call = aCall(SpiralCall.Outcome.Answered(725), direction = SpiralCall.Direction.Outgoing),
        time = "2026-12-17",
        userId = "@assistant-olena:server",
    ),
)

/** What the board doesn't draw: a ring, a group's missed call, no known length, someone known by their ID only, a long name. */
internal fun otherRows(): List<CallRowState> = listOf(
    aCallRowState(11, "Olena Koval", aCall(SpiralCall.Outcome.Ringing), time = "9:41", tap = SpiralCallTap.OpenChat, canDelete = false),
    aCallRowState(
        id = 12,
        name = "Trip to Lviv",
        call = aCall(SpiralCall.Outcome.Group(725, isOwnJoined = false), isMissed = true),
        time = "9:20",
        tap = SpiralCallTap.OpenChat,
        isGroup = true,
    ),
    aCallRowState(13, "Taras Melnyk", aCall(SpiralCall.Outcome.Answered(lengthSecs = null)), time = "9:02"),
    aCallRowState(14, "@danylo:server", aCall(SpiralCall.Outcome.Ended), time = PreviewTimes.YESTERDAY, tap = SpiralCallTap.OpenChat),
    aCallRowState(15, "Anastasiia-Oleksandra Kovalchuk-Hryhorenko", aCall(SpiralCall.Outcome.Missed), time = "2026-11-30", count = 12),
)

internal fun aRunningCall(isGroup: Boolean = false, isCallerAlone: Boolean = false) = SpiralCall.Outcome.Running(
    startedMillis = null,
    isGroup = isGroup,
    isCallerAlone = isCallerAlone,
    isOwnInCall = false,
    canJoin = true,
)

internal fun aCall(
    outcome: SpiralCall.Outcome,
    kind: SpiralCall.Kind = SpiralCall.Kind.Voice,
    direction: SpiralCall.Direction = SpiralCall.Direction.Incoming,
    isMissed: Boolean = outcome == SpiralCall.Outcome.Missed,
) = SpiralCall(outcome, kind, direction, isMissed, ringsUntilMillis = null)

internal fun aCallRowState(
    id: Int = 1,
    name: String = "Olena Koval",
    call: SpiralCall = aCall(SpiralCall.Outcome.Missed),
    time: String = "9:12",
    spokenTime: String = time,
    count: Int = 1,
    tap: SpiralCallTap = SpiralCallTap.CallBack(call.kind),
    isGroup: Boolean = false,
    canDelete: Boolean = true,
    userId: String = "@person-$id:server",
) = CallRowState(
    id = EventId("\$call-$id-${count - 1}"),
    callIds = List(count) { EventId("\$call-$id-$it") }.toImmutableList(),
    roomId = RoomId("!room-$id:server"),
    call = call,
    name = name,
    avatar = AvatarData(id = if (!isGroup) userId else "!room-$id:server", name = name, size = AvatarSize.RoomListItem),
    avatarType = if (!isGroup) AvatarType.User else AvatarType.Room(),
    time = time,
    spokenTime = spokenTime,
    tap = tap,
    canDelete = canDelete,
)

internal fun aCallsTabState(
    content: CallsContent = aRowsContent(boardRows()),
    filter: SpiralCallFilter = SpiralCallFilter.All,
    isConnecting: Boolean = false,
    selected: List<CallRowState> = emptyList(),
    deletion: CallsDeletion? = null,
    hasDeleteFailed: Boolean = false,
    contacts: CallsContacts? = null,
    hasContacts: Boolean = contacts != null,
    search: CallsSearch? = null,
    answer: CallsAnswer = CallsAnswer.None,
    chip: CallsChip = if (filter == SpiralCallFilter.Missed) CallsChip.Missed else CallsChip.All,
    eventSink: (CallsTabEvent) -> Unit = {},
) = CallsTabState(
    chip = chip,
    contacts = contacts,
    hasContacts = hasContacts,
    search = search,
    answer = answer,
    content = content,
    filter = filter,
    isConnecting = isConnecting,
    selected = selected.map { it.id }.toImmutableSet(),
    selectedCallCount = selected.sumOf { it.callIds.size },
    deletion = deletion,
    hasDeleteFailed = hasDeleteFailed,
    eventSink = eventSink,
)

/** An open search with [query] typed, and what it has to show. */
internal fun aSearchedState(
    query: String,
    calls: List<CallRowState> = emptyList(),
    contacts: ContactsAnswer? = null,
    end: ResultsEnd? = null,
    selected: List<CallRowState> = emptyList(),
) = aCallsTabState(
    selected = selected,
    hasContacts = true,
    search = CallsSearch().apply {
        open()
        input.setTextAndPlaceCursorAtEnd(query)
    },
    answer = CallsAnswer.Results(CallsResults(query, contacts, calls.toImmutableList(), hasMore = false, end)),
)

internal fun aRowsContent(
    rows: List<CallRowState>,
    hasMore: Boolean = false,
    isReading: Boolean = hasMore,
) = CallsContent.Rows(rows.toImmutableList(), hasMore = hasMore, isReading = isReading)

internal open class CallsTabStatePreviewParam : PreviewParameterProvider<CallsTabState> {
    override val values: Sequence<CallsTabState>
        get() {
            val rows = boardRows()
            return sequenceOf(
                aCallsTabState(),
                aCallsTabState(content = aRowsContent(otherRows())),
                aCallsTabState(content = CallsContent.Placeholders),
                aCallsTabState(content = aRowsContent(rows.drop(1).take(3), hasMore = true)),
                aCallsTabState(content = aRowsContent(rows.filter { it.call.isMissed }), filter = SpiralCallFilter.Missed),
                aCallsTabState(content = aRowsContent(rows.takeLast(1)), isConnecting = true),
                aCallsTabState(content = CallsContent.Empty(NoRows.NoCalls)),
                aCallsTabState(content = CallsContent.Empty(NoRows.NoMissedCalls), filter = SpiralCallFilter.Missed),
                aCallsTabState(selected = rows.slice(3..4)),
                aCallsTabState(deletion = CallsDeletion(rows.slice(3..4).flatMap { it.callIds }.toImmutableList())),
                aCallsTabState(deletion = CallsDeletion(persistentListOf(rows[2].id))),
                aCallsTabState(hasDeleteFailed = true),
            )
        }
}
