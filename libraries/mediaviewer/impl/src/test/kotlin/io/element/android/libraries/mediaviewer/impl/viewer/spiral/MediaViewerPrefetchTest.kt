/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MediaViewerPrefetchTest {
    @Test
    fun `two pages either side of the settled one, within the list`() {
        assertThat(MediaViewerPrefetch.window(settled = 5, size = 14)).isEqualTo(3..7)
        assertThat(MediaViewerPrefetch.window(settled = 0, size = 14)).isEqualTo(0..2)
        assertThat(MediaViewerPrefetch.window(settled = 13, size = 14)).isEqualTo(11..13)
        assertThat(MediaViewerPrefetch.window(settled = 0, size = 1)).isEqualTo(0..0)
        assertThat(MediaViewerPrefetch.window(settled = 0, size = 0).isEmpty()).isTrue()
    }

    @Test
    fun `videos ahead of a swipe only on an unmetered network, pictures always`() {
        // Operator, 2026-11-27: «Відео наперед лише по Wi-Fi»
        assertThat(MediaViewerPrefetch.fetchesAhead("video/mp4", isSettled = false, isMetered = true)).isFalse()
        assertThat(MediaViewerPrefetch.fetchesAhead("video/mp4", isSettled = false, isMetered = false)).isTrue()
        assertThat(MediaViewerPrefetch.fetchesAhead("video/mp4", isSettled = true, isMetered = true)).isTrue()
        assertThat(MediaViewerPrefetch.fetchesAhead("image/jpeg", isSettled = false, isMetered = true)).isTrue()
        assertThat(MediaViewerPrefetch.fetchesAhead("application/pdf", isSettled = false, isMetered = true)).isTrue()
    }

    @Test
    fun `pages that leave the window are let go, the others kept`() {
        assertThat(MediaViewerPrefetch.leaving(previous = setOf(1L, 2L, 3L, 4L, 5L), current = setOf(2L, 3L, 4L, 5L, 6L))).containsExactly(1L)
        assertThat(MediaViewerPrefetch.leaving(previous = emptySet(), current = setOf(1L))).isEmpty()
    }
}
