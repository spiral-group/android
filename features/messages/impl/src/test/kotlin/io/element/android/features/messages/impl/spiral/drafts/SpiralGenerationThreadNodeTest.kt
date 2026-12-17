/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import android.os.Parcelable
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.UpNavigationHandler
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.navmodel.backstack.operation.push
import com.bumble.appyx.testing.junit4.util.MainDispatcherRule
import com.bumble.appyx.testing.unit.common.helper.parentNodeTestHelper
import com.google.common.truth.Truth.assertThat
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.libraries.architecture.BaseFlowNode
import io.element.android.libraries.architecture.childNode
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.designsystem.utils.snackbar.SpiralSnackbarText
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.parcelize.Parcelize
import org.junit.Rule
import org.junit.Test

/** A generation thread's screen as a node (I6 § 2.6.8, as `ThreadedMessagesNode` sets it up): it closes once sent, and gone it is forgotten. */
class SpiralGenerationThreadNodeTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    private val h = SpiralPostHostsHarness()
    private val threadId = ThreadId(h.draft.threadRoot.value)

    private sealed interface Target : Parcelable {
        @Parcelize
        data object Room : Target

        @Parcelize
        data object Thread : Target
    }

    private class ScreenNode(buildContext: BuildContext) : Node(buildContext) {
        @Composable
        override fun View(modifier: Modifier) = Unit
    }

    /** The thread's node, set up as `ThreadedMessagesNode`'s `init` does. */
    private class ThreadNode(buildContext: BuildContext, hosts: SpiralPostHosts, threadId: ThreadId) : Node(buildContext) {
        init {
            spiralGenerationThread(hosts, threadId)
        }

        @Composable
        override fun View(modifier: Modifier) = Unit
    }

    private var ups = 0

    /**
     * The room's screen with the thread pushed over it, as «Interactive post» opens it. Up from a child is the activity's back in the app,
     * which pops the back stack; here a plugin does just that.
     */
    private inner class RoomFlowNode(private val stack: BackStack<Target> = BackStack(initialElement = Target.Room, savedStateMap = null)) :
        BaseFlowNode<Target>(
            backstack = stack,
            buildContext = BuildContext.root(savedStateMap = null),
            plugins = listOf(
                object : UpNavigationHandler {
                    override fun handleUpNavigation(): Boolean {
                        ups++
                        stack.pop()
                        return true
                    }
                },
            ),
        ) {
        override fun resolve(navTarget: Target, buildContext: BuildContext): Node = when (navTarget) {
            Target.Room -> ScreenNode(buildContext)
            Target.Thread -> ThreadNode(buildContext, h.hosts, threadId)
        }

        @Composable
        override fun View(modifier: Modifier) = Unit
    }

    @Test
    fun `a thread opened over a room lands that room on the post sent into it, and says so once the thread is gone`() {
        val dm = h.group
        h.openedThreads.opened(h.draft.threadRoot, dm)
        val flow = RoomFlowNode()
        flow.parentNodeTestHelper()
        flow.updateLifecycleState(Lifecycle.State.RESUMED)
        flow.backstack.push(Target.Thread)
        assertThat(flow.childNode(Target.Thread)).isNotNull()

        h.sendDraft()
        h.outcome.complete(h.published)

        // Not Back to the room as it was and then a jump, which showed the room where the person left it first: the session's stack
        // puts the room, on the post, in place of the thread and of the room under it, and the room goes to the post once only
        assertThat(ups).isEqualTo(0)
        assertThat(h.routes.opened).containsExactly(HomeRoute.PublishedPost(threadRoomId = h.room.roomId, roomId = dm, postId = h.post))
        assertThat(h.openedThreads.publishedPosts.value).isEmpty()
        // Not while the thread still shows: its own snackbar would take the toast and be cut short with it
        assertThat(h.snackbar.current()).isNull()
        // The stack replaces the thread's screen
        flow.backstack.pop()
        flow.backstack.onTransitionFinished(flow.backstack.elements.value.map { it.key })
        assertThat(flow.childNode(Target.Thread)).isNull()
        // The room says where the post went
        assertThat(h.snackbar.current()?.spiralText).isEqualTo(
            SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_draft_published_into, listOf("Group")),
        )
        // Gone, it is forgotten: opened again by hand, it is the DM's
        assertThat(h.openedThreads.overRoom(h.draft.threadRoot)).isNull()
    }

    @Test
    fun `a thread opened over a room whose post went elsewhere goes back to that room as it was`() {
        h.openedThreads.opened(h.draft.threadRoot, RoomId("!other:server.org"))
        val flow = RoomFlowNode()
        flow.parentNodeTestHelper()
        flow.updateLifecycleState(Lifecycle.State.RESUMED)
        flow.backstack.push(Target.Thread)

        h.sendDraft()
        h.outcome.complete(h.published)

        assertThat(ups).isEqualTo(1)
        assertThat(h.routes.opened).isEmpty()
        flow.backstack.onTransitionFinished(flow.backstack.elements.value.map { it.key })
        assertThat(flow.childNode(Target.Thread)).isNull()
        assertThat(h.snackbar.current()?.spiralText).isEqualTo(
            SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_draft_published_into, listOf("Group")),
        )
    }

    @Test
    fun `a thread opened by hand stays open after a send`() {
        val flow = RoomFlowNode()
        flow.parentNodeTestHelper()
        flow.updateLifecycleState(Lifecycle.State.RESUMED)
        flow.backstack.push(Target.Thread)

        h.sendDraft()
        h.outcome.complete(h.published)

        assertThat(ups).isEqualTo(0)
        assertThat(flow.childNode(Target.Thread)).isNotNull()
    }
}

/** The message the dispatcher's hosts would show now. */
private fun SnackbarDispatcher.current(): SnackbarMessage? = runBlocking { snackbarMessage.first() }
