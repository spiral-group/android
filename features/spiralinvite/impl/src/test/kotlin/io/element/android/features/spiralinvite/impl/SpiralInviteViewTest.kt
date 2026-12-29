/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.spiralinvite.impl

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config

/** A16-6: the link is shown and shared only once it is read and checked; an exhausted one is shown, not shared. */
@Config(qualifiers = "h1600dp")
class SpiralInviteViewTest : RobolectricTest() {
    @Test
    fun `Share hands over the share message with the link`() = runAndroidComposeUiTest<ComponentActivity> {
        val shared = mutableListOf<String>()
        setContent { SpiralInviteView(aSpiralInviteState(), onShare = { shared += it }, onOpenUser = {}, onEveryoneClick = {}, onBackClick = {}) }
        onNodeWithTag(TestTags.spiralInviteShare.value).performClick()
        assertThat(shared).containsExactly("Join me on Spiral — https://spiral.md/join/Qz8Hf72Kd91")
    }

    @Test
    fun `in a build with the App Clip, the share message's second line is its link for an iPhone`() = runAndroidComposeUiTest<ComponentActivity> {
        val shared = mutableListOf<String>()
        val clip = "https://appclip.apple.com/id?p=com.veruslogistics.messenger.Clip&invite=Qz8Hf72Kd91"
        val link = InviteLink("https://spiral.md/join/Qz8Hf72Kd91", used = 3, maxUses = 10, appClipUrl = clip)
        setContent { SpiralInviteView(aSpiralInviteState(link = link), onShare = { shared += it }, onOpenUser = {}, onEveryoneClick = {}, onBackClick = {}) }
        onNodeWithTag(TestTags.spiralInviteShare.value).performClick()
        assertThat(shared).containsExactly("Join me on Spiral — https://spiral.md/join/Qz8Hf72Kd91\nOn iPhone: $clip")
    }

    @Test
    fun `while the link is read, and after a failed read, no link is shown and nothing can be shared or copied`() = runAndroidComposeUiTest<ComponentActivity> {
        val state = androidx.compose.runtime.mutableStateOf(aSpiralInviteState(link = null, isLoading = true))
        setContent { SpiralInviteView(state.value, onShare = {}, onOpenUser = {}, onEveryoneClick = {}, onBackClick = {}) }
        onNodeWithTag(TestTags.spiralInviteLink.value).assertDoesNotExist()
        onNodeWithTag(TestTags.spiralInviteShare.value).assertIsNotEnabled()
        onNodeWithTag(TestTags.spiralInviteCopy.value).assertIsNotEnabled()
        state.value = aSpiralInviteState(link = null, isLoading = false, isFailed = true)
        waitForIdle()
        onNodeWithTag(TestTags.spiralInviteLink.value).assertDoesNotExist()
        onNodeWithTag(TestTags.spiralInviteShare.value).assertDoesNotExist()
        onNodeWithText("Retry").assertExists()
    }

    @Test
    fun `a link put back to its limit after more came reads as a full one`() = runAndroidComposeUiTest<ComponentActivity> {
        val people = List(23) { personOf(personId(it)) }
        setContent {
            SpiralInviteView(
                aSpiralInviteState(link = InviteLink("https://spiral.md/join/Qz8Hf72Kd91", used = 23, maxUses = 23), joined = people),
                onShare = { error("shared") },
                onOpenUser = {},
                onEveryoneClick = {},
                onBackClick = {},
            )
        }
        onNodeWithText("Invited 23 of 23").assertExists()
        onNodeWithText("All 23 invitations have been used.", substring = true).assertExists()
        onNodeWithText("All invitations used").assertIsNotEnabled()
        onNodeWithText("Invite").assertDoesNotExist()
        onNodeWithText("Taken").assertDoesNotExist()
        assertThat(onAllNodesWithTag(INVITE_SEAT_DISC_TAG, useUnmergedTree = true).fetchSemanticsNodes()).hasSize(23)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun `with ten seats Spark stands over the link however little room there is`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { SpiralInviteView(aSpiralInviteState(), onShare = {}, onOpenUser = {}, onEveryoneClick = {}, onBackClick = {}) }
        onNodeWithTag(INVITE_SPARK_TAG, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `an exhausted link is shown, never shared`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            SpiralInviteView(
                aSpiralInviteState(link = InviteLink("https://spiral.md/join/Qz8Hf72Kd91", used = 10, maxUses = 10)),
                onShare = { error("shared") },
                onOpenUser = {},
                onEveryoneClick = {},
                onBackClick = {},
            )
        }
        onNodeWithTag(TestTags.spiralInviteCopy.value).assertIsNotEnabled()
        onNodeWithText("All invitations used").assertIsNotEnabled()
    }
}
