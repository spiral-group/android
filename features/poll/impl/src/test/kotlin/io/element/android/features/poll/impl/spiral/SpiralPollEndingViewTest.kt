/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.poll.impl.spiral

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.features.poll.api.pollcontent.PollContentView
import io.element.android.features.poll.api.pollcontent.aPollContentState
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** A poll's End while the person's end is on its way (1.0.5, iOS `PollView` `.disabled(isEnding)`): one end, not a second. */
class SpiralPollEndingViewTest : RobolectricTest() {
    @Test
    fun `End waits while the person's end is on its way`() = runAndroidComposeUiTest<ComponentActivity> {
        showPoll(isEnding = true)
        onNodeWithText(activity!!.getString(CommonStrings.action_end_poll)).assertIsNotEnabled()
    }

    @Test
    fun `End takes a tap otherwise`() = runAndroidComposeUiTest<ComponentActivity> {
        showPoll(isEnding = false)
        onNodeWithText(activity!!.getString(CommonStrings.action_end_poll)).assertIsEnabled()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.showPoll(isEnding: Boolean) {
        val state = aPollContentState(eventId = EventId("\$poll"), isMine = true, isPollEditable = false, isEnding = isEnding)
        setContent { PollContentView(state = state, onSendPollResponse = { _, _ -> }, onEditPoll = {}, onEndPoll = {}) }
    }
}
