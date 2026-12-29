/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.appnav.spiral

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralaccount.api.phoneLinkEndText
import io.element.android.libraries.spiralcontacts.api.PhoneLinkEnd
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

class SpiralPhoneLinkNoticeTest : RobolectricTest() {
    private val lifecycleOwner = FakeLifecycleOwner(Lifecycle.State.RESUMED)
    private var notice by mutableStateOf<PhoneLinkNotice?>(null)
    private var tapsUnder = 0

    private fun AndroidComposeUiTest<ComponentActivity>.setScreen() {
        // By hand: the notice goes with its time
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.testTag("screen").fillMaxSize().clickable { tapsUnder++ })
                    PhoneLinkNoticeOver(notice, onDismiss = { if (notice === it) notice = null }, Modifier.align(Alignment.BottomCenter))
                }
            }
        }
        mainClock.advanceTimeByFrame()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.show(end: PhoneLinkEnd) {
        notice = PhoneLinkNotice(end)
        // Its fade is over
        pass(500)
    }

    /** What was written before it is drawn first: with a clock moved by hand nothing else has it seen. */
    private fun AndroidComposeUiTest<ComponentActivity>.pass(millis: Long) {
        waitForIdle()
        mainClock.advanceTimeBy(millis)
        waitForIdle()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.text(end: PhoneLinkEnd) = onNodeWithText(checkNotNull(activity).getString(phoneLinkEndText(end)))

    @Test
    fun `every end is said, over a screen that goes on under it, and goes after its seconds`() = runAndroidComposeUiTest<ComponentActivity> {
        setScreen()
        for (end in PhoneLinkEnd.entries) {
            show(end)
            text(end).assertIsDisplayed()
            onNodeWithTag("screen").performTouchInput { click(topCenter + Offset(0f, 20f)) }
            pass(NOTICE_MILLIS - 1_000)
            text(end).assertIsDisplayed()
            pass(2_000)
            text(end).assertDoesNotExist()
        }
        assertThat(tapsUnder).isEqualTo(PhoneLinkEnd.entries.size)
    }

    @Test
    fun `it can be closed, and doesn't pass while the person is in another app`() = runAndroidComposeUiTest<ComponentActivity> {
        setScreen()
        lifecycleOwner.givenState(Lifecycle.State.STARTED)
        show(PhoneLinkEnd.Expired)
        pass(NOTICE_MILLIS * 5)
        text(PhoneLinkEnd.Expired).assertIsDisplayed()
        lifecycleOwner.givenState(Lifecycle.State.RESUMED)
        pass(NOTICE_MILLIS - 1_000)
        text(PhoneLinkEnd.Expired).assertIsDisplayed()
        onNodeWithContentDescription(checkNotNull(activity).getString(CommonStrings.action_close)).performClick()
        pass(500)
        text(PhoneLinkEnd.Expired).assertDoesNotExist()
    }
}
