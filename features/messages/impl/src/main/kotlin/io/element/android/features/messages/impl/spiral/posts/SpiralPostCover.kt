/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.posts

import com.bumble.appyx.core.navigation.NavElements
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.navmodel.backstack.BackStack
import io.element.android.libraries.architecture.BaseFlowNode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Whether a full-screen overlay of a flow above [node] covers it (W9 § 4.4: «a full-screen viewer outranks its row»). The media viewer,
 * the gallery and the avatar preview are an Appyx overlay of the room's flow, so the timeline under them stays started and its posts would
 * keep running unseen. Read from every flow above, by `BaseFlowNode.overlay`, so no upstream flow carries anything of ours.
 */
internal fun overlaysCovering(node: Node): Flow<Boolean> {
    val overlays = generateSequence(node.parent as Node?) { it.parent }
        .filterIsInstance<BaseFlowNode<*>>()
        .map { flow -> flow.overlay.elements.map(::covers) }
        .toList()
    if (overlays.isEmpty()) return flowOf(false)
    return combine(overlays) { covering -> covering.any { it } }.distinctUntilChanged()
}

/** An overlay covers while any of its elements is shown or on its way in. */
internal fun <T : Any> covers(elements: NavElements<T, BackStack.State>): Boolean = elements.any { it.targetState == BackStack.State.ACTIVE }

/** A timeline's posts are covered while its screen is stopped or a flow above covers it. */
internal class SpiralPostCoverState(private val setCovered: (Boolean) -> Unit) {
    private var isStarted = false
    private var isOverlaid = false
    private var last: Boolean? = null

    fun started(started: Boolean) {
        isStarted = started
        apply()
    }

    fun overlaid(overlaid: Boolean) {
        isOverlaid = overlaid
        apply()
    }

    private fun apply() {
        val covered = !isStarted || isOverlaid
        if (covered == last) return
        last = covered
        setCovered(covered)
    }
}
