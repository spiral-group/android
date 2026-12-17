/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.signedout.impl

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.signedout.impl.spiral.SpiralAccountDeletedView // AGENT-PLATFORM
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.matrix.api.core.SessionId

@ContributesNode(AppScope::class)
@AssistedInject
class SignedOutNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: SignedOutPresenter.Factory,
) : Node(buildContext, plugins = plugins) {
    data class Inputs(
        val sessionId: SessionId,
    ) : NodeInputs

    private val inputs: Inputs = inputs()
    private val presenter = presenterFactory.create(inputs.sessionId)

    @Composable
    override fun View(modifier: Modifier) {
        val state = presenter.present()
        SignedOutPage(state = state, modifier = modifier) // AGENT-PLATFORM: A16-5
    }
}

// AGENT-PLATFORM: an account this device deleted says so, not "device removed" (A16-5); nothing while that is read
@Composable
internal fun SignedOutPage(state: SignedOutState, modifier: Modifier = Modifier) {
    when (state.isAccountDeletion) {
        true -> SpiralAccountDeletedView(state = state, modifier = modifier)
        false -> SignedOutView(state = state, modifier = modifier)
        null -> Unit
    }
}
