/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.media

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.mediaviewer.api.MediaViewerEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A reply asked for in the media viewer, for the composer of [timelineMode]'s screen. */
data class MediaReplyRequest(val eventId: EventId, val timelineMode: Timeline.Mode)

/**
 * Carries Reply from the media viewer to the composer behind it (W10 § 6.1, A16 plan § 3.1). The viewer has closed by then,
 * and the chat's screen may not be drawn yet when it was pushed rather than laid over (TalkBack), so the request waits here
 * until the screen it is for takes it, once.
 */
@SingleIn(RoomScope::class)
@Inject
class MediaReplyRequests {
    private val pending = MutableStateFlow<MediaReplyRequest?>(null)

    val requests: StateFlow<MediaReplyRequest?> = pending.asStateFlow()

    fun ask(request: MediaReplyRequest) {
        pending.value = request
    }

    /** Takes [request] if it is still the one waiting; returns whether this call took it. */
    fun take(request: MediaReplyRequest): Boolean = pending.compareAndSet(request, null)
}

/** Whether a request is for the chat's own screen (the live timeline, or a focus on one event), not a thread's. */
fun MediaReplyRequest.isForMainTimeline(): Boolean = when (timelineMode) {
    Timeline.Mode.Live, is Timeline.Mode.FocusedOnEvent -> true
    Timeline.Mode.Media, Timeline.Mode.PinnedEvents, is Timeline.Mode.Thread -> false
}

/** Whether a request is for the thread of [threadRootId]. */
fun MediaReplyRequest.isForThread(threadRootId: ThreadId): Boolean =
    (timelineMode as? Timeline.Mode.Thread)?.threadRootId == threadRootId

/**
 * The timeline whose composer stands behind a viewer opened in [this] mode, or null where there is none: the pinned list,
 * the room's media, an album opened on its own (A16 plan § 3.1).
 */
fun MediaViewerEntryPoint.MediaViewerMode.composerTimelineMode(): Timeline.Mode? {
    val timelineMode = when (this) {
        is MediaViewerEntryPoint.MediaViewerMode.TimelineImagesAndVideos -> timelineMode
        is MediaViewerEntryPoint.MediaViewerMode.TimelineFilesAndAudios -> timelineMode
        MediaViewerEntryPoint.MediaViewerMode.EventGallery -> null
    }
    return when (timelineMode) {
        Timeline.Mode.Live, is Timeline.Mode.FocusedOnEvent, is Timeline.Mode.Thread -> timelineMode
        Timeline.Mode.Media, Timeline.Mode.PinnedEvents, null -> null
    }
}
