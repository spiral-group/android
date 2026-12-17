/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.posts

import android.os.Parcelable
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.testing.junit4.util.MainDispatcherRule
import com.bumble.appyx.testing.unit.common.helper.parentNodeTestHelper
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralPostCover
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.features.spiralpost.api.SpiralPostTimeline
import io.element.android.libraries.architecture.BaseFlowNode
import io.element.android.libraries.architecture.childNode
import io.element.android.libraries.architecture.overlay.Overlay
import io.element.android.libraries.architecture.overlay.operation.hide
import io.element.android.libraries.architecture.overlay.operation.show
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.parcelize.Parcelize
import org.junit.Rule
import org.junit.Test

/** W9 § 4.4, § 4.5.7: a full-screen viewer over a started timeline covers its posts, as another screen over it does. */
class SpiralPostCoverTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    private class RecordingTimeline : SpiralPostTimeline {
        val covered = mutableListOf<Boolean>()

        @Composable
        override fun Post(post: SpiralPostRef, modifier: Modifier, onLongClick: (() -> Unit)?, cover: @Composable (SpiralPostCover) -> Unit) = Unit

        override fun tapToOpen(post: SpiralPostRef) = Unit

        override fun retry(post: SpiralPostRef) = Unit

        override fun expand(post: SpiralPostRef) = Unit

        @Composable
        override fun Viewer(over: @Composable () -> Unit) = over()

        override val isViewerOpen = MutableStateFlow(false)

        override fun setCovered(covered: Boolean) {
            this.covered += covered
        }

        override fun close() = Unit
    }

    private sealed interface Target : Parcelable {
        @Parcelize
        data object Timeline : Target

        @Parcelize
        data object MediaViewer : Target
    }

    private class TimelineNode(buildContext: BuildContext, factory: SpiralPostTimeline.Factory) : Node(buildContext) {
        init {
            spiralPostTimeline(factory)
        }
    }

    private class ViewerNode(buildContext: BuildContext) : Node(buildContext) {
        @Composable
        override fun View(modifier: Modifier) = Unit
    }

    /** A room's flow as far as posts care: a timeline in its back stack, the media viewer in its overlay (as MessagesFlowNode). */
    private class RoomFlowNode(private val factory: SpiralPostTimeline.Factory) : BaseFlowNode<Target>(
        backstack = BackStack(initialElement = Target.Timeline, savedStateMap = null),
        overlay = Overlay(savedStateMap = null),
        buildContext = BuildContext.root(savedStateMap = null),
        plugins = emptyList(),
    ) {
        override fun resolve(navTarget: Target, buildContext: BuildContext): Node = when (navTarget) {
            Target.Timeline -> TimelineNode(buildContext, factory)
            Target.MediaViewer -> ViewerNode(buildContext)
        }

        @Composable
        override fun View(modifier: Modifier) = Unit
    }

    @Test
    fun `a timeline's posts are covered while its flow shows the media viewer over it`() {
        val timeline = RecordingTimeline()
        val flow = RoomFlowNode { timeline }
        flow.parentNodeTestHelper()
        flow.updateLifecycleState(Lifecycle.State.RESUMED)
        assertThat(flow.childNode(Target.Timeline)).isNotNull()
        assertThat(timeline.covered.last()).isFalse()
        flow.overlay.show(Target.MediaViewer)
        assertThat(timeline.covered.last()).isTrue()
        flow.overlay.hide()
        assertThat(timeline.covered.last()).isFalse()
    }

    @Test
    fun `an overlay covers while one of its elements is shown`() {
        val overlay = Overlay<String>(savedStateMap = null)
        assertThat(covers(overlay.elements.value)).isFalse()
        overlay.show("media viewer")
        assertThat(covers(overlay.elements.value)).isTrue()
        overlay.hide()
        assertThat(covers(overlay.elements.value)).isFalse()
    }

    @Test
    fun `posts are covered while the screen is stopped or something is over it, and told only of a change`() {
        val told = mutableListOf<Boolean>()
        val cover = SpiralPostCoverState { told += it }
        cover.started(true)
        cover.overlaid(true)
        // The viewer's own start and stop don't uncover the room under it
        cover.started(false)
        cover.started(true)
        cover.overlaid(false)
        cover.started(false)
        assertThat(told).containsExactly(false, true, false, true).inOrder()
    }
}
