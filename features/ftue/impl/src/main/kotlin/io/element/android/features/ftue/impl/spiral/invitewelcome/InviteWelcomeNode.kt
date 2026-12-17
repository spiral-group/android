/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral.invitewelcome

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesBinding
import io.element.android.annotations.ContributesNode
import io.element.android.features.ftue.api.invitewelcome.InviteWelcomeEntryPoint
import io.element.android.features.ftue.api.invitewelcome.InviteWelcomeOffers
import io.element.android.features.ftue.api.invitewelcome.Inviter
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.createNode
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.di.SessionScope

@ContributesNode(SessionScope::class)
@AssistedInject
class InviteWelcomeNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: InviteWelcomePresenter.Factory,
    private val offers: InviteWelcomeOffers,
) : Node(buildContext = buildContext, plugins = plugins) {
    data class Inputs(val inviter: Inviter) : NodeInputs

    private val callback: InviteWelcomeEntryPoint.Callback = callback()
    private val presenter = presenterFactory.create(inputs<Inputs>().inviter)

    @Composable
    override fun View(modifier: Modifier) {
        // On screen, not when pushed: a cover that never showed stays owed
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { offers.onShown() }
        InviteWelcomeView(
            state = presenter.present(),
            onLater = {
                offers.onClosed()
                callback.onLater()
            },
            onOpenChat = { roomId ->
                offers.onClosed()
                callback.onChatOpened(roomId)
            },
            modifier = modifier,
        )
    }
}

@ContributesBinding(AppScope::class)
class DefaultInviteWelcomeEntryPoint : InviteWelcomeEntryPoint {
    override fun createNode(parentNode: Node, buildContext: BuildContext, inviter: Inviter, callback: InviteWelcomeEntryPoint.Callback): Node =
        parentNode.createNode<InviteWelcomeNode>(buildContext, listOf(InviteWelcomeNode.Inputs(inviter), callback))
}
