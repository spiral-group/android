/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.yours

import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.ThreadId
import kotlinx.collections.immutable.ImmutableList

/**
 * «Yours» (I7 § 1.5, iOS `InteractivePostCatalogYoursView`): the person's generation threads, to change one or publish it here.
 *
 * @property content what shows under «Describe a new one».
 * @property isStarting a new thread's start runs: «Starting chat…» over the screen.
 * @property snackbarMessage what the app tells the person meanwhile, a start that failed among it, shown over the screen.
 * @property eventSink the person's actions.
 */
data class SpiralYoursState(
    val content: YoursContent,
    val isStarting: Boolean,
    val snackbarMessage: SnackbarMessage?,
    val eventSink: (SpiralYoursEvent) -> Unit,
)

sealed interface YoursContent {
    /** Placeholder rows, until the threads are read. */
    data object Loading : YoursContent

    /** Nothing could be read: Retry. */
    data object Failed : YoursContent

    /** No generation thread: the title and the hint. */
    data object Empty : YoursContent

    /** The threads, newest activity first. */
    data class Threads(val threads: ImmutableList<SpiralYoursThread>) : YoursContent
}

/**
 * A generation thread of the person's.
 *
 * @property dmRoomId the DM with the agent the thread is in.
 * @property threadId the thread, its root the request.
 * @property madeForRoom the room the post was asked for, as Rust reads it from the root.
 * @property lastActivity when the thread last moved, in ms: its latest event, else its root.
 * @property title the title of the draft its latest event is, if it is one.
 * @property lastMessage what its latest event says, when it is a message.
 */
data class SpiralYoursThread(
    val dmRoomId: RoomId,
    val threadId: ThreadId,
    val madeForRoom: String,
    val lastActivity: Long,
    val title: String?,
    val lastMessage: String?,
)

sealed interface SpiralYoursEvent {
    data object Retry : SpiralYoursEvent

    data class Open(val thread: SpiralYoursThread) : SpiralYoursEvent

    /** «Describe a new one». */
    data object DescribeNew : SpiralYoursEvent
}
