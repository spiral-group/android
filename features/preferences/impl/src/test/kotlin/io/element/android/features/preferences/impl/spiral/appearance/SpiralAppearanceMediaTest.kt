/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.preferences.impl.spiral.appearance

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.Theme
import io.element.android.features.preferences.impl.R
import io.element.android.features.preferences.impl.media.aMediaSettingsState
import io.element.android.features.preferences.impl.root.ThemeOption
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.libraries.preferences.api.store.MessageTextSize
import io.element.android.libraries.preferences.test.InMemoryAppPreferencesStore
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.test
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** A16-4: Appearance & media as one page (W10 § 8.6). */
class SpiralAppearanceMediaTest : RobolectricTest() {
    @get:Rule
    val warmUpRule = WarmUpRule()

    @Test
    fun `the stored theme is chosen, and a tap stores another`() = runTest {
        val store = InMemoryAppPreferencesStore(theme = Theme.Dark.name)
        val presenter = SpiralThemePresenter(
            appPreferencesStore = store,
            featureFlagService = FakeFeatureFlagService(),
            sessionCoroutineScope = backgroundScope,
        )
        presenter.test {
            var state = awaitItem()
            while (state.theme == null) state = awaitItem()
            assertThat(state.theme).isEqualTo(ThemeOption.Dark)
            assertThat(state.themeOptions).doesNotContain(ThemeOption.Black)
            state.onSetTheme(ThemeOption.Light)
            cancelAndIgnoreRemainingEvents()
        }
        runCurrent()
        assertThat(store.getThemeFlow().first()).isEqualTo(Theme.Light.name)
    }

    @Test
    fun `the row shows the stored message text size, and follows it when it changes`() = runTest {
        val store = InMemoryAppPreferencesStore(messageTextSize = 18)
        val presenter = SpiralThemePresenter(
            appPreferencesStore = store,
            featureFlagService = FakeFeatureFlagService(),
            sessionCoroutineScope = backgroundScope,
        )
        presenter.test {
            var state = awaitItem()
            while (state.messageTextSize == null) state = awaitItem()
            assertThat(state.messageTextSize).isEqualTo(18)
            store.setMessageTextSize(MessageTextSize.MAX)
            while (state.messageTextSize == 18) state = awaitItem()
            assertThat(state.messageTextSize).isEqualTo(MessageTextSize.MAX)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the message text size row shows the size and opens Element's page`() = runAndroidComposeUiTest<ComponentActivity> {
        var opened = 0
        setContent {
            SpiralAppearanceMediaView(
                theme = aSpiralThemeState(theme = ThemeOption.System, messageTextSize = 20),
                media = aMediaSettingsState(),
                onBackClick = {},
                onOpenMessageTextSize = { opened++ },
            )
        }
        onNodeWithText("20").assertExists()
        onNodeWithText(activity!!.getString(R.string.screen_settings_message_text_size_title)).performClick()
        assertThat(opened).isEqualTo(1)
    }

    @Test
    fun `while the size is read, the message text size row shows no number`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            SpiralAppearanceMediaView(
                theme = aSpiralThemeState(theme = ThemeOption.System, messageTextSize = null),
                media = aMediaSettingsState(),
                onBackClick = {},
                onOpenMessageTextSize = {},
            )
        }
        onNodeWithText(activity!!.getString(R.string.screen_settings_message_text_size_title)).assertExists()
        for (size in MessageTextSize.range) onNodeWithText(size.toString()).assertDoesNotExist()
    }

    @Test
    fun `while the theme is read, its row holds its place and takes no tap`() = runAndroidComposeUiTest<ComponentActivity> {
        val chosen = mutableListOf<ThemeOption>()
        setContent {
            SpiralAppearanceMediaView(
                theme = aSpiralThemeState(theme = null, onSetTheme = { chosen += it }),
                media = aMediaSettingsState(),
                onBackClick = {},
                onOpenMessageTextSize = {},
            )
        }
        onNodeWithText(activity!!.getString(CommonStrings.common_appearance)).assertIsNotEnabled()
        assertThat(chosen).isEmpty()
    }

    @Test
    fun `the theme's menu chooses a theme`() = runAndroidComposeUiTest<ComponentActivity> {
        val chosen = mutableListOf<ThemeOption>()
        setContent {
            SpiralAppearanceMediaView(
                theme = aSpiralThemeState(theme = ThemeOption.System, onSetTheme = { chosen += it }),
                media = aMediaSettingsState(),
                onBackClick = {},
                onOpenMessageTextSize = {},
            )
        }
        onNodeWithText(activity!!.getString(CommonStrings.common_appearance)).performClick()
        onNodeWithText(activity!!.getString(R.string.theme_dark)).performClick()
        assertThat(chosen).containsExactly(ThemeOption.Dark)
        onNodeWithText(activity!!.getString(R.string.screen_advanced_settings_media_compression_title)).assertExists()
    }
}
