/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.aiconsent.impl

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.aiconsent.api.AiConsentEntryPoint
import io.element.android.features.aiconsent.api.AiConsentService
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.di.SessionScope

@ContributesNode(SessionScope::class)
@AssistedInject
class AiConsentNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    service: AiConsentService,
) : Node(buildContext = buildContext, plugins = plugins) {
    /** Over a room tool's arm: the tool's name, as a string of the app. */
    data class ToolInputs(val toolName: Int) : NodeInputs

    private val presenter = AiConsentPresenter(
        service = service,
        toolAsk = plugins.filterIsInstance<ToolInputs>().firstOrNull()?.let { inputs ->
            val callback = plugins.filterIsInstance<AiConsentEntryPoint.ToolCallback>().single()
            AiConsentToolAsk(toolName = inputs.toolName, onAnswered = callback::onAnswered)
        },
    )

    @Composable
    override fun View(modifier: Modifier) {
        AiConsentView(state = presenter.present(), modifier = modifier)
    }
}
