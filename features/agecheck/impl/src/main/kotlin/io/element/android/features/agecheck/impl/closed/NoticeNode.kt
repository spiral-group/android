/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl.closed

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesBinding
import io.element.android.annotations.ContributesNode
import io.element.android.features.agecheck.api.AgeClosedEntryPoint
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.createNode

@ContributesBinding(AppScope::class)
class DefaultAgeClosedEntryPoint : AgeClosedEntryPoint {
    override fun createNode(parentNode: Node, buildContext: BuildContext, callback: AgeClosedEntryPoint.Callback): Node =
        parentNode.createNode<NoticeNode>(buildContext, listOf(callback))
}

/** Its name says nothing: the app's log, which a bug report holds, has the name of every node that is shown. */
@ContributesNode(AppScope::class)
@AssistedInject
class NoticeNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val presenter: AgeClosedPresenter,
) : Node(buildContext, plugins = plugins) {
    private val callback: AgeClosedEntryPoint.Callback = callback()

    @Composable
    override fun View(modifier: Modifier) {
        val context = LocalContext.current
        AgeClosedView(
            state = presenter.present(),
            onAccountPageClick = callback::navigateToAccount,
            onSignInClick = callback::navigateToSignIn,
            onOpenStoreClick = context::openPlayStore,
            onSupportClick = context::writeToSupport,
            onDeveloperSettingsClick = callback::navigateToDeveloperSettings,
            modifier = modifier,
        )
    }
}
