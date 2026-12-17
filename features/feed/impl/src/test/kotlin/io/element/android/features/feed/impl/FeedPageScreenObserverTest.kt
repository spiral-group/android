/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl

import androidx.lifecycle.Lifecycle
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.testing.unit.common.helper.nodeTestHelper
import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.impl.activity.FeedActivityNode
import io.element.android.features.feed.impl.components.FeedOnScreen
import io.element.android.features.feed.impl.notices.FeedNoticesNode
import io.element.android.features.feed.test.FakeFeedEntryPoint
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.feed.test.FakeFeedService
import io.element.android.libraries.feed.test.FakeFeedStore
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.spiralpush.api.SpiralNotificationCleaner
import io.element.android.libraries.spiralpush.api.SpiralOnScreen
import io.element.android.libraries.spiralpush.api.SpiralTarget
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Test

/** A13 commit 8's paths: while the activity or the notices are open their pushes show nothing, and opening them takes theirs away. */
class FeedPageScreenObserverTest : RobolectricTest() {
    private val onScreen = object : SpiralOnScreen {
        val state = MutableStateFlow<SpiralOnScreen.Shown?>(null)
        override val shown: StateFlow<SpiralOnScreen.Shown?> = state

        override fun show(sessionId: SessionId, target: SpiralTarget) {
            state.value = SpiralOnScreen.Shown(sessionId, target)
        }

        override fun hide(sessionId: SessionId, target: SpiralTarget) {
            if (state.value?.target == target) state.value = null
        }
    }
    private val cleared = mutableListOf<SpiralTarget>()
    private val cleaner = object : SpiralNotificationCleaner {
        override fun clear(sessionId: SessionId, target: SpiralTarget) {
            cleared += target
        }

        override fun clearAll(sessionId: SessionId) = Unit
    }
    private val client = FakeMatrixClient()

    @Test
    fun `the activity's page registers for the activity's notifications`() {
        check(activity(), SpiralTarget.Activity)
    }

    @Test
    fun `the notices' page registers for the notices' notifications`() {
        check(notices(), SpiralTarget.Notices)
    }

    private fun check(node: Node, target: SpiralTarget) {
        val helper = node.nodeTestHelper()
        helper.moveToStateAndCheck(Lifecycle.State.RESUMED) {
            assertThat(onScreen.shown.value).isEqualTo(SpiralOnScreen.Shown(client.sessionId, target))
            assertThat(cleared).containsExactly(target)
        }
        helper.moveToStateAndCheck(Lifecycle.State.STARTED) {
            assertThat(onScreen.shown.value).isNull()
        }
    }

    private fun activity() = FeedActivityNode(
        buildContext = BuildContext.root(null),
        plugins = emptyList(),
        service = FakeFeedService(),
        store = FakeFeedStore(),
        matrixClient = client,
        snackbarDispatcher = SnackbarDispatcher(),
        entryPoint = FakeFeedEntryPoint(),
        feedOnScreen = FeedOnScreen(),
        spiralOnScreen = onScreen,
        spiralNotificationCleaner = cleaner,
    )

    private fun notices() = FeedNoticesNode(
        buildContext = BuildContext.root(null),
        plugins = emptyList(),
        service = FakeFeedService(),
        store = FakeFeedStore(),
        matrixClient = client,
        snackbarDispatcher = SnackbarDispatcher(),
        entryPoint = FakeFeedEntryPoint(),
        feedOnScreen = FeedOnScreen(),
        spiralOnScreen = onScreen,
        spiralNotificationCleaner = cleaner,
    )
}
