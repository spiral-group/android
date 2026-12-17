/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.threads.list

import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.threads.ThreadListPaginationStatus
import kotlinx.collections.immutable.ImmutableList

data class ThreadsListState(
    val roomId: RoomId,
    val roomName: String,
    val roomAvatarUrl: String?,
    val isRoomTombstoned: Boolean,
    val heroes: ImmutableList<AvatarData>,
    val isDm: Boolean, // AGENT-PLATFORM
    val threads: ImmutableList<ThreadListRowItem>,
    // AGENT-PLATFORM: what the page shows, and its foot (decision 357)
    val content: ThreadsListContent,
    /** The last read failed. It stays until Retry, so a failure neither reads as the end of the list nor reads again by itself. */
    val hasFailedToLoad: Boolean,
    val isPaginating: Boolean,
    val eventSink: (ThreadsListEvent) -> Unit,
)

/** AGENT-PLATFORM: what the threads list shows (iOS `RoomThreadListScreenViewState.Content`, decision 357). An empty list alone can't say which. */
enum class ThreadsListContent { Loading, Empty, Failed, List }

/** AGENT-PLATFORM: rows win; then a failed read; then the list's end, which is empty; anything else is still loading. */
fun threadsListContent(hasThreads: Boolean, hasFailedToLoad: Boolean, status: ThreadListPaginationStatus): ThreadsListContent = when {
    hasThreads -> ThreadsListContent.List
    hasFailedToLoad -> ThreadsListContent.Failed
    status == ThreadListPaginationStatus.Idle(hasMoreToLoad = false) -> ThreadsListContent.Empty
    else -> ThreadsListContent.Loading
}
