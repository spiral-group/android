/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import android.content.Context
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The service's question about a screen reader's scroll, with the phone's own answer to whether TalkBack explores by touch. */
class SpiralPostReaderScrollTest : RobolectricTest() {
    private val accessibility = ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java)

    private fun scrollCounts(isOnReaderFocus: Boolean) = SpiralPostTouchAdmission.readerAction(
        action = AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
        accessibility = accessibility,
        isOnReaderFocus = isOnReaderFocus,
        isLive = true,
        bound = 3,
        isShown = true,
        isHung = false,
    ).activates

    @Test
    fun `with TalkBack on, the page scrolled on as it reads is no touch, the reader's own slider step is`() {
        shadowOf(accessibility).setTouchExplorationEnabled(true)
        assertThat(scrollCounts(isOnReaderFocus = false)).isFalse()
        assertThat(scrollCounts(isOnReaderFocus = true)).isTrue()
    }

    @Test
    fun `with no service exploring by touch (Switch Access, Voice Access), every scroll is the person's`() {
        shadowOf(accessibility).setTouchExplorationEnabled(false)
        assertThat(scrollCounts(isOnReaderFocus = false)).isTrue()
    }
}
