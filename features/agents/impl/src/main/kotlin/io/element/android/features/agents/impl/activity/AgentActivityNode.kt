/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.activity

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.libraries.agents.api.model.ActivityFilter
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.di.SessionScope

@ContributesNode(SessionScope::class)
@AssistedInject
class AgentActivityNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: AgentActivityPresenter.Factory,
) : Node(buildContext, plugins = plugins) {
    data class Inputs(val agentId: AgentId, val filter: ActivityFilter) : NodeInputs

    /** Where a row goes: the flow's back stack. */
    interface Callback : AgentActivityNavigator, Plugin

    private val callback: Callback = callback()
    private val presenter = inputs<Inputs>().let { presenterFactory.create(it.agentId, it.filter, callback) }

    @Composable
    override fun View(modifier: Modifier) {
        AgentActivityView(state = presenter.present(), onBackClick = ::navigateUp, modifier = modifier)
    }
}
