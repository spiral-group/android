/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.verification

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
class VerificationViewTest : RobolectricTest() {
    private val seven = persistentListOf(
        VerificationEmoji("🐶", null, "Dog"),
        VerificationEmoji("🐱", null, "Cat"),
        VerificationEmoji("🦁", null, "Lion"),
        VerificationEmoji("🐎", null, "Horse"),
        VerificationEmoji("🦄", null, "Unicorn"),
        VerificationEmoji("🐷", null, "Pig"),
        VerificationEmoji("🐘", null, "Elephant"),
    )

    /** The smallest phone the previews draw (320 dp wide), short, at 200 %: «They match» only after the last of the seven. */
    @Test
    @Config(qualifiers = "w320dp-h568dp")
    fun `They match comes after all seven emojis, on a small phone in a large font`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                VerificationView(state = aVerificationState(VerificationStep.Review(seven)), onBackClick = {})
            }
        }
        // The button, not the measured-only copy that keeps the bottom's height
        val match = onNode(hasText("They match") and hasClickAction()).getUnclippedBoundsInRoot()
        seven.forEach { emoji ->
            val name = onNodeWithText(emoji.wireName, useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertThat(match.top).isAtLeast(name.bottom)
        }
    }

    /** The requester's ID is drawn and read as it is: left to right on an RTL screen, no control characters for TalkBack. */
    @Test
    fun `the requester's ID is the bare ID, left to right on a right-to-left screen`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                VerificationView(
                    state = aVerificationState(VerificationStep.Waiting, requester = VerificationRequester("@bob:spiral.md", deviceId = "ABCDEF")),
                    onBackClick = {},
                )
            }
        }
        val results = mutableListOf<TextLayoutResult>()
        onNodeWithText("@bob:spiral.md", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        assertThat(results.single().getBoundingBox(0).left).isLessThan(results.single().getBoundingBox(1).left)
        onNodeWithText("ABCDEF", useUnmergedTree = true).assertExists()
    }
}
