/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiral.timeline.BubbleLayout.Sender
import org.junit.Test

class BubbleLayoutTest {
    @Test
    fun `a group room shows the name above the first bubble and the avatar beside the last`() {
        val shown = GroupPosition.entries.associateWith { BubbleLayout.sender(it, isMine = false, isDm = false) }
        assertThat(shown).isEqualTo(
            mapOf(
                GroupPosition.Single to Sender(showsName = true, showsAvatar = true, hasAvatarColumn = true),
                GroupPosition.First to Sender(showsName = true, showsAvatar = false, hasAvatarColumn = true),
                GroupPosition.Middle to Sender(showsName = false, showsAvatar = false, hasAvatarColumn = true),
                GroupPosition.Last to Sender(showsName = false, showsAvatar = true, hasAvatarColumn = true),
            )
        )
    }

    @Test
    fun `a DM and my own bubbles show no sender and keep no column`() {
        val none = Sender(showsName = false, showsAvatar = false, hasAvatarColumn = false)
        for (position in GroupPosition.entries) {
            assertThat(BubbleLayout.sender(position, isMine = false, isDm = true)).isEqualTo(none)
            assertThat(BubbleLayout.sender(position, isMine = true, isDm = false)).isEqualTo(none)
        }
    }

    @Test
    fun `8 above a group and 2 between its bubbles`() {
        val gaps = GroupPosition.entries.associateWith { BubbleLayout.topGap(it) + BubbleLayout.ROW_GAP }
        assertThat(gaps).isEqualTo(
            mapOf(GroupPosition.Single to 10, GroupPosition.First to 10, GroupPosition.Middle to 2, GroupPosition.Last to 2)
        )
    }

    @Test
    fun `the small corner is at the sender's side, bottom, and a card has none`() {
        assertThat(BubbleLayout.corners(isMine = true, isCard = false)).isEqualTo(BubbleLayout.Corners(18, 18, 6, 18))
        assertThat(BubbleLayout.corners(isMine = false, isCard = false)).isEqualTo(BubbleLayout.Corners(18, 18, 18, 6))
        assertThat(BubbleLayout.corners(isMine = true, isCard = true)).isEqualTo(BubbleLayout.Corners(24, 24, 24, 24))
    }

    @Test
    fun `a picture is drawn between 100 and 300 high, never higher than it is`() {
        val heights = listOf(null, 0, -5, 40, 99, 100, 180, 300, 301, 4000).associateWith { MediaFrame.maxHeight(it) }
        assertThat(heights).isEqualTo(
            mapOf(null to 300, 0 to 300, -5 to 300, 40 to 100, 99 to 100, 100 to 100, 180 to 180, 300 to 300, 301 to 300, 4000 to 300)
        )
    }

    @Test
    fun `a picture without a ratio is a square of 100, one with a ratio keeps it`() {
        assertThat(MediaFrame.of(aspectRatio = null, declaredHeight = 600)).isEqualTo(MediaFrame.Frame(1f, 100))
        assertThat(MediaFrame.of(aspectRatio = 0f, declaredHeight = null)).isEqualTo(MediaFrame.Frame(1f, 100))
        assertThat(MediaFrame.of(aspectRatio = 1.5f, declaredHeight = 600)).isEqualTo(MediaFrame.Frame(1.5f, 300))
        assertThat(MediaFrame.of(aspectRatio = 0.75f, declaredHeight = 40)).isEqualTo(MediaFrame.Frame(0.75f, 100))
    }
}
