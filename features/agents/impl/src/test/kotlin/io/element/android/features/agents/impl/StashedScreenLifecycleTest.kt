/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl

import android.os.Parcelable
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.node.node
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.navmodel.backstack.operation.push
import com.bumble.appyx.testing.junit4.util.MainDispatcherRule
import com.bumble.appyx.testing.unit.common.helper.parentNodeTestHelper
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.architecture.BackstackView
import io.element.android.libraries.architecture.BaseFlowNode
import io.element.android.libraries.architecture.childNode
import kotlinx.parcelize.Parcelize
import org.junit.Rule
import org.junit.Test

/**
 * W5's screens show what they read while they are started (`collectShown`), so a screen under another must drop below STARTED. This is
 * the plan's question 4 (A19-A21 § 12): Appyx caps a stashed element at CREATED once the slide over it ended, and brings it back when the one over it goes.
 */
class StashedScreenLifecycleTest {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `a screen with another pushed over it is no longer started, and is again when that one goes`() {
        val flow = TwoScreensFlowNode(BuildContext.root(null))
        val helper = flow.parentNodeTestHelper()
        helper.moveTo(Lifecycle.State.RESUMED)
        helper.assertChildHasLifecycle(Screen.First, Lifecycle.State.RESUMED)

        flow.backstack.push(Screen.Second)
        // During the slide both are on screen; the transition handler says when it ends
        flow.finishTransitions()
        helper.assertChildHasLifecycle(Screen.Second, Lifecycle.State.RESUMED)
        helper.assertChildHasLifecycle(Screen.First, Lifecycle.State.CREATED)
        assertThat(flow.childNode(Screen.First)!!.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)).isFalse()

        flow.backstack.pop()
        flow.finishTransitions()
        helper.assertChildHasLifecycle(Screen.First, Lifecycle.State.RESUMED)
    }

    private fun TwoScreensFlowNode.finishTransitions() = backstack.onTransitionFinished(backstack.elements.value.map { it.key })

    private sealed interface Screen : Parcelable {
        @Parcelize
        data object First : Screen

        @Parcelize
        data object Second : Screen
    }

    private class TwoScreensFlowNode(buildContext: BuildContext) : BaseFlowNode<Screen>(
        backstack = BackStack(initialElement = Screen.First, savedStateMap = null),
        buildContext = buildContext,
        plugins = emptyList(),
    ) {
        override fun resolve(navTarget: Screen, buildContext: BuildContext): Node = node(buildContext) {}

        @Composable
        override fun View(modifier: Modifier) {
            BackstackView(modifier)
        }
    }
}
