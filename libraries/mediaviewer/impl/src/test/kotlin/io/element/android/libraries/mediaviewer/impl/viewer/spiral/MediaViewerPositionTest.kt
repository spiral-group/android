/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MediaViewerPositionTest {
    // The viewer's list is newest first: index 0 is the newest.
    private val m = true
    private val loader = false

    @Test
    fun `the newest media is the last one and the oldest the first`() {
        val list = listOf(m, m, m)
        assertThat(MediaViewerPosition.of(list, 0)).isEqualTo(MediaViewerPosition(3, 3))
        assertThat(MediaViewerPosition.of(list, 1)).isEqualTo(MediaViewerPosition(2, 3))
        assertThat(MediaViewerPosition.of(list, 2)).isEqualTo(MediaViewerPosition(1, 3))
    }

    @Test
    fun `loaders at either end count for nothing`() {
        val list = listOf(loader, m, m, m, loader)
        assertThat(MediaViewerPosition.of(list, 1)).isEqualTo(MediaViewerPosition(3, 3))
        assertThat(MediaViewerPosition.of(list, 3)).isEqualTo(MediaViewerPosition(1, 3))
        assertThat(MediaViewerPosition.of(listOf(loader, m, m), 2)).isEqualTo(MediaViewerPosition(1, 2))
        assertThat(MediaViewerPosition.of(listOf(m, m, loader), 0)).isEqualTo(MediaViewerPosition(2, 2))
    }

    @Test
    fun `a loading page has no position`() {
        assertThat(MediaViewerPosition.of(listOf(loader, m), 0)).isNull()
        assertThat(MediaViewerPosition.of(listOf(m), 3)).isNull()
        assertThat(MediaViewerPosition.of(emptyList(), 0)).isNull()
    }

    @Test
    fun `the layout direction is not an input, so right to left counts the same`() {
        // The pager mirrors the order on screen; the numbers come from the list alone (W10 § 6.1).
        val list = listOf(m, m, m, m)
        val numbers = list.indices.map { MediaViewerPosition.of(list, it)!!.number }
        assertThat(numbers).containsExactly(4, 3, 2, 1).inOrder()
    }
}
