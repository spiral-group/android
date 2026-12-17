/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.designsystem.spiral

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.preferences.DropdownOption
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/** The agent settings' menus at a phone's width: the chosen value is whole at every font size, beside the title or under it. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpiralPreferenceDropdownTest : RobolectricTest() {
    private data class Option(val text: String) : DropdownOption {
        @Composable
        override fun getText(): String = text
    }

    private val english = Option("English")
    private val ukrainian = Option("Ukrainian")
    private val options = persistentListOf(english, ukrainian)

    @Test
    fun `at 100 percent the value sits at the end of the title's line`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(fontScale = 1f)
        val title = boundsOf(TITLE)
        val value = boundsOf(ukrainian.text)
        assertWithMessage("title $title, value $value").that(value.top).isLessThan(title.bottom)
        assertWithMessage("title $title, value $value").that(value.left).isGreaterThan(title.right)
        assertWhole(TITLE, ukrainian.text)
    }

    @Test
    fun `at 200 percent the value goes under the title, whole`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(fontScale = 2f)
        val title = boundsOf(TITLE)
        val value = boundsOf(ukrainian.text)
        assertWithMessage("title $title, value $value").that(value.top).isAtLeast(title.bottom)
        assertWithMessage("title $title, value $value").that(value.left).isEqualTo(title.left)
        assertWhole(TITLE, ukrainian.text)
    }

    @Test
    fun `at 200 percent on 320 dp both stay whole`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(fontScale = 2f, rowWidth = 320)
        assertWhole(TITLE, ukrainian.text)
    }

    @Test
    fun `right to left, the value is left of the title`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(fontScale = 1f, layoutDirection = LayoutDirection.Rtl)
        assertThat(boundsOf(ukrainian.text).right).isLessThan(boundsOf(TITLE).left)
    }

    @Test
    fun `TalkBack meets one row with the title and the value`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(fontScale = 2f)
        onNode(hasClickAction()).assert(hasText(TITLE)).assert(hasText(ukrainian.text))
    }

    @Test
    fun `choosing in the menu picks that option`() = runAndroidComposeUiTest<ComponentActivity> {
        var picked: Option? = null
        setRow(fontScale = 1f, onSelect = { picked = it })
        onNode(hasClickAction()).performClick()
        onNodeWithText(english.text).performClick()
        assertThat(picked).isEqualTo(english)
    }

    @Test
    fun `no value yet is no line of its own, even when the title wraps at 200 percent`() = runAndroidComposeUiTest<ComponentActivity> {
        val longTitle = "Call and summary language"
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                ElementTheme {
                    Column {
                        listOf(null, ukrainian).forEach { selected ->
                            SpiralPreferenceDropdown(
                                title = longTitle,
                                selectedOption = selected,
                                options = options,
                                onSelectOption = {},
                                icon = CompoundIcons.VoiceCall(),
                                modifier = Modifier.width(360.dp).testTag(if (selected == null) "empty" else "chosen"),
                            )
                        }
                    }
                }
            }
        }
        val empty = onNodeWithTag("empty").fetchSemanticsNode().boundsInRoot
        val chosen = onNodeWithTag("chosen").fetchSemanticsNode().boundsInRoot
        assertWithMessage("empty $empty, chosen $chosen").that(empty.height).isLessThan(chosen.height)
        onAllNodesWithText(longTitle, useUnmergedTree = true).fetchSemanticsNodes().forEach { node ->
            val results = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            assertWithMessage("the title is cut").that(results.single().hasVisualOverflow).isFalse()
        }
    }

    @Test
    fun `a disabled row opens no menu`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(fontScale = 1f, enabled = false)
        onNodeWithText(TITLE).performClick()
        waitForIdle()
        onNodeWithText(english.text).assertDoesNotExist()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.boundsOf(text: String): Rect =
        onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun AndroidComposeUiTest<ComponentActivity>.assertWhole(vararg texts: String) = texts.forEach { text ->
        val results = mutableListOf<TextLayoutResult>()
        onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        val layout = results.single()
        assertWithMessage("«$text» is cut").that(layout.hasVisualOverflow || layout.isLineEllipsized(layout.lineCount - 1)).isFalse()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setRow(
        fontScale: Float,
        rowWidth: Int = 360,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        enabled: Boolean = true,
        onSelect: (Option) -> Unit = {},
    ) {
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale),
                LocalLayoutDirection provides layoutDirection,
            ) {
                ElementTheme {
                    SpiralPreferenceDropdown(
                        title = TITLE,
                        selectedOption = ukrainian,
                        options = options,
                        onSelectOption = onSelect,
                        icon = CompoundIcons.VoiceCall(),
                        enabled = enabled,
                        modifier = Modifier.width(rowWidth.dp),
                    )
                }
            }
        }
    }

    private companion object {
        const val TITLE = "Voice language"
    }
}
