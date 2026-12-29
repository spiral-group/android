/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.callstab.impl.list

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.callstab.impl.aCall
import io.element.android.features.callstab.impl.aCallRowState
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The right side of a row (operator, 2026-12-23, `DESIGNS/calls-row-1.0.5.md`), on a phone 360 dp wide. */
@Config(qualifiers = "w360dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CallRowLayoutTest : RobolectricTest() {
    private val long = aCallRowState(name = "Anastasiia-Oleksandra Kovalchuk-Hryhorenko", count = 12, time = "28.12")
    private val missedGroup = aCallRowState(
        name = "Design",
        call = aCall(SpiralCall.Outcome.Group(36_610, isOwnJoined = false), isMissed = true),
        time = "28.12",
    )

    private fun AndroidComposeUiTest<ComponentActivity>.setRow(row: CallRowState, direction: LayoutDirection = LayoutDirection.Ltr) = setContent {
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            Box(Modifier.testTag("row")) { CallRowContent(row) { Box(Modifier.size(24.dp).testTag("icon")) } }
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.text(text: String) = onNode(hasText(text, substring = true))
    private val SemanticsNodeInteraction.bounds get() = getBoundsInRoot()
    private val DpRect.middle get() = (top.value + bottom.value) / 2

    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
        return results.single()
    }

    @Test
    fun `the time and the button stand close together on the row's centre line`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(aCallRowState(time = "28.12"))
        val row = onNodeWithTag("row").bounds
        val time = text("28.12").bounds
        val icon = onNodeWithTag("icon").bounds
        assertThat((row.bottom - row.top).value).isWithin(0.5f).of(72f)
        assertThat(time.middle).isWithin(1f).of(row.middle)
        assertThat(icon.middle).isWithin(1f).of(row.middle)
        assertThat((row.right - icon.right).value).isWithin(0.5f).of(14f)
        assertThat((row.right - time.right).value).isWithin(0.5f).of(44f)
    }

    @Test
    fun `from right to left they stand at the left`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(aCallRowState(time = "28.12"), LayoutDirection.Rtl)
        assertThat(onNodeWithTag("icon").bounds.left.value).isWithin(0.5f).of(14f)
        assertThat(text("28.12").bounds.left.value).isWithin(0.5f).of(44f)
    }

    @Test
    fun `the name gives way, the count and the time are whole`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(long)
        assertThat(text("Anastasiia").textLayout().isLineEllipsized(0)).isTrue()
        listOf("(12)", "28.12").forEach { whole ->
            val layout = text(whole).textLayout()
            assertWithMessage(whole).that(layout.hasVisualOverflow).isFalse()
            assertWithMessage(whole).that(layout.lineCount).isEqualTo(1)
        }
        assertThat(text("(12)").bounds.right).isAtMost(text("28.12").bounds.left - 7.5.dp)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun `a second line of words takes the length whole, and the row's sides stay in its middle`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(missedGroup)
        val layout = text("Missed group call").textLayout()
        assertThat(layout.lineCount).isEqualTo(2)
        assertThat(layout.hasVisualOverflow).isFalse()
        assertThat(layout.layoutInput.text.text.substring(layout.getLineStart(1))).isEqualTo("call\u00A0·\u00A010h\u00A010m")
        val row = onNodeWithTag("row").bounds
        assertThat((row.bottom - row.top).value).isGreaterThan(72f)
        assertThat(text("28.12").bounds.middle).isWithin(1f).of(row.middle)
        assertThat(onNodeWithTag("icon").bounds.middle).isWithin(1f).of(row.middle)
    }

    @Test
    fun `an outgoing call has an arrow in the margin, and its words begin where an incoming call's do`() {
        fun drawn(row: CallRowState, block: AndroidComposeUiTest<ComponentActivity>.() -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
            setRow(row)
            block()
        }
        val outgoing = SpiralCall.Direction.Outgoing
        var start = 0f
        drawn(aCallRowState(call = aCall(SpiralCall.Outcome.Answered(60)))) {
            assertThat(onAllNodesWithTag(TestTags.spiralCallsRowOutgoing.value).fetchSemanticsNodes()).isEmpty()
            start = text("Olena").bounds.left.value
        }
        listOf(SpiralCall.Outcome.Answered(60), SpiralCall.Outcome.Cancelled, SpiralCall.Outcome.Declined(isByMe = false)).forEach { outcome ->
            drawn(aCallRowState(call = aCall(outcome, direction = outgoing))) {
                assertWithMessage("$outcome").that(onNodeWithTag(TestTags.spiralCallsRowOutgoing.value).bounds.right.value).isAtMost(16f)
                assertWithMessage("$outcome").that(text("Olena").bounds.left.value).isEqualTo(start)
            }
        }
        // No words of a group's call, or of one that ended, say who rang
        listOf(SpiralCall.Outcome.Group(60, isOwnJoined = true), SpiralCall.Outcome.Ended).forEach { outcome ->
            drawn(aCallRowState(call = aCall(outcome, direction = outgoing))) {
                assertWithMessage("$outcome").that(onAllNodesWithTag(TestTags.spiralCallsRowOutgoing.value).fetchSemanticsNodes()).isEmpty()
            }
        }
    }

    @Test
    @Config(fontScale = 1.5f)
    fun `with large text the time goes under the call's line`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(long)
        val time = text("28.12").bounds
        val words = text("Missed call").bounds
        assertThat(time.top).isAtLeast(words.bottom)
        assertThat(time.left).isLessThan(words.right)
    }

    @Test
    fun `a finger has 48 dp around the button, and what is beside them calls`() {
        // From the row's end, in dp: the icon's middle is at 26
        mapOf(3 to "chat", 26 to "chat", 49 to "chat", 52 to "call").forEach { (fromEnd, expected) ->
            runAndroidComposeUiTest<ComponentActivity> {
                val done = mutableListOf<String>()
                setContent {
                    CallRowView(
                        row = long,
                        isSelecting = false,
                        isSelected = false,
                        onClick = { done += "call" },
                        onLongClick = {},
                        onCallBack = {},
                        onOpenChat = { done += "chat" },
                        onDelete = {},
                    )
                }
                onNodeWithTag(TestTags.spiralCallsRow.value).performTouchInput { click(Offset(width - fromEnd * density, centerY)) }
                waitForIdle()
                assertWithMessage("$fromEnd dp from the end").that(done).containsExactly(expected)
            }
        }
    }
}
