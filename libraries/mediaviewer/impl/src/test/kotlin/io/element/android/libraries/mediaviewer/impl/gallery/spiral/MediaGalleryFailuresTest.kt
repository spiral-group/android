/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.mediaviewer.impl.gallery.spiral

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.mediaviewer.impl.details.MediaBottomSheetState
import io.element.android.libraries.mediaviewer.impl.gallery.MediaGalleryEvent
import io.element.android.libraries.mediaviewer.impl.gallery.MediaGalleryMode
import io.element.android.libraries.mediaviewer.impl.gallery.MediaGalleryState
import io.element.android.libraries.mediaviewer.impl.gallery.MediaGalleryView
import io.element.android.libraries.mediaviewer.impl.model.GroupedMediaItems
import io.element.android.libraries.mediaviewer.impl.model.aMediaItemImage
import io.element.android.libraries.mediaviewer.impl.model.aMediaItemLoadingIndicator
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test

class MediaGalleryFailuresTest : RobolectricTest() {
    private fun state(
        groupedMediaItems: AsyncData<GroupedMediaItems>,
        eventSink: (MediaGalleryEvent) -> Unit,
        loadMoreFailure: Timeline.PaginationDirection? = null,
    ) = MediaGalleryState(
        roomName = "Room",
        mode = MediaGalleryMode.Images,
        groupedMediaItems = groupedMediaItems,
        mediaBottomSheetState = MediaBottomSheetState.Hidden,
        snackbarMessage = null,
        eventSink = eventSink,
        loadMoreFailure = loadMoreFailure,
    )

    @Test
    fun `a failed first load offers Retry`() = runAndroidComposeUiTest {
        val events = mutableListOf<MediaGalleryEvent>()
        setSafeContent {
            MediaGalleryView(
                state = state(groupedMediaItems = AsyncData.Failure(IllegalStateException("offline")), eventSink = { events += it }),
                onBackClick = {},
                onItemClick = {},
            )
        }
        onNodeWithTag(MediaGalleryTestTags.RETRY).performClick()
        assertThat(events).contains(MediaGalleryEvent.Retry)
    }

    @Test
    fun `a failed later page is a retry row and the items stay`() = runAndroidComposeUiTest {
        val events = mutableListOf<MediaGalleryEvent>()
        val loader = aMediaItemLoadingIndicator(direction = Timeline.PaginationDirection.BACKWARDS)
        val items = GroupedMediaItems(
            imageAndVideoItems = persistentListOf(aMediaItemImage(), loader),
            fileItems = persistentListOf(),
        )
        setSafeContent {
            MediaGalleryView(
                state = state(AsyncData.Success(items), eventSink = { events += it }, loadMoreFailure = Timeline.PaginationDirection.BACKWARDS),
                onBackClick = {},
                onItemClick = {},
            )
        }
        events.clear()
        onNodeWithTag(MediaGalleryTestTags.RETRY_MORE).performClick()
        assertThat(events).containsExactly(MediaGalleryEvent.LoadMore(Timeline.PaginationDirection.BACKWARDS))
    }
}
