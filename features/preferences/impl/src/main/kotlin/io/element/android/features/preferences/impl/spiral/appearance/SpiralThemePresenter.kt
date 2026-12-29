/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.appearance

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import dev.zacsweers.metro.Inject
import io.element.android.compound.theme.Theme
import io.element.android.compound.theme.mapToTheme
import io.element.android.features.preferences.impl.root.ThemeOption
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.featureflag.api.FeatureFlags
import io.element.android.libraries.preferences.api.store.AppPreferencesStore
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The theme of Appearance & media (W10 § 8.6). `theme` is `null` until the stored one is read: its rows hold their places, none chosen.
 * [messageTextSize] is Element's «Message text size» in sp, `null` until read (operator, 2026-12-21).
 */
data class SpiralThemeState(
    val theme: ThemeOption?,
    val themeOptions: ImmutableList<ThemeOption>,
    val onSetTheme: (ThemeOption) -> Unit,
    val messageTextSize: Int?,
)

@Inject
class SpiralThemePresenter(
    private val appPreferencesStore: AppPreferencesStore,
    private val featureFlagService: FeatureFlagService,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
) : Presenter<SpiralThemeState> {
    @Composable
    override fun present(): SpiralThemeState {
        val isBlackThemeAllowed by remember { featureFlagService.isFeatureEnabledFlow(FeatureFlags.AllowBlackTheme) }.collectAsState(initial = false)
        val theme by remember(isBlackThemeAllowed) {
            appPreferencesStore.getThemeFlow().mapToTheme(isBlackThemeAllowed).map { it.toOption() }
        }.collectAsState(initial = null)
        val messageTextSize by remember { appPreferencesStore.getMessageTextSizeFlow() }.collectAsState(initial = null)
        val options = remember(isBlackThemeAllowed) {
            ThemeOption.entries.filter { isBlackThemeAllowed || it != ThemeOption.Black }.toImmutableList()
        }
        return SpiralThemeState(
            theme = theme,
            themeOptions = options,
            onSetTheme = { option -> sessionCoroutineScope.launch { appPreferencesStore.setTheme(option.toTheme().name) } },
            messageTextSize = messageTextSize,
        )
    }
}

internal fun Theme.toOption() = when (this) {
    Theme.System -> ThemeOption.System
    Theme.Light -> ThemeOption.Light
    Theme.Dark -> ThemeOption.Dark
    Theme.Black -> ThemeOption.Black
}

private fun ThemeOption.toTheme() = when (this) {
    ThemeOption.System -> Theme.System
    ThemeOption.Light -> Theme.Light
    ThemeOption.Dark -> Theme.Dark
    ThemeOption.Black -> Theme.Black
}
