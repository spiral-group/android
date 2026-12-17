/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.mediaviewer.impl.gallery.spiral

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.mediaviewer.impl.model.aMediaItemDateSeparator
import io.element.android.libraries.mediaviewer.impl.model.aMediaItemImage
import io.element.android.libraries.mediaviewer.impl.model.aMediaItemLoadingIndicator
import io.element.android.libraries.mediaviewer.impl.model.aMediaItemVideo
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test

class ThumbnailDescriptionTest : RobolectricTest() {
    @Test
    fun `positions count the media only, from 1, in the list's order`() {
        // The gallery preview's list: newest first, two dates between the media and the loader at the end
        val items = persistentListOf(
            aMediaItemDateSeparator(id = UniqueId("0")),
            aMediaItemImage(id = UniqueId("1")),
            aMediaItemDateSeparator(id = UniqueId("2"), formattedDate = "September 2004"),
            aMediaItemImage(id = UniqueId("3")),
            aMediaItemVideo(id = UniqueId("4")),
            aMediaItemImage(id = UniqueId("5")),
            aMediaItemLoadingIndicator(),
        )
        assertThat(thumbnailPositions(items)).containsExactlyEntriesIn(
            mapOf(UniqueId("1") to 1, UniqueId("3") to 2, UniqueId("4") to 3, UniqueId("5") to 4)
        ).inOrder()
    }

    @Test
    fun `a thumbnail says its kind, its place and its file's name`() {
        assertThat(describe(ThumbnailKind.Image, 3, "beach.jpg")).isEqualTo("Gallery, image 3, beach.jpg")
        assertThat(describe(ThumbnailKind.Video, 1, "party.mp4")).isEqualTo("Gallery, video 1, party.mp4")
        assertThat(describe(ThumbnailKind.Scanning, 2, "a.pdf")).isEqualTo("Gallery, scanning 2, a.pdf")
        assertThat(describe(ThumbnailKind.FailedScan, 4, "b.png")).isEqualTo("Gallery, failed scan 4, b.png")
    }

    @Test
    fun `a file without a name adds nothing after the kind`() {
        assertThat(describe(ThumbnailKind.Image, 3, "")).isEqualTo("Gallery, image 3")
        assertThat(describe(ThumbnailKind.Video, 3, "  ")).isEqualTo("Gallery, video 3")
    }

    @Test
    fun `a thumbnail without a place says its kind alone`() {
        assertThat(describe(ThumbnailKind.Image, null, "beach.jpg")).isEqualTo("Image, beach.jpg")
        assertThat(describe(ThumbnailKind.Video, null, "")).isEqualTo("Video")
    }

    private fun describe(kind: ThumbnailKind, position: Int?, filename: String): String {
        var said = ""
        runAndroidComposeUiTest {
            setSafeContent { said = thumbnailDescription(kind, position, filename) }
            waitForIdle()
        }
        return said
    }
}
