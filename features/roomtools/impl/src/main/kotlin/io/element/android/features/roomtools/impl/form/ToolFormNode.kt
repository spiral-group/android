/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.form

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.roomtools.impl.common.ToolsRoom
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.di.SessionScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

@ContributesNode(SessionScope::class)
@AssistedInject
class ToolFormNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: ToolFormPresenter.Factory,
) : Node(buildContext, plugins = plugins) {
    /** [toolId] for an edit. */
    data class Inputs(val agentId: AgentId, val kind: RoomToolKind, val toolId: String?) : NodeInputs

    interface Callback : Plugin, ToolFormNavigator

    /** What the pickers bring back, kept until the form shows again. */
    private val edits = Channel<FormEdit>(Channel.UNLIMITED)

    private val presenter = inputs<Inputs>().let {
        presenterFactory.create(inputs<ToolsRoom>(), it.agentId, it.kind, it.toolId, callback<Callback>(), edits.receiveAsFlow())
    }

    fun apply(edit: FormEdit) {
        edits.trySend(edit)
    }

    @Composable
    override fun View(modifier: Modifier) {
        // Back still leaves while a write is out: it goes on, and the list is read again
        ToolFormView(state = presenter.present(), onBackClick = ::navigateUp, modifier = modifier)
    }
}
