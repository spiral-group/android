/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.yours

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.ThreadId
import kotlinx.collections.immutable.persistentListOf

/** «Yours»'s four states, the list with a draft, a reply and a long room name. */
open class SpiralYoursStatePreviewParam : PreviewParameterProvider<SpiralYoursState> {
    override val values: Sequence<SpiralYoursState>
        get() = sequenceOf(
            aSpiralYoursState(YoursContent.Threads(previewThreads)),
            aSpiralYoursState(YoursContent.Loading),
            aSpiralYoursState(YoursContent.Empty),
            aSpiralYoursState(YoursContent.Failed),
        )
}

internal fun aSpiralYoursState(content: YoursContent) = SpiralYoursState(content = content, isStarting = false, snackbarMessage = null, eventSink = {})

/** The clock the previews read the rows' times against. */
internal const val PREVIEW_NOW = 1_765_400_000_000L

private val previewThreads = persistentListOf(
    aThread("1", room = "Family", minutesAgo = 44, title = "Who cooks tonight?"),
    aThread("2", room = "Weekend hike with everyone from the climbing club and their friends", minutesAgo = 180, lastMessage = "Make the map bigger"),
    aThread("3", room = "Work", minutesAgo = 60 * 26),
)

private fun aThread(id: String, room: String, minutesAgo: Long, title: String? = null, lastMessage: String? = null) = SpiralYoursThread(
    dmRoomId = RoomId("!dm:spiral.md"),
    threadId = ThreadId("\$thread$id"),
    madeForRoom = room,
    lastActivity = PREVIEW_NOW - minutesAgo * 60_000,
    title = title,
    lastMessage = lastMessage,
)
