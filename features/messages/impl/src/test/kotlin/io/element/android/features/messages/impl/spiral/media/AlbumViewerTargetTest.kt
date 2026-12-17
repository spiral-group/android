/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.media

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.components.event.aGalleryItem
import io.element.android.features.messages.impl.timeline.components.event.aTimelineItemGalleryContent
import io.element.android.features.messages.impl.timeline.model.event.GalleryItem
import io.element.android.libraries.dateformatter.test.FakeDateFormatter
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.A_THREAD_ID
import io.element.android.libraries.mediaviewer.api.MediaViewerEntryPoint.MediaViewerMode
import org.junit.Test

class AlbumViewerTargetTest {
    private val album = aTimelineItemGalleryContent(
        caption = "Sunset from the pier",
        items = listOf(
            aGalleryItem(filename = "a.jpg", mediaSource = MediaSource("mxc://a")),
            aGalleryItem(filename = "b.jpg", mediaSource = MediaSource("mxc://b")),
            aGalleryItem(filename = "c.mp4", type = GalleryItem.Type.Video, mediaSource = MediaSource("mxc://c")),
        ),
    )

    @Test
    fun `a sent album opens the chat's pager at the tapped picture`() {
        val event = aTimelineItemEvent(eventId = AN_EVENT_ID, content = album)
        val target = albumItemViewerTarget(event, album, itemIndex = 1, Timeline.Mode.Live, canUseOverlay = true, FakeDateFormatter())!!
        assertThat(target.mode).isEqualTo(MediaViewerMode.TimelineImagesAndVideos(Timeline.Mode.Live))
        assertThat(target.eventId).isEqualTo(AN_EVENT_ID)
        // The viewer finds the page by the event and this source.
        assertThat(target.mediaSource).isEqualTo(MediaSource("mxc://b"))
        assertThat(target.mediaInfo.filename).isEqualTo("b.jpg")
        assertThat(target.mediaInfo.caption).isEqualTo("Sunset from the pier")
        assertThat(target.mediaInfo.sentTimeMillis).isEqualTo(event.sentTimeMillis)
        assertThat(target.canUseOverlay).isTrue()
    }

    @Test
    fun `in a thread the pager is the thread's`() {
        val event = aTimelineItemEvent(eventId = AN_EVENT_ID, content = album)
        val target = albumItemViewerTarget(event, album, itemIndex = 2, Timeline.Mode.Thread(A_THREAD_ID), canUseOverlay = false, FakeDateFormatter())!!
        assertThat(target.mode).isEqualTo(MediaViewerMode.TimelineImagesAndVideos(Timeline.Mode.Thread(A_THREAD_ID)))
        assertThat(target.mediaSource).isEqualTo(MediaSource("mxc://c"))
    }

    @Test
    fun `an album not sent yet keeps the viewer of the album alone`() {
        val echo = aTimelineItemEvent(content = album).copy(eventId = null)
        assertThat(albumItemViewerTarget(echo, album, itemIndex = 0, Timeline.Mode.Live, canUseOverlay = true, FakeDateFormatter())).isNull()
    }

    @Test
    fun `a tap outside the album's items opens nothing of it`() {
        val event = aTimelineItemEvent(eventId = AN_EVENT_ID, content = album)
        assertThat(albumItemViewerTarget(event, album, itemIndex = 3, Timeline.Mode.Live, canUseOverlay = true, FakeDateFormatter())).isNull()
    }
}
