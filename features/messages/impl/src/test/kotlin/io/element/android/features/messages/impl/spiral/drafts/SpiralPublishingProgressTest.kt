/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.spiral.drafts

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.pressBackKey
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test

class SpiralPublishingProgressTest : RobolectricTest() {
    @Test
    fun `while a draft is sent Back doesn't leave the chat, and afterwards it does`() = runAndroidComposeUiTest {
        var isSending by mutableStateOf(true)
        var backs = 0
        setSafeContent {
            BackHandler { backs++ }
            SpiralPublishingProgress(isShown = isSending)
        }
        onNodeWithText(activity!!.getString(SpiralStrings.screen_room_interactive_draft_publishing)).assertExists()

        pressBackKey()
        waitForIdle()
        assertThat(backs).isEqualTo(0)

        isSending = false
        waitForIdle()
        pressBackKey()
        waitForIdle()
        assertThat(backs).isEqualTo(1)
    }
}
