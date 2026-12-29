/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl

import android.os.Parcelable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.operation.push
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesBinding
import io.element.android.annotations.ContributesNode
import io.element.android.features.spiralinvite.api.SpiralInviteEntryPoint
import io.element.android.features.spiralinvite.impl.everyone.EveryoneNode
import io.element.android.libraries.androidutils.system.startSharePlainTextIntent
import io.element.android.libraries.architecture.BackstackView
import io.element.android.libraries.architecture.BaseFlowNode
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.createNode
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.parcelize.Parcelize

/** Invite to Spiral as a back stack: the page at its root, Everyone you invited over it. Back on the root closes it. */
@ContributesNode(SessionScope::class)
@AssistedInject
class SpiralInviteFlowNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
) : BaseFlowNode<SpiralInviteFlowNode.NavTarget>(
    backstack = BackStack(
        initialElement = NavTarget.Root,
        savedStateMap = buildContext.savedStateMap,
    ),
    buildContext = buildContext,
    plugins = plugins,
) {
    sealed interface NavTarget : Parcelable {
        @Parcelize
        data object Root : NavTarget

        @Parcelize
        data object Everyone : NavTarget
    }

    private val callback: SpiralInviteEntryPoint.Callback = callback()

    override fun resolve(navTarget: NavTarget, buildContext: BuildContext): Node = when (navTarget) {
        NavTarget.Root -> createNode<SpiralInviteNode>(
            buildContext,
            listOf(
                SpiralInviteNode.Callback(
                    openUser = callback::openUser,
                    openEveryone = { backstack.push(NavTarget.Everyone) },
                )
            ),
        )
        NavTarget.Everyone -> createNode<EveryoneNode>(buildContext, listOf(callback))
    }

    @Composable
    override fun View(modifier: Modifier) {
        BackstackView(modifier)
    }
}

@ContributesNode(SessionScope::class)
@AssistedInject
class SpiralInviteNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val presenter: SpiralInvitePresenter,
    private val snackbarDispatcher: SnackbarDispatcher,
) : Node(buildContext = buildContext, plugins = plugins) {
    class Callback(val openUser: (UserId) -> Unit, val openEveryone: () -> Unit) : Plugin

    private val callback: Callback = callback<Callback>()

    @Composable
    override fun View(modifier: Modifier) {
        val context = LocalContext.current
        val chooserTitle = stringResource(CommonStrings.action_share)
        val snackbarMessage by snackbarDispatcher.collectSnackbarMessageAsState()
        SpiralInviteView(
            state = presenter.present(),
            onShare = { message ->
                context.startSharePlainTextIntent(activityResultLauncher = null, chooserTitle = chooserTitle, text = message)
            },
            onOpenUser = callback.openUser,
            onEveryoneClick = callback.openEveryone,
            onBackClick = ::navigateUp,
            modifier = modifier,
            snackbarMessage = snackbarMessage,
        )
    }
}

@ContributesBinding(AppScope::class)
class DefaultSpiralInviteEntryPoint : SpiralInviteEntryPoint {
    override fun createNode(parentNode: Node, buildContext: BuildContext, callback: SpiralInviteEntryPoint.Callback): Node =
        parentNode.createNode<SpiralInviteFlowNode>(buildContext, listOf(callback))
}
