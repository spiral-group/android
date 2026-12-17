/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class, ExperimentalMaterial3Api::class)

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.Theme
import io.element.android.libraries.matrix.ui.spiral.toWords
import io.element.android.libraries.spiralrules.presence.PresenceText
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import java.time.LocalTime

/** W3 § 14: a direct chat's header line says its person's presence in words; online in the accent, as in Telegram, the rest secondary. */
class SpiralHeaderSubtitlePresenceTest : RobolectricTest() {
    @Test
    fun `the line says online`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { SpiralHeaderSubtitle(HeaderLine.PresenceLine(PresenceText.Online)) }
        onNodeWithText("online").assertIsDisplayed()
    }

    @Test
    fun `the line says when the person was last seen`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { SpiralHeaderSubtitle(HeaderLine.PresenceLine(PresenceText.Recently)) }
        onNodeWithText("last seen recently").assertIsDisplayed()
    }

    @Test
    fun `online is drawn in the accent, readable on the header in light and in dark`() = runAndroidComposeUiTest<ComponentActivity> {
        var theme by mutableStateOf(Theme.Light)
        var accent = Color.Unspecified
        var header = Color.Unspecified
        setContent {
            ElementTheme(theme = theme, applySystemBarsUpdate = false) {
                accent = ElementTheme.colors.textActionAccent
                // The header is a TopAppBar on its default colours
                header = TopAppBarDefaults.topAppBarColors().containerColor
                SpiralHeaderSubtitle(HeaderLine.PresenceLine(PresenceText.Online))
            }
        }
        listOf(Theme.Light, Theme.Dark).forEach { value ->
            theme = value
            waitForIdle()
            assertThat(drawnColour("online")).isEqualTo(accent)
            assertThat(contrast(accent, header)).isAtLeast(4.5f)
        }
    }

    @Test
    fun `every other presence, and the paused agent, stays secondary`() = runAndroidComposeUiTest<ComponentActivity> {
        var text by mutableStateOf<PresenceText>(PresenceText.Recently)
        var words = ""
        var secondary = Color.Unspecified
        setContent {
            ElementTheme {
                secondary = ElementTheme.colors.textSecondary
                words = text.toWords(LocalContext.current)
                SpiralHeaderSubtitle(HeaderLine.PresenceLine(text))
            }
        }
        listOf(
            PresenceText.Recently,
            PresenceText.JustNow,
            PresenceText.MinutesAgo(5),
            PresenceText.YesterdayAt(LocalTime.of(21, 10)),
            PresenceText.WithinWeek,
            PresenceText.Paused,
        ).forEach { value ->
            text = value
            waitForIdle()
            assertThat(drawnColour(words)).isEqualTo(secondary)
        }
    }

    @Test
    fun `a group's member count stays secondary`() = runAndroidComposeUiTest<ComponentActivity> {
        var secondary = Color.Unspecified
        setContent {
            ElementTheme {
                secondary = ElementTheme.colors.textSecondary
                SpiralHeaderSubtitle(HeaderLine.Members(6))
            }
        }
        assertThat(drawnColour("6 Members")).isEqualTo(secondary)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.drawnColour(text: String): Color {
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText(text).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        return layouts.single().layoutInput.style.color
    }

    private fun contrast(a: Color, b: Color): Float {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (light + 0.05f) / (dark + 0.05f)
    }
}
