/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.media

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.AN_EVENT_ID_2
import io.element.android.libraries.matrix.test.A_THREAD_ID
import io.element.android.libraries.matrix.test.A_THREAD_ID_2
import io.element.android.libraries.mediaviewer.api.MediaViewerEntryPoint.MediaViewerMode
import org.junit.Test

class MediaReplyRequestsTest {
    @Test
    fun `a request is taken once, and a newer one replaces an untaken one`() {
        val requests = MediaReplyRequests()
        val first = MediaReplyRequest(AN_EVENT_ID, Timeline.Mode.Live)
        requests.ask(first)
        assertThat(requests.requests.value).isEqualTo(first)
        assertThat(requests.take(first)).isTrue()
        assertThat(requests.take(first)).isFalse()
        assertThat(requests.requests.value).isNull()

        val second = MediaReplyRequest(AN_EVENT_ID_2, Timeline.Mode.Live)
        requests.ask(first)
        requests.ask(second)
        assertThat(requests.take(first)).isFalse()
        assertThat(requests.take(second)).isTrue()
    }

    @Test
    fun `the chat takes its own requests and a thread only its own`() {
        val live = MediaReplyRequest(AN_EVENT_ID, Timeline.Mode.Live)
        val focused = MediaReplyRequest(AN_EVENT_ID, Timeline.Mode.FocusedOnEvent(AN_EVENT_ID_2))
        val thread = MediaReplyRequest(AN_EVENT_ID, Timeline.Mode.Thread(A_THREAD_ID))
        assertThat(live.isForMainTimeline()).isTrue()
        assertThat(focused.isForMainTimeline()).isTrue()
        assertThat(thread.isForMainTimeline()).isFalse()
        assertThat(thread.isForThread(A_THREAD_ID)).isTrue()
        assertThat(thread.isForThread(A_THREAD_ID_2)).isFalse()
        assertThat(live.isForThread(A_THREAD_ID)).isFalse()
    }

    @Test
    fun `a composer stands behind the chat, a focus and a thread, not the pinned list, the media list or an album alone`() {
        assertThat(MediaViewerMode.TimelineImagesAndVideos(Timeline.Mode.Live).composerTimelineMode()).isEqualTo(Timeline.Mode.Live)
        assertThat(MediaViewerMode.TimelineFilesAndAudios(Timeline.Mode.Thread(A_THREAD_ID)).composerTimelineMode())
            .isEqualTo(Timeline.Mode.Thread(A_THREAD_ID))
        assertThat(MediaViewerMode.TimelineImagesAndVideos(Timeline.Mode.FocusedOnEvent(AN_EVENT_ID)).composerTimelineMode())
            .isEqualTo(Timeline.Mode.FocusedOnEvent(AN_EVENT_ID))
        assertThat(MediaViewerMode.TimelineImagesAndVideos(Timeline.Mode.PinnedEvents).composerTimelineMode()).isNull()
        assertThat(MediaViewerMode.TimelineImagesAndVideos(Timeline.Mode.Media).composerTimelineMode()).isNull()
        assertThat(MediaViewerMode.EventGallery.composerTimelineMode()).isNull()
    }
}
