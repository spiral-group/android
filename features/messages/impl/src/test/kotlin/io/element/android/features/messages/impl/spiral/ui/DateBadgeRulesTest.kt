/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** W3 § 16: the floating date. */
class DateBadgeRulesTest {
    @Test
    fun `hidden only at the very end of the live timeline`() {
        assertThat(DateBadgeRules.isAtTheEnd(firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 0, isLive = true)).isTrue()
        // Upstream hid it within three rows of the end
        assertThat(DateBadgeRules.isAtTheEnd(firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 12, isLive = true)).isFalse()
        assertThat(DateBadgeRules.isAtTheEnd(firstVisibleItemIndex = 2, firstVisibleItemScrollOffset = 0, isLive = true)).isFalse()
        // A focused timeline has no end that the person is at
        assertThat(DateBadgeRules.isAtTheEnd(firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 0, isLive = false)).isFalse()
    }

    @Test
    fun `the timeline's own scrolls show no date`() {
        assertThat(DateBadgeRules.showsFor(isTimelinesOwnScroll = false)).isTrue()
        assertThat(DateBadgeRules.showsFor(isTimelinesOwnScroll = true)).isFalse()
    }
}
