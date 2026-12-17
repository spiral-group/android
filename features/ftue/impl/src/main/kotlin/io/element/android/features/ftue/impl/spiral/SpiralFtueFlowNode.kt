/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral

import android.os.Parcelable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.BackStackElements
import com.bumble.appyx.navmodel.backstack.operation.newRoot
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.aiconsent.api.AiConsentEntryPoint
import io.element.android.features.ftue.impl.FtueFlowNode
import io.element.android.features.ftue.impl.notifications.NotificationsOptInNode
import io.element.android.features.ftue.impl.sessionverification.FtueSessionVerificationFlowNode
import io.element.android.features.lockscreen.api.LockScreenEntryPoint
import io.element.android.libraries.architecture.BackstackView
import io.element.android.libraries.architecture.BaseFlowNode
import io.element.android.libraries.architecture.createNode
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.ui.common.nodes.spiralLogoNode
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.parcelize.Parcelize

/** In the place of [FtueFlowNode] (A12-A14 § 6.3): one page at a time, each the new root, as [SpiralFtueService] decides. */
@ContributesNode(SessionScope::class)
@AssistedInject
class SpiralFtueFlowNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val service: SpiralFtueService,
    private val aiConsentEntryPoint: AiConsentEntryPoint,
    private val lockScreenEntryPoint: LockScreenEntryPoint,
) : BaseFlowNode<SpiralFtueFlowNode.NavTarget>(
    backstack = BackStack(
        initialElement = NavTarget.Waiting,
        savedStateMap = buildContext.savedStateMap,
    ),
    buildContext = buildContext,
    plugins = plugins,
) {
    sealed interface NavTarget : Parcelable {
        @Parcelize
        data object Waiting : NavTarget

        @Parcelize
        data object IdentityConfirmation : NavTarget

        @Parcelize
        data object AiConsent : NavTarget

        @Parcelize
        data object Notifications : NavTarget

        @Parcelize
        data object LockScreenSetup : NavTarget
    }

    override fun onBuilt() {
        super.onBuilt()
        service.step
            .filterIsInstance<SpiralFtueService.StepState.Page>()
            .onEach { backstack.newRoot(it.step.toNavTarget()) }
            .launchIn(lifecycleScope)
    }

    override fun resolve(navTarget: NavTarget, buildContext: BuildContext): Node {
        return when (navTarget) {
            NavTarget.Waiting -> spiralLogoNode(buildContext)
            NavTarget.IdentityConfirmation -> {
                createNode<FtueSessionVerificationFlowNode>(buildContext, listOf(service.confirmationCallback())).also(::watchConfirmation)
            }
            NavTarget.AiConsent -> aiConsentEntryPoint.createNode(this, buildContext)
            NavTarget.Notifications -> createNode<NotificationsOptInNode>(buildContext, listOf(service.notificationsCallback()))
            NavTarget.LockScreenSetup -> lockScreenEntryPoint.createNode(
                parentNode = this,
                buildContext = buildContext,
                navTarget = LockScreenEntryPoint.Target.Setup,
                callback = service.lockScreenCallback(),
            )
        }
    }

    /** Past its first page the person is inside a way to confirm, which ends with its own «confirmed» page (§ 6.2). */
    private fun watchConfirmation(node: FtueSessionVerificationFlowNode) {
        node.backstack.elements
            .map(::isConfirmationOpen)
            .onEach(service::onConfirmationOpen)
            .onCompletion { service.onConfirmationOpen(false) }
            .launchIn(node.lifecycleScope)
    }

    @Composable
    override fun View(modifier: Modifier) {
        BackstackView()
    }
}

/** The verification flow is past its first page: an element other than its root, not on its way out. */
internal fun isConfirmationOpen(elements: BackStackElements<FtueSessionVerificationFlowNode.NavTarget>): Boolean = elements.any {
    it.targetState != BackStack.State.DESTROYED && it.key.navTarget != FtueSessionVerificationFlowNode.NavTarget.Root
}

/** Ends the person's own confirmation: its «confirmed» page was left. */
internal fun SpiralFtueService.confirmationCallback() = object : FtueSessionVerificationFlowNode.Callback {
    override fun onDone() = onConfirmationOpen(false)
}

/** Upstream's presenter answered the system's question, or Not now: whether to ask is read again. */
internal fun SpiralFtueService.notificationsCallback() = object : NotificationsOptInNode.Callback {
    override fun onNotificationsOptInFinished() = onAnswered()
}

internal fun SpiralFtueService.lockScreenCallback() = object : LockScreenEntryPoint.Callback {
    override fun onSetupDone() = onAnswered()
}

private fun SpiralFtueStep.toNavTarget() = when (this) {
    SpiralFtueStep.Waiting -> SpiralFtueFlowNode.NavTarget.Waiting
    SpiralFtueStep.IdentityConfirmation -> SpiralFtueFlowNode.NavTarget.IdentityConfirmation
    SpiralFtueStep.AiConsent -> SpiralFtueFlowNode.NavTarget.AiConsent
    SpiralFtueStep.Notifications -> SpiralFtueFlowNode.NavTarget.Notifications
    SpiralFtueStep.LockScreenSetup -> SpiralFtueFlowNode.NavTarget.LockScreenSetup
}
