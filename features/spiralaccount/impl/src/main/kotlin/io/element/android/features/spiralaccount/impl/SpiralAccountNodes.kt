/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesBinding
import io.element.android.annotations.ContributesNode
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.spiralaccount.api.SpiralAccountEntryPoint
import io.element.android.features.spiralaccount.impl.delete.DeleteAccountPresenter
import io.element.android.features.spiralaccount.impl.delete.DeleteAccountView
import io.element.android.features.spiralaccount.impl.phone.PhoneNumberPresenter
import io.element.android.features.spiralaccount.impl.phone.PhoneNumberView
import io.element.android.features.spiralaccount.impl.security.SecurityPresenter
import io.element.android.features.spiralaccount.impl.security.SecurityView
import io.element.android.features.spiralaccount.impl.yourdata.ShareSheet
import io.element.android.features.spiralaccount.impl.yourdata.YourDataEvent
import io.element.android.features.spiralaccount.impl.yourdata.YourDataPresenter
import io.element.android.features.spiralaccount.impl.yourdata.YourDataView
import io.element.android.libraries.androidutils.browser.openUrlInChromeCustomTab
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.createNode
import io.element.android.libraries.di.SessionScope

@ContributesBinding(AppScope::class)
class DefaultSpiralAccountEntryPoint : SpiralAccountEntryPoint {
    override fun createNode(
        parentNode: Node,
        buildContext: BuildContext,
        page: SpiralAccountEntryPoint.Page,
        callback: SpiralAccountEntryPoint.Callback,
    ): Node = when (page) {
        SpiralAccountEntryPoint.Page.Security -> parentNode.createNode<SecurityNode>(buildContext, listOf(callback))
        SpiralAccountEntryPoint.Page.YourData -> parentNode.createNode<YourDataNode>(buildContext, listOf(callback))
        SpiralAccountEntryPoint.Page.DeleteAccount -> parentNode.createNode<DeleteAccountNode>(buildContext, listOf(callback))
        SpiralAccountEntryPoint.Page.PhoneNumber -> parentNode.createNode<PhoneNumberNode>(buildContext, listOf(callback))
    }
}

@ContributesNode(SessionScope::class)
@AssistedInject
class SecurityNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val presenter: SecurityPresenter,
) : Node(buildContext, plugins = plugins) {
    private val callback: SpiralAccountEntryPoint.Callback = callback()

    @Composable
    override fun View(modifier: Modifier) {
        val activity = LocalActivity.current
        val isDark = ElementTheme.isLightTheme.not()
        SecurityView(
            state = presenter.present(),
            onBackClick = callback::onDone,
            onOpenDevices = { url -> activity?.openUrlInChromeCustomTab(null, isDark, url) },
            onOpenEncryption = callback::navigateToSecureBackup,
            onOpenScreenLock = callback::navigateToScreenLock,
            modifier = modifier,
        )
    }
}

@ContributesNode(SessionScope::class)
@AssistedInject
class YourDataNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val presenter: YourDataPresenter,
) : Node(buildContext, plugins = plugins) {
    private val callback: SpiralAccountEntryPoint.Callback = callback()

    @Composable
    override fun View(modifier: Modifier) {
        val state = presenter.present()
        ShareSheet(state.shareFile, onClose = { state.eventSink(YourDataEvent.ShareClosed) })
        YourDataView(state = state, onBackClick = callback::onDone, modifier = modifier)
    }
}

@ContributesNode(SessionScope::class)
@AssistedInject
class DeleteAccountNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val presenter: DeleteAccountPresenter,
) : Node(buildContext, plugins = plugins) {
    private val callback: SpiralAccountEntryPoint.Callback = callback()

    @Composable
    override fun View(modifier: Modifier) {
        DeleteAccountView(state = presenter.present(), onBackClick = callback::onDone, modifier = modifier)
    }
}

@ContributesNode(SessionScope::class)
@AssistedInject
class PhoneNumberNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val presenter: PhoneNumberPresenter,
) : Node(buildContext, plugins = plugins) {
    private val callback: SpiralAccountEntryPoint.Callback = callback()

    @Composable
    override fun View(modifier: Modifier) {
        PhoneNumberView(state = presenter.present(), onBackClick = callback::onDone, modifier = modifier)
    }
}
