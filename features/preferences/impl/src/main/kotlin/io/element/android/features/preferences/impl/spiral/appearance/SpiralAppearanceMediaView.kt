/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.appearance

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.preferences.impl.media.MediaSettingsState
import io.element.android.features.preferences.impl.media.MediaSettingsView
import io.element.android.features.preferences.impl.media.aMediaSettingsState
import io.element.android.features.preferences.impl.root.ThemeOption
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.SpiralPreferenceDropdown
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.toImmutableList

/** Appearance & media (W10 § 8.6): the theme, then Element's media compression, on one page. */
@Composable
fun SpiralAppearanceMediaView(
    theme: SpiralThemeState,
    media: MediaSettingsState,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    MediaSettingsView(
        state = media,
        onBackClick = onBackClick,
        modifier = modifier,
        title = stringResource(SpiralStrings.screen_settings_appearance_media_title),
        header = {
            // Spiral's dropdown row, as iOS's picker row: the value under the title when they don't fit (operator, 2026-12-04); while
            // the stored theme is read it is there, empty and untappable
            SpiralPreferenceDropdown(
                icon = CompoundIcons.DarkMode(),
                dropDownIcon = CompoundIcons.ChevronUpDown(),
                title = stringResource(CommonStrings.common_appearance),
                selectedOption = theme.theme,
                options = theme.themeOptions,
                onSelectOption = theme.onSetTheme,
                enabled = theme.theme != null,
            )
        },
    )
}

internal class SpiralThemeStatePreviewParam : PreviewParameterProvider<SpiralThemeState> {
    override val values: Sequence<SpiralThemeState>
        get() = sequenceOf(aSpiralThemeState(ThemeOption.System), aSpiralThemeState(ThemeOption.Dark), aSpiralThemeState(null))
}

internal fun aSpiralThemeState(theme: ThemeOption?, onSetTheme: (ThemeOption) -> Unit = {}) = SpiralThemeState(
    theme = theme,
    themeOptions = ThemeOption.entries.filter { it != ThemeOption.Black }.toImmutableList(),
    onSetTheme = onSetTheme,
)

@PreviewsDayNight
@Composable
internal fun SpiralAppearanceMediaViewPreview(@PreviewParameter(SpiralThemeStatePreviewParam::class) theme: SpiralThemeState) =
    ElementPreview {
        SpiralAppearanceMediaView(theme = theme, media = aMediaSettingsState(), onBackClick = {})
    }
