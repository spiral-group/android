/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.post

import android.os.Looper
import androidx.compose.runtime.saveable.SaverScope
import androidx.lifecycle.Lifecycle
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.state.SavedStateMap
import com.bumble.appyx.testing.unit.common.helper.nodeTestHelper
import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.api.FeedEntryPoint
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedOnScreen
import io.element.android.features.feed.test.FakeFeedEntryPoint
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.feed.test.A_POST_ID
import io.element.android.libraries.feed.test.FakeFeedEngagement
import io.element.android.libraries.feed.test.FakeFeedService
import io.element.android.libraries.feed.test.FakeFeedStore
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.permalink.FakePermalinkParser
import io.element.android.libraries.spiralpush.api.SpiralNotificationCleaner
import io.element.android.libraries.spiralpush.api.SpiralOnScreen
import io.element.android.libraries.spiralpush.api.SpiralTarget
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The node's part of a rebuilt page: what it saves and restores, and when a delete's answer closes it. */
class FeedPostNodeTest : RobolectricTest() {
    private val deletes = FeedPostDeletes()

    /** Whether the page was in its parent's stack yet, each time it asked to close: as LoggedInFlowNode finds it, by identity. */
    private val closes = mutableListOf<Boolean>()
    private var isInStack = false

    @Test
    fun `a page rebuilt after its delete was answered closes once it is in the stack, also when another page covers it`() {
        deletes.begin(A_POST_ID).complete(null)
        val node = aNode(savedState = FeedPostSavedState.NEW.copy(isDeleting = true).saved())
        // Created and never started, as under another page; Appyx creates it before its stack holds it
        node.nodeTestHelper().moveToStateAndCheck(Lifecycle.State.CREATED) {
            isInStack = true
            shadowOf(Looper.getMainLooper()).idle()
            assertThat(closes).containsExactly(true)
        }
    }

    @Test
    fun `a page destroyed before its settle landed closes nothing and leaves the answer for the next`() {
        deletes.begin(A_POST_ID).complete(null)
        val node = aNode(savedState = FeedPostSavedState.NEW.copy(isDeleting = true).saved())
        // Created, its settle posted, then destroyed before the main thread runs it
        node.nodeTestHelper().moveTo(Lifecycle.State.DESTROYED)
        isInStack = true
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(closes).isEmpty()
        assertThat(deletes.answer(A_POST_ID)).isNotNull()
    }

    @Test
    fun `what the page saves comes back to the page rebuilt from it`() {
        val state = FeedPostSavedState(isDeleting = false, hasAcceptedRules = true, draft = FeedCommentDraft("Half a thought", replyToId = "c1"))
        val node = aNode(savedState = state.saved())
        val saved = node.saveInstanceState(SaverScope { true })
        assertThat(FeedPostSavedState.restore(saved)).isEqualTo(state)
    }

    /** A node's saved state as Appyx writes it, with this page's own over it. */
    private fun FeedPostSavedState.saved(): SavedStateMap = aNode(savedState = null).saveInstanceState(SaverScope { true }).toMutableMap().also(::save)

    private fun aNode(savedState: SavedStateMap?) = FeedPostNode(
        buildContext = BuildContext.root(savedState),
        plugins = listOf(FeedTarget.Post(A_POST_ID), callback),
        service = FakeFeedService(),
        store = FakeFeedStore(),
        engagement = FakeFeedEngagement(),
        matrixClient = FakeMatrixClient(),
        snackbarDispatcher = SnackbarDispatcher(),
        entryPoint = FakeFeedEntryPoint(),
        sessionCoroutineScope = CoroutineScope(Dispatchers.Unconfined),
        feedOnScreen = FeedOnScreen(),
        permalinkParser = FakePermalinkParser(),
        spiralOnScreen = onScreen,
        spiralNotificationCleaner = cleaner,
        deletes = deletes,
        commentDrafts = FeedCommentDraftsMemory(),
    )

    private val callback = object : FeedEntryPoint.Callback {
        override fun close() {
            closes += isInStack
        }

        override fun open(target: FeedTarget) = Unit

        override fun openRoom(roomId: RoomId) = Unit

        override fun openLink(permalink: PermalinkData) = Unit
    }

    private val onScreen = object : SpiralOnScreen {
        override val shown: StateFlow<SpiralOnScreen.Shown?> = MutableStateFlow(null)

        override fun show(sessionId: SessionId, target: SpiralTarget) = Unit

        override fun hide(sessionId: SessionId, target: SpiralTarget) = Unit
    }

    private val cleaner = object : SpiralNotificationCleaner {
        override fun clear(sessionId: SessionId, target: SpiralTarget) = Unit

        override fun clearAll(sessionId: SessionId) = Unit
    }
}
