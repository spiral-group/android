/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

class StartStoryGestureTest {
    @Test
    fun `the leading third goes back, the rest goes on`() {
        assertThat(step(x = 0.dp)).isEqualTo(-1)
        assertThat(step(x = 99.dp)).isEqualTo(-1)
        assertThat(step(x = 100.dp)).isEqualTo(1)
        assertThat(step(x = 300.dp)).isEqualTo(1)
    }

    @Test
    fun `the leading third is the right one in a right-to-left language`() {
        assertThat(step(x = 300.dp, isRtl = true)).isEqualTo(-1)
        assertThat(step(x = 201.dp, isRtl = true)).isEqualTo(-1)
        assertThat(step(x = 199.dp, isRtl = true)).isEqualTo(1)
        assertThat(step(x = 0.dp, isRtl = true)).isEqualTo(1)
    }

    @Test
    fun `a hold is no tap`() {
        assertThat(step(durationMillis = 249)).isEqualTo(1)
        assertThat(step(durationMillis = 250)).isNull()
        assertThat(step(durationMillis = 3000)).isNull()
        assertThat(StartStoryGesture.holdDelay).isLessThan(StartStoryGesture.tapTimeout)
    }

    @Test
    fun `a drag is no tap, on either axis and in either direction`() {
        assertThat(step(movedX = 19.dp, movedY = (-19).dp)).isEqualTo(1)
        listOf(20.dp, (-20).dp).forEach { moved ->
            assertThat(step(movedX = moved)).isNull()
            assertThat(step(movedY = moved)).isNull()
        }
    }

    @Test
    fun `the stories wrap both ways`() {
        assertThat(wrappedIndex(4, 4)).isEqualTo(0)
        assertThat(wrappedIndex(-1, 4)).isEqualTo(3)
        assertThat(wrappedIndex(2, 4)).isEqualTo(2)
    }

    private fun step(
        durationMillis: Int = 100,
        movedX: Dp = 0.dp,
        movedY: Dp = 0.dp,
        x: Dp = 200.dp,
        isRtl: Boolean = false,
    ) = StartStoryGesture.step(
        duration = durationMillis.milliseconds,
        movedX = movedX,
        movedY = movedY,
        x = x,
        width = 300.dp,
        isRtl = isRtl,
    )
}
