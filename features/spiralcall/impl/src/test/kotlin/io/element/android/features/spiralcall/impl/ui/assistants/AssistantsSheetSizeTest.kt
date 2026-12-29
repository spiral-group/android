/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.assistants

import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runAndroidComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What the sheet shows at the height it opens at, before anybody draws it up: the answer's button at every size of phone and text, and the
 * four buttons in one place whatever is said over them.
 */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AssistantsSheetSizeTest : RobolectricTest() {
    @Test
    @Config(qualifiers = "uk-w320dp-h640dp")
    fun `320 dp`() = answersShow(640.dp)

    @Test
    @Config(qualifiers = "uk-w320dp-h640dp")
    fun `320 dp, 200 percent`() = answersShow(640.dp, fontScale = 2f)

    @Test
    @Config(qualifiers = "uk-w360dp-h740dp")
    fun `360 dp`() = answersShow(740.dp)

    @Test
    @Config(qualifiers = "uk-w360dp-h740dp")
    fun `360 dp, 200 percent`() = answersShow(740.dp, fontScale = 2f)

    @Test
    @Config(qualifiers = "uk-w411dp-h891dp")
    fun `411 dp`() = answersShow(891.dp)

    @Test
    @Config(qualifiers = "uk-w411dp-h891dp")
    fun `411 dp, 200 percent`() = answersShow(891.dp, fontScale = 2f)

    @Test
    @Config(qualifiers = "uk-w891dp-h411dp-land")
    fun `on its side`() = answersShow(411.dp)

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `the four buttons stay where they are when the status over them gets longer`() = buttonsStay()

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `nor do they at 200 percent`() {
        RuntimeEnvironment.setFontScale(2f)
        buttonsStay()
    }

    private var page by mutableStateOf(ASSISTANTS_NOT_IN_CALL)

    private fun answersShow(height: Dp, fontScale: Float = 1f) {
        RuntimeEnvironment.setFontScale(fontScale)
        sheet {
            val button = onNodeWithContentDescription(activity!!.getString(SpiralStrings.screen_native_call_assistants_job_translation), useUnmergedTree = true)
            val rest = button.getUnclippedBoundsInRoot()
            assertWithMessage("Start").that(bottom(SpiralStrings.screen_native_call_assistants_start_translation).value).isAtMost(height.value)
            page = ASSISTANTS_TRANSLATING
            waitForIdle()
            assertWithMessage("Stop").that(bottom(SpiralStrings.screen_native_call_assistants_stop_translation).value).isAtMost(height.value)
            page = ASSISTANTS_RECORD_ASKED
            waitForIdle()
            assertWithMessage("Record").that(bottom(SpiralStrings.screen_native_call_assistants_record_confirm_action).value).isAtMost(height.value)
            // Its question is scrolled up to it, not left under the edge
            assertWithMessage("The question").that(bottom(SpiralStrings.screen_native_call_assistants_record_confirm_title).value)
                .isAtMost(top(SpiralStrings.screen_native_call_assistants_record_confirm_action).value)
            // Answered, the sheet is back where it was
            page = ASSISTANTS_NOT_IN_CALL
            waitForIdle()
            assertWithMessage("The buttons").that(button.getUnclippedBoundsInRoot()).isEqualTo(rest)
        }
    }

    private fun buttonsStay() = sheet {
        val before = onNodeWithContentDescription("Recording").getUnclippedBoundsInRoot()
        val long = SpiralStrings.screen_native_call_assistants_status_nothing_to_translate
        for (status in listOf(null, SheetText.of(long), SheetText.of(SpiralStrings.screen_native_call_assistants_status_paused))) {
            page = ASSISTANTS_NOT_IN_CALL.copy(status = status)
            waitForIdle()
            assertWithMessage("$status").that(onNodeWithContentDescription("Recording").getUnclippedBoundsInRoot()).isEqualTo(before)
        }
    }

    private fun sheet(test: AndroidComposeUiTest<ComponentActivity>.() -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        setContent { AssistantsSheet(page, eventSink = {}) }
        waitForIdle()
        test()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.node(@StringRes id: Int) = onNodeWithText(activity!!.getString(id), useUnmergedTree = true)

    private fun AndroidComposeUiTest<ComponentActivity>.bottom(@StringRes id: Int): Dp = node(id).getUnclippedBoundsInRoot().bottom

    private fun AndroidComposeUiTest<ComponentActivity>.top(@StringRes id: Int): Dp = node(id).getUnclippedBoundsInRoot().top
}
