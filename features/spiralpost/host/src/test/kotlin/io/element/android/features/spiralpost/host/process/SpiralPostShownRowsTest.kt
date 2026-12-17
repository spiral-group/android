/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** Which of a slot's rows the app shows: kept for the slot, so the page attached after a crash or a remount starts with them. */
class SpiralPostShownRowsTest : RobolectricTest() {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun `the rows the app shows reach the slot's page, and the next page attached in its place starts with them`() {
        val shown = SpiralPostShownRows()
        val first = SpiralPostWebView(context)
        shown.view = first
        assertThat(first.shownRows).isEqualTo(ALL_ROWS)
        shown.rows = 120 until 400
        assertThat(first.shownRows).isEqualTo(120 until 400)
        // The page went (a crash, a remount): the new one is kept to the same rows before anything is said again
        val next = SpiralPostWebView(context)
        shown.view = next
        assertThat(next.shownRows).isEqualTo(120 until 400)
        shown.rows = ALL_ROWS
        assertThat(next.shownRows).isEqualTo(ALL_ROWS)
    }
}
