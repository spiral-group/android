/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.hub

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.di.SessionScope

@ContributesNode(SessionScope::class)
@AssistedInject
class NotificationsHubNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: NotificationsHubPresenter.Factory,
) : Node(buildContext, plugins = plugins) {
    /** Where the hub goes: the flow's back stack. */
    interface Callback : NotificationsHubNavigator, Plugin

    private val callback: Callback = callback()
    private val presenter = presenterFactory.create(callback)

    @Composable
    override fun View(modifier: Modifier) {
        NotificationsHubView(state = presenter.present(), onBackClick = ::navigateUp, modifier = modifier)
    }
}
