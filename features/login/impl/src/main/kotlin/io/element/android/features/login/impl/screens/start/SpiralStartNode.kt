/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.login.impl.screens.onboarding.OnBoardingNode
import io.element.android.features.login.impl.util.openLearnMorePage
import io.element.android.libraries.architecture.callback

/** In the place of [OnBoardingNode], with its callback. */
@ContributesNode(AppScope::class)
@AssistedInject
class SpiralStartNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val presenter: SpiralStartPresenter,
) : Node(
    buildContext = buildContext,
    plugins = plugins
) {
    private val callback: OnBoardingNode.Callback = callback()

    @Composable
    override fun View(modifier: Modifier) {
        val state = presenter.present()
        val context = LocalContext.current
        LaunchedEffect(state.isOver) { if (state.isOver) callback.onDone() }
        SpiralStartView(
            state = state,
            onOAuthDetails = callback::navigateToOAuth,
            onLearnMoreClick = { openLearnMorePage(context) },
            onDeveloperSettingsClick = callback::navigateToDeveloperSettings,
            modifier = modifier,
        )
    }
}
