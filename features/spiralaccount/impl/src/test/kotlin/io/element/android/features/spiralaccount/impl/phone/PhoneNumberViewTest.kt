/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.phone

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
class PhoneNumberViewTest : RobolectricTest() {
    private val events = mutableListOf<PhoneNumberEvent>()
    private var closed = 0

    private fun AndroidComposeUiTest<ComponentActivity>.setView(state: () -> PhoneNumberState) = setContent {
        PhoneNumberView(state = state(), onBackClick = { closed++ })
    }

    private fun AndroidComposeUiTest<ComponentActivity>.string(id: Int) = activity!!.getString(id)

    @Test
    fun `the page closes by itself once the server has no numbers, and not before that is read`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aPhoneNumberState())
        setView { state }
        waitForIdle()
        state = aPhoneNumberState(content = PhoneNumberContent.Failed)
        waitForIdle()
        assertThat(closed).isEqualTo(0)
        state = aPhoneNumberState(content = PhoneNumberContent.NoNumber)
        waitForIdle()
        state = aPhoneNumberState(content = PhoneNumberContent.Gone, problem = PhoneNumberProblem.Failed)
        waitForIdle()
        assertThat(closed).isEqualTo(0)
        state = aPhoneNumberState(content = PhoneNumberContent.Gone)
        waitForIdle()
        assertThat(closed).isEqualTo(1)
    }

    @Test
    fun `the removal asks first, and shows that it is on its way`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aPhoneNumberState(eventSink = { events += it }))
        setView { state }
        onNodeWithText(string(SpiralStrings.screen_phone_number_remove)).performScrollTo().performClick()
        assertThat(events).containsExactly(PhoneNumberEvent.Remove)
        state = state.copy(isConfirmingRemoval = true)
        onNodeWithText(string(SpiralStrings.screen_phone_number_remove_message)).assertIsDisplayed()
        onNode(hasText(string(SpiralStrings.screen_phone_number_remove)) and hasAnyAncestor(isDialog())).performClick()
        assertThat(events.last()).isEqualTo(PhoneNumberEvent.ConfirmRemoval)
        state = state.copy(isConfirmingRemoval = false, isRemoving = true)
        onNodeWithText(string(CommonStrings.common_removing)).assertIsDisplayed()
    }

    @Test
    fun `without a number the page says what it is for and where the code comes, and its button asks once`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aPhoneNumberState(content = PhoneNumberContent.NoNumber, eventSink = { events += it }))
        setView { state }
        onNodeWithText(string(SpiralStrings.screen_phone_number_empty_title)).assertIsDisplayed()
        onNodeWithText(string(SpiralStrings.screen_phone_number_empty_message)).assertIsDisplayed()
        onNodeWithText(string(SpiralStrings.screen_phone_number_empty_footer)).assertIsDisplayed()
        val button = hasText(string(SpiralStrings.screen_phone_number_add)) and hasClickAction()
        onNode(button).performClick()
        assertThat(events).containsExactly(PhoneNumberEvent.OpenPage)
        state = state.copy(isPageOpen = true)
        onNode(button).assertDoesNotExist()
        onNodeWithText(string(CommonStrings.action_continue)).performClick()
        assertThat(events).containsExactly(PhoneNumberEvent.OpenPage, PhoneNumberEvent.OpenPage)
        state = state.copy(isPageOpen = false, isOpeningPage = true)
        onNode(button).assertIsNotEnabled()
    }

    @Test
    fun `a number can be changed on the same page`() = runAndroidComposeUiTest<ComponentActivity> {
        setView { aPhoneNumberState(eventSink = { events += it }) }
        onNodeWithText(string(SpiralStrings.screen_phone_number_change)).performScrollTo().performClick()
        assertThat(events).containsExactly(PhoneNumberEvent.OpenPage)
    }

    @Test
    fun `what went wrong is said, and only a number that wasn't sent can be sent again`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aPhoneNumberState(content = PhoneNumberContent.NoNumber, eventSink = { events += it }))
        setView { state }
        for (problem in PhoneNumberProblem.entries - PhoneNumberProblem.NotFinished) {
            events.clear()
            state = state.copy(problem = problem)
            onNodeWithText(string(phoneNumberProblemText(problem))).assertIsDisplayed()
            onNodeWithText(string(CommonStrings.action_ok)).performClick()
            assertThat(events).containsExactly(PhoneNumberEvent.DismissProblem)
        }
        state = state.copy(problem = PhoneNumberProblem.NotFinished)
        onNodeWithText(string(CommonStrings.action_retry)).performClick()
        assertThat(events.last()).isEqualTo(PhoneNumberEvent.FinishAgain)
    }

    /** With real text, as lines have no real height without it. */
    @Test
    @Config(qualifiers = "w360dp-h1200dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the number and its rows come in where the bars stood`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aPhoneNumberState(content = PhoneNumberContent.Loading))
        setView { state }
        val last = onNodeWithTag(TestTags.spiralPhoneNumberKept.value, useUnmergedTree = true)
        val before = last.getBoundsInRoot()
        onNodeWithContentDescription(string(CommonStrings.common_loading)).assertExists()
        state = aPhoneNumberState()
        waitForIdle()
        assertThat(last.getBoundsInRoot().top.value).isWithin(0.5f).of(before.top.value)
        assertThat(last.getBoundsInRoot().bottom.value).isWithin(0.5f).of(before.bottom.value)
    }

    @Test
    fun `the switch says who finds the person, as it was left`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aPhoneNumberState(eventSink = { events += it }))
        setView { state }
        onNodeWithText(string(SpiralStrings.screen_phone_number_findable_on_footer)).assertIsDisplayed()
        onNodeWithText(string(SpiralStrings.screen_phone_number_findable_title)).performClick()
        assertThat(events).containsExactly(PhoneNumberEvent.SetFindable(false))
        state = state.copy(problem = PhoneNumberProblem.NotSaved)
        onNodeWithText(string(SpiralStrings.screen_phone_number_save_failed)).assertIsDisplayed()
        state = state.copy(problem = null)
        state = state.copy(isFindable = false)
        onNodeWithText(string(SpiralStrings.screen_phone_number_findable_off_footer)).assertIsDisplayed()
    }
}
