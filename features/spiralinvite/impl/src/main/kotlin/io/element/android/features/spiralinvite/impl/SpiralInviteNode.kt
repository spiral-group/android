/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesBinding
import io.element.android.annotations.ContributesNode
import io.element.android.features.spiralinvite.api.SpiralInviteEntryPoint
import io.element.android.libraries.androidutils.system.startSharePlainTextIntent
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.createNode
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.ui.strings.CommonStrings

@ContributesNode(SessionScope::class)
@AssistedInject
class SpiralInviteNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val presenter: SpiralInvitePresenter,
    private val snackbarDispatcher: SnackbarDispatcher,
) : Node(buildContext = buildContext, plugins = plugins) {
    private val callback: SpiralInviteEntryPoint.Callback = callback()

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
            onOpenUser = callback::openUser,
            onBackClick = ::navigateUp,
            modifier = modifier,
            snackbarMessage = snackbarMessage,
        )
    }
}

@ContributesBinding(AppScope::class)
class DefaultSpiralInviteEntryPoint : SpiralInviteEntryPoint {
    override fun createNode(parentNode: Node, buildContext: BuildContext, callback: SpiralInviteEntryPoint.Callback): Node =
        parentNode.createNode<SpiralInviteNode>(buildContext, listOf(callback))
}
