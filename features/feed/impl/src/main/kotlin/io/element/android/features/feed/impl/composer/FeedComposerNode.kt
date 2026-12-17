/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.composer

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.core.plugin.plugins
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.feed.api.FeedEntryPoint
import io.element.android.features.feed.impl.components.FeedOnScreen
import io.element.android.libraries.di.SessionScope

/** The composer's page over Home; it closes itself once the post is handed to the session, or the person cancelled. */
@ContributesNode(SessionScope::class)
@AssistedInject
class FeedComposerNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: FeedComposerPresenter.Factory,
    feedOnScreen: FeedOnScreen,
) : Node(buildContext, plugins = plugins) {
    init {
        // The feed is what the person sees while this page is started
        lifecycle.addObserver(feedOnScreen.observer())
    }

    private val presenter = presenterFactory.create(onClose = { plugins<FeedEntryPoint.Callback>().forEach { it.close() } })

    @Composable
    override fun View(modifier: Modifier) {
        SpiralFeedComposerView(state = presenter.present(), modifier = modifier)
    }
}
