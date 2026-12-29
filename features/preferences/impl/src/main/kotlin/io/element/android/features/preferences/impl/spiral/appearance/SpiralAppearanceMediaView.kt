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
import io.element.android.features.preferences.impl.R
import io.element.android.features.preferences.impl.media.MediaSettingsState
import io.element.android.features.preferences.impl.media.MediaSettingsView
import io.element.android.features.preferences.impl.media.aMediaSettingsState
import io.element.android.features.preferences.impl.root.ThemeOption
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.SpiralPreferenceDropdown
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.preferences.api.store.MessageTextSize
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.toImmutableList

/**
 * Appearance & media (W10 § 8.6): the theme, Element's «Message text size» (operator, 2026-12-21), then Element's media compression, on one
 * page.
 */
@Composable
fun SpiralAppearanceMediaView(
    theme: SpiralThemeState,
    media: MediaSettingsState,
    onBackClick: () -> Unit,
    onOpenMessageTextSize: () -> Unit,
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
            // Element's row from its own settings root (PreferencesRootView.AppSettingsSection), opening Element's page; Spiral shows it on
            // the operator's word of 2026-12-21 («Додати на Android», ~/Projects/docs/DECISIONS.md)
            ListItem(
                content = { Text(stringResource(R.string.screen_settings_message_text_size_title)) },
                leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.TextFormatting())),
                trailingContent = theme.messageTextSize?.let { ListItemContent.Text(it.toString()) },
                onClick = onOpenMessageTextSize,
            )
        },
    )
}

internal class SpiralThemeStatePreviewParam : PreviewParameterProvider<SpiralThemeState> {
    override val values: Sequence<SpiralThemeState>
        get() = sequenceOf(aSpiralThemeState(ThemeOption.System), aSpiralThemeState(ThemeOption.Dark), aSpiralThemeState(null))
}

internal fun aSpiralThemeState(
    theme: ThemeOption?,
    messageTextSize: Int? = theme?.let { MessageTextSize.DEFAULT },
    onSetTheme: (ThemeOption) -> Unit = {},
) = SpiralThemeState(
    theme = theme,
    themeOptions = ThemeOption.entries.filter { it != ThemeOption.Black }.toImmutableList(),
    onSetTheme = onSetTheme,
    messageTextSize = messageTextSize,
)

@PreviewsDayNight
@Composable
internal fun SpiralAppearanceMediaViewPreview(@PreviewParameter(SpiralThemeStatePreviewParam::class) theme: SpiralThemeState) =
    ElementPreview {
        SpiralAppearanceMediaView(theme = theme, media = aMediaSettingsState(), onBackClick = {}, onOpenMessageTextSize = {})
    }
