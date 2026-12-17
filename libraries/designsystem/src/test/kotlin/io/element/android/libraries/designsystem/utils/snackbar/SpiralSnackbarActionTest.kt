/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.utils.snackbar

import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** A message with an action, as a screen reader meets it: announced, its action and close reachable as buttons, kept until acted on. */
@OptIn(ExperimentalTestApi::class)
class SpiralSnackbarActionTest : RobolectricTest() {
    @Test
    fun `an indefinite message with an action and a close is announced, stays, and its buttons are reachable and run`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val dispatcher = SnackbarDispatcher()
            var acted = 0
            dispatcher.post(
                SnackbarMessage(
                    messageResId = CommonStrings.common_error,
                    duration = SnackbarDuration.Indefinite,
                    actionResId = CommonStrings.action_retry,
                    action = { acted++ },
                    withDismissAction = true,
                )
            )
            mainClock.autoAdvance = false
            setContent {
                CompositionLocalProvider(LocalSnackbarDispatcher provides dispatcher) {
                    val message = dispatcher.collectSnackbarMessageAsState().value
                    SnackbarHost(rememberSnackbarHostState(message))
                }
            }
            mainClock.advanceTimeBy(120_000)
            val retry = activity!!.getString(CommonStrings.action_retry)
            val close = activity!!.getString(CommonStrings.action_close)

            // Still up two minutes on, announced as it comes
            onNode(hasText(activity!!.getString(CommonStrings.common_error))).assertExists()
            onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion), useUnmergedTree = true).assertExists()
            // Each a button of its own, named
            onNode(hasText(retry) and hasClickAction()).assertExists()
            onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(close)) and hasClickAction())
                .assertExists()
            onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button) and hasText(retry))
                .assertExists()

            onNode(hasText(retry) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
            mainClock.advanceTimeBy(1_000)
            assertThat(acted).isEqualTo(1)
        }

    @Test
    fun `its close dismisses it without the action`() = runAndroidComposeUiTest<ComponentActivity> {
        val dispatcher = SnackbarDispatcher()
        var acted = 0
        dispatcher.post(
            SnackbarMessage(
                messageResId = CommonStrings.common_error,
                duration = SnackbarDuration.Indefinite,
                actionResId = CommonStrings.action_retry,
                action = { acted++ },
                withDismissAction = true,
            )
        )
        setContent {
            CompositionLocalProvider(LocalSnackbarDispatcher provides dispatcher) {
                val message = dispatcher.collectSnackbarMessageAsState().value
                SnackbarHost(rememberSnackbarHostState(message))
            }
        }
        waitForIdle()
        val close = activity!!.getString(CommonStrings.action_close)
        onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(close)) and hasClickAction())
            .assertHasClickAction()
            .performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()

        assertThat(acted).isEqualTo(0)
        assertThat(dispatcher.collectSnackbarMessageValue()).isNull()
    }

    private fun SnackbarDispatcher.collectSnackbarMessageValue() =
        (snackbarMessage as kotlinx.coroutines.flow.StateFlow<SnackbarMessage?>).value
}
