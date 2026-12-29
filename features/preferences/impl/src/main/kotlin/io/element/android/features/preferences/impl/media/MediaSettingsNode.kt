/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.preferences.impl.media

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.preferences.impl.spiral.appearance.SpiralAppearanceMediaView // AGENT-PLATFORM
import io.element.android.features.preferences.impl.spiral.appearance.SpiralThemePresenter // AGENT-PLATFORM
import io.element.android.libraries.architecture.callback // AGENT-PLATFORM
import io.element.android.libraries.di.SessionScope

@ContributesNode(SessionScope::class)
@AssistedInject
class MediaSettingsNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val presenter: MediaSettingsPresenter,
    private val themePresenter: SpiralThemePresenter, // AGENT-PLATFORM: Appearance & media as one page (W10 § 8.6)
) : Node(buildContext, plugins = plugins) {
    // AGENT-PLATFORM: Appearance & media opens Element's «Message text size» page (operator, 2026-12-21)
    interface Callback : Plugin {
        fun navigateToMessageTextSize()
    }

    private val callback: Callback = callback() // AGENT-PLATFORM

    @Composable
    override fun View(modifier: Modifier) {
        val state = presenter.present()
        SpiralAppearanceMediaView( // AGENT-PLATFORM
            theme = themePresenter.present(),
            media = state,
            modifier = modifier,
            onBackClick = ::navigateUp,
            onOpenMessageTextSize = callback::navigateToMessageTextSize, // AGENT-PLATFORM
        )
    }
}
