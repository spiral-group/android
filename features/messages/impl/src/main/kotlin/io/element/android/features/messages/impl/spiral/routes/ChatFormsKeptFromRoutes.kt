/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.routes

import com.bumble.appyx.core.children.ChildEntryMap
import com.bumble.appyx.core.children.nodeOrNull
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.BackStackElements
import io.element.android.features.ftue.api.SessionVerificationKeptStep
import io.element.android.features.messages.impl.MessagesFlowNode.NavTarget
import io.element.android.libraries.architecture.spiral.KeptForms
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach

/**
 * AGENT-PLATFORM (1.0.5, iOS `75c427dfeb`): whether the chat's flow shows a form a route from outside waits for ([KeptForms]): Report a
 * message, or this session's verification on its recovery key or reset. Nothing else of the chat holds a route.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun formRoutesWaitFor(
    elements: Flow<BackStackElements<NavTarget>>,
    children: Flow<ChildEntryMap<NavTarget>>,
    verificationSteps: SessionVerificationKeptStep,
): Flow<Boolean> = combine(elements, children) { shown, nodes ->
    val forms = shown.filter { it.targetState != BackStack.State.DESTROYED }
    when {
        forms.any { it.key.navTarget is NavTarget.ReportMessage } -> flowOf(true)
        else -> forms.firstOrNull { it.key.navTarget == NavTarget.VerifyThisSession }
            ?.let { nodes[it.key]?.nodeOrNull }
            ?.let(verificationSteps::isOnKeptStep)
            ?: flowOf(false)
    }
}.flatMapLatest { it }.distinctUntilChanged()

/** Holds a form under [key] as [held] says while [scope] lives; its end, the chat's included, lets go. */
internal fun KeptForms.holdWhile(key: Any, held: Flow<Boolean>, scope: CoroutineScope) {
    held.onEach { hold(key, it) }.onCompletion { hold(key, false) }.launchIn(scope)
}
