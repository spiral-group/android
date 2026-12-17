/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.verification

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiralpush.api.SpiralNotificationCleaner
import io.element.android.libraries.spiralpush.api.SpiralOnScreen
import io.element.android.libraries.spiralpush.api.SpiralScreenObserver
import io.element.android.libraries.spiralpush.api.SpiralTarget

@ContributesNode(SessionScope::class)
@AssistedInject
class VerificationNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: VerificationPresenter.Factory,
    sessionId: SessionId,
    spiralOnScreen: SpiralOnScreen,
    spiralNotificationCleaner: SpiralNotificationCleaner,
) : Node(buildContext, plugins = plugins) {
    data class Inputs(val id: VerificationId) : NodeInputs

    private val presenter = presenterFactory.create(inputs<Inputs>().id)

    init {
        // While the page is open its push shows nothing, and opening it takes its notification away (W1 § 5, § 6)
        lifecycle.addObserver(
            SpiralScreenObserver(spiralOnScreen, spiralNotificationCleaner, sessionId, SpiralTarget.Verification(inputs<Inputs>().id.value))
        )
    }

    @Composable
    override fun View(modifier: Modifier) {
        val state = presenter.present()
        // Closed: once, whatever recomposes
        LaunchedEffect(state.isClosed) {
            if (state.isClosed) navigateUp()
        }
        VerificationView(state = state, onBackClick = ::navigateUp, modifier = modifier)
    }
}
