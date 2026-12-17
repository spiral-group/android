/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TimelineJumpTest {
    @Test
    fun `only a far jump cuts`() {
        assertThat(TimelineJump.cutTo(100..110, 134)).isNull()
        assertThat(TimelineJump.cutTo(100..110, 135)).isEqualTo(127)
        assertThat(TimelineJump.cutTo(100..110, 105)).isNull()
        assertThat(TimelineJump.cutTo(100..110, 76)).isNull()
        assertThat(TimelineJump.cutTo(100..110, 75)).isEqualTo(83)
        assertThat(TimelineJump.cutTo(100..110, 0)).isEqualTo(8)
    }
}
