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
    fun `while the theme is read, its row holds its place and takes no tap`() = runAndroidComposeUiTest<ComponentActivity> {
        val chosen = mutableListOf<ThemeOption>()
        setContent { SpiralAppearanceMediaView(aSpiralThemeState(theme = null) { chosen += it }, aMediaSettingsState(), onBackClick = {}) }
        onNodeWithText(activity!!.getString(CommonStrings.common_appearance)).assertIsNotEnabled()
        assertThat(chosen).isEmpty()
    }

    @Test
    fun `the theme's menu chooses a theme`() = runAndroidComposeUiTest<ComponentActivity> {
        val chosen = mutableListOf<ThemeOption>()
        setContent {
            SpiralAppearanceMediaView(aSpiralThemeState(theme = ThemeOption.System) { chosen += it }, aMediaSettingsState(), onBackClick = {})
        }
        onNodeWithText(activity!!.getString(CommonStrings.common_appearance)).performClick()
        onNodeWithText(activity!!.getString(R.string.theme_dark)).performClick()
        assertThat(chosen).containsExactly(ThemeOption.Dark)
        onNodeWithText(activity!!.getString(R.string.screen_advanced_settings_media_compression_title)).assertExists()
    }
}
