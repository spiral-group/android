/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl.everyone

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.spiralinvite.api.SpiralInviteEntryPoint
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.di.SessionScope

@ContributesNode(SessionScope::class)
@AssistedInject
class EveryoneNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val presenter: EveryonePresenter,
) : Node(buildContext = buildContext, plugins = plugins) {
    private val callback: SpiralInviteEntryPoint.Callback = callback()

    @Composable
    override fun View(modifier: Modifier) {
        EveryoneView(
            state = presenter.present(),
            onOpenUser = callback::openUser,
            onBackClick = ::navigateUp,
            modifier = modifier,
        )
    }
}
