/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral

import com.bumble.appyx.core.node.Node
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.BackStackElements
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.ftue.api.SessionVerificationKeptStep
import io.element.android.features.ftue.impl.sessionverification.FtueSessionVerificationFlowNode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** [SessionVerificationKeptStep] of the flow [io.element.android.features.ftue.impl.DefaultSessionVerificationEntryPoint] makes. */
@ContributesBinding(AppScope::class)
class DefaultSessionVerificationKeptStep : SessionVerificationKeptStep {
    override fun isOnKeptStep(node: Node): Flow<Boolean> =
        (node as? FtueSessionVerificationFlowNode)?.backstack?.elements?.map(::isOnKeptStep)?.distinctUntilChanged() ?: flowOf(false)
}

/** The recovery key or the reset is up: an element of either, not on its way out. */
internal fun isOnKeptStep(elements: BackStackElements<FtueSessionVerificationFlowNode.NavTarget>): Boolean = elements.any {
    it.targetState != BackStack.State.DESTROYED && it.key.navTarget in keptSteps
}

private val keptSteps = setOf(FtueSessionVerificationFlowNode.NavTarget.EnterRecoveryKey, FtueSessionVerificationFlowNode.NavTarget.ResetIdentity)
