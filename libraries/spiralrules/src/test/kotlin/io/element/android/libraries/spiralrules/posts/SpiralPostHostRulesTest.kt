/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.posts

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** The host's pure rules (W9 § 4.2, § 4.5, § 4.7, § 8.7): who runs, for how long it waits, what counts as seen and as blank. */
class SpiralPostHostRulesTest {
    private val gb = 1L shl 30

    @Test
    fun `how many posts run at once follows the phone's memory`() {
        // The advertised size, API 34+: the table's thresholds as they are
        assertThat(SpiralPostLive.maxLive(isLowRam = false, advertisedBytes = 3 * gb, totalBytes = 3 * gb)).isEqualTo(1)
        assertThat(SpiralPostLive.maxLive(isLowRam = false, advertisedBytes = 4 * gb, totalBytes = 4 * gb)).isEqualTo(2)
        assertThat(SpiralPostLive.maxLive(isLowRam = false, advertisedBytes = 6 * gb, totalBytes = 6 * gb)).isEqualTo(4)
        assertThat(SpiralPostLive.maxLive(isLowRam = false, advertisedBytes = 8 * gb, totalBytes = 8 * gb)).isEqualTo(6)
        assertThat(SpiralPostLive.maxLive(isLowRam = false, advertisedBytes = 16 * gb, totalBytes = 16 * gb)).isEqualTo(6)
        // A low-RAM phone runs one whatever it has
        assertThat(SpiralPostLive.maxLive(isLowRam = true, advertisedBytes = 8 * gb, totalBytes = 8 * gb)).isEqualTo(1)
    }

    @Test
    fun `totalMem is compared to nine tenths of each threshold`() {
        // A "6 GB" phone reports about 5.5 GB; it is still a 6 GB phone
        assertThat(SpiralPostLive.maxLive(isLowRam = false, advertisedBytes = null, totalBytes = 55 * gb / 10)).isEqualTo(4)
        assertThat(SpiralPostLive.maxLive(isLowRam = false, advertisedBytes = null, totalBytes = 53 * gb / 10)).isEqualTo(2)
        assertThat(SpiralPostLive.maxLive(isLowRam = false, advertisedBytes = null, totalBytes = 37 * gb / 10)).isEqualTo(2)
        assertThat(SpiralPostLive.maxLive(isLowRam = false, advertisedBytes = null, totalBytes = 35 * gb / 10)).isEqualTo(1)
        assertThat(SpiralPostLive.maxLive(isLowRam = false, advertisedBytes = null, totalBytes = 73 * gb / 10)).isEqualTo(6)
    }

    @Test
    fun `a failure waits 2, 4, 8, 16, 32 then 60 seconds`() {
        assertThat((1..8).map { SpiralPostBackoff.delayMillis(it) })
            .containsExactly(2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L, 60_000L)
            .inOrder()
        assertThat(SpiralPostBackoff.delayMillis(0)).isEqualTo(0L)
    }

    @Test
    fun `an app nobody sees gives way to any newcomer in sight`() {
        val holders = listOf(SpiralPostRoom.Holder("a", seen = 0.0, wantedAt = 10), SpiralPostRoom.Holder("b", seen = 1.0, wantedAt = 1))
        assertThat(SpiralPostRoom.victim(holders, newcomerSeen = 0.05)).isEqualTo("a")
        // Unseen itself, the newcomer takes nothing
        assertThat(SpiralPostRoom.victim(holders, newcomerSeen = 0.0)).isNull()
    }

    @Test
    fun `a seen app gives way only to a newcomer seen at least 0_2 more`() {
        val holders = listOf(SpiralPostRoom.Holder("a", seen = 0.3, wantedAt = 1))
        assertThat(SpiralPostRoom.victim(holders, newcomerSeen = 0.49)).isNull()
        assertThat(SpiralPostRoom.victim(holders, newcomerSeen = 0.5)).isEqualTo("a")
    }

    @Test
    fun `among the equally unseen the one wanted longest ago goes`() {
        val holders = listOf(
            SpiralPostRoom.Holder("recent", seen = 0.0, wantedAt = 50),
            SpiralPostRoom.Holder("old", seen = 0.0, wantedAt = 5),
            SpiralPostRoom.Holder("middle", seen = 0.0, wantedAt = 20),
        )
        assertThat(SpiralPostRoom.victim(holders, newcomerSeen = 1.0)).isEqualTo("old")
    }

    @Test
    fun `tap to open takes the least seen whatever the margin`() {
        val holders = listOf(SpiralPostRoom.Holder("a", seen = 1.0, wantedAt = 1), SpiralPostRoom.Holder("b", seen = 0.9, wantedAt = 2))
        assertThat(SpiralPostRoom.victim(holders, newcomerSeen = 0.4)).isNull()
        assertThat(SpiralPostRoom.victim(holders, newcomerSeen = 0.4, isTapToOpen = true)).isEqualTo("b")
        assertThat(SpiralPostRoom.victim(emptyList<SpiralPostRoom.Holder<String>>(), newcomerSeen = 1.0, isTapToOpen = true)).isNull()
    }

    @Test
    fun `the seen fraction is the part of the row inside the window`() {
        assertThat(SpiralPostVisibility.fraction(visibleHeight = 50, height = 200, isShown = true)).isEqualTo(0.25)
        assertThat(SpiralPostVisibility.fraction(visibleHeight = 200, height = 200, isShown = true)).isEqualTo(1.0)
        // Attached is not seen; nor is a row with no height yet
        assertThat(SpiralPostVisibility.fraction(visibleHeight = 200, height = 200, isShown = false)).isEqualTo(0.0)
        assertThat(SpiralPostVisibility.fraction(visibleHeight = 0, height = 0, isShown = true)).isEqualTo(0.0)
        // Bounds from a moving list can overshoot by a pixel: never more than all of it, never less than nothing
        assertThat(SpiralPostVisibility.fraction(visibleHeight = 201, height = 200, isShown = true)).isEqualTo(1.0)
        assertThat(SpiralPostVisibility.fraction(visibleHeight = -3, height = 200, isShown = true)).isEqualTo(0.0)
    }

    @Test
    fun `a picture is blank when every channel spans at most 8 on its 16 by 16 reduction`() {
        val flat = IntArray(256) { argb(255, 30, 30, 30) }
        assertThat(SpiralPostPicture.isBlank(flat)).isTrue()
        val almost = flat.copyOf().also { it[17] = argb(255, 38, 22, 30) }
        assertThat(SpiralPostPicture.isBlank(almost)).isTrue()
        val drawn = flat.copyOf().also { it[17] = argb(255, 39, 30, 30) }
        assertThat(SpiralPostPicture.isBlank(drawn)).isFalse()
        // Transparent corners over a drawn post are content too
        val alpha = flat.copyOf().also { it[0] = argb(0, 30, 30, 30) }
        assertThat(SpiralPostPicture.isBlank(alpha)).isFalse()
    }

    @Test
    fun `a picture is taken only of a row at least half seen, at most 2 pixels per dp`() {
        assertThat(SpiralPostPicture.mayTake(seen = 0.49)).isFalse()
        assertThat(SpiralPostPicture.mayTake(seen = 0.5)).isTrue()
        assertThat(SpiralPostPicture.scale(density = 3.5f)).isEqualTo(2f / 3.5f)
        assertThat(SpiralPostPicture.scale(density = 2f)).isEqualTo(1f)
        assertThat(SpiralPostPicture.scale(density = 1.5f)).isEqualTo(1f)
    }

    private fun argb(a: Int, r: Int, g: Int, b: Int) = a shl 24 or (r shl 16) or (g shl 8) or b
}
