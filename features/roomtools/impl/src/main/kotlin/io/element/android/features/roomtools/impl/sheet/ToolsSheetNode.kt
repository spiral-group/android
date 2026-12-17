/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.sheet

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.di.RoomScope

@ContributesNode(RoomScope::class)
@AssistedInject
class ToolsSheetNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: ToolsSheetPresenter.Factory,
) : Node(buildContext, plugins = plugins) {
    interface Callback : Plugin, ToolsSheetNavigator

    private val presenter = presenterFactory.create(callback<Callback>())

    @Composable
    override fun View(modifier: Modifier) {
        ToolsSheetView(state = presenter.present(), onBackClick = ::navigateUp, modifier = modifier)
    }
}
