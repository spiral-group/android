/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.report

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.core.plugin.plugins
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.feed.api.FeedEntryPoint
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedOnScreen
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.feed.api.FeedService

/** A report of a post, a comment or a person (W12 § 6.9), over the page it was asked from; Done or Back returns there. */
@ContributesNode(SessionScope::class)
@AssistedInject
class FeedReportNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    service: FeedService,
    feedOnScreen: FeedOnScreen,
) : Node(buildContext, plugins = plugins) {
    init {
        // The feed is what the person sees while this page is started
        lifecycle.addObserver(feedOnScreen.observer())
    }

    private val target = inputs<FeedTarget.Report>()
    private val model = FeedReportModel(target.subject, service, lifecycleScope)
    private val presenter = FeedReportPresenter(target.subject, model)

    private fun close() = plugins<FeedEntryPoint.Callback>().forEach { it.close() }

    @Composable
    override fun View(modifier: Modifier) {
        SpiralFeedReportView(state = presenter.present(), onClose = ::close, modifier = modifier)
    }
}
