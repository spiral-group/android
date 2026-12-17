/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.threads.list

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.designsystem.preview.ROOM_NAME
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.ThreadId
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** The threads list's pages (decision 357): the list, its foot when older threads failed, loading, empty and failed. */
open class ThreadsListStatePreviewParam : PreviewParameterProvider<ThreadsListState> {
    override val values: Sequence<ThreadsListState>
        get() = sequenceOf(
            aThreadsListState(),
            aThreadsListState(threadCount = 3, hasFailedToLoad = true),
            aThreadsListState(threadCount = 0, content = ThreadsListContent.Loading),
            aThreadsListState(threadCount = 0, content = ThreadsListContent.Empty),
            aThreadsListState(threadCount = 0, content = ThreadsListContent.Failed, hasFailedToLoad = true),
        )
}

internal fun aThreadsListState(
    threadCount: Int = 10,
    content: ThreadsListContent = ThreadsListContent.List,
    hasFailedToLoad: Boolean = false,
    isDm: Boolean = false,
) = ThreadsListState(
    roomId = RoomId("!room-id:server"),
    roomName = ROOM_NAME,
    roomAvatarUrl = null,
    heroes = persistentListOf(),
    isDm = isDm,
    // Each row its own words, as a room's threads are: TalkBack tells rows apart by what they say
    threads = List(threadCount) {
        aThreadListRowItem(threadId = ThreadId("\$thread-$it"), rootEventText = PREVIEW_ROOTS[it % PREVIEW_ROOTS.size])
    }.toImmutableList(),
    isRoomTombstoned = false,
    content = content,
    hasFailedToLoad = hasFailedToLoad,
    isPaginating = false,
    eventSink = {},
)

private val PREVIEW_ROOTS = listOf(
    "Hello world!",
    "Lunch on Friday?",
    "The draft is ready for review",
    "Who has the keys?",
    "Photos from the trip",
    "Can we move the call?",
    "New logo ideas",
    "Budget for next month",
    "Is the build green?",
    "Thanks for yesterday",
)
