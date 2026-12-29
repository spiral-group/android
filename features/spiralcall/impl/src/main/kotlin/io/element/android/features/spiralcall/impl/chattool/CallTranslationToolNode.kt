/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.chattool

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.lifecycle.subscribe
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.spiralcall.api.CallTranslationToolEntryPoint
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.di.SessionScope

@ContributesNode(SessionScope::class)
@AssistedInject
class CallTranslationToolNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: CallTranslationToolPresenter.Factory,
) : Node(buildContext, plugins = plugins) {
    fun interface Callback : Plugin {
        fun askAiConsent()
    }

    private val presenter = inputs<CallTranslationToolEntryPoint.Params>().let {
        presenterFactory.create(it.agentId, it.roomId, callback<Callback>()::askAiConsent)
    }

    override fun onBuilt() {
        super.onBuilt()
        lifecycle.subscribe(onDestroy = presenter::onPageGone)
    }

    fun aiConsentAnswered(isAllowed: Boolean) = presenter.aiConsentAnswered(isAllowed)

    @Composable
    override fun View(modifier: Modifier) {
        CallTranslationToolView(state = presenter.present(), onBackClick = ::navigateUp, modifier = modifier)
    }
}
