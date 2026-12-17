/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralPostTimeline
import org.junit.Test

/** What the factory gives each kind of timeline: the catalogue's page one live app, every other timeline the phone's budget (I7 row 13). */
class SpiralPostTimelineCapTest {
    @Test
    fun `the catalogue's page runs one post, whatever the phone could run`() {
        assertThat(maxLiveFor(SpiralPostTimeline.Cap.One, phone = 6)).isEqualTo(1)
    }

    @Test
    fun `a room runs as many posts as the phone's budget`() {
        assertThat(maxLiveFor(SpiralPostTimeline.Cap.Phone, phone = 6)).isEqualTo(6)
        assertThat(maxLiveFor(SpiralPostTimeline.Cap.Phone, phone = 2)).isEqualTo(2)
    }
}
