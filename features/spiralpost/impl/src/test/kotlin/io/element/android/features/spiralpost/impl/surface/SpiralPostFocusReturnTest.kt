/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import android.accessibilityservice.AccessibilityServiceInfo
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers

/**
 * The 1.0.0 accessibility pass (`tb-viewer-close.log`): closing the viewer left TalkBack on the room's Back. Its focus goes back to the
 * post the person opened, or to what took its place.
 */
class SpiralPostFocusReturnTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var isReader = true
    private val focusReturn = SpiralPostFocusReturn(isReaderExploring = { isReader })
    private var isOpen by mutableStateOf(false)
    private var hasPost by mutableStateOf(true)
    private var hasDisc by mutableStateOf(true)
    private var isScreenShown by mutableStateOf(true)

    /** How the post sits on the screen. */
    private enum class Holder {
        /** A room's post row (`SpiralPostRowFrame`): the row's own stop under the post, the post's nodes in a group that says nothing. */
        RoomRow,

        /** A row that merges what it holds (a draft's card). */
        MergingRow,

        /** In no row: the catalogue's page. */
        None,
    }

    /**
     * A screen as a room's: Back at the top, the post's message ([holder]), the next message; the viewer over it all while open, the
     * screen's own nodes cleared under it (`underPostViewer`).
     */
    private fun showScreen(holder: Holder = Holder.RoomRow) {
        // TalkBack, as the system tells it: Compose places a reader's focus only while one explores by touch
        val manager = rule.activity.getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).setEnabled(true)
        shadowOf(manager).setTouchExplorationEnabled(true)
        shadowOf(manager).setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().then(if (isOpen) Modifier.clearAndSetSemantics {} else Modifier)) {
                    Box(Modifier.size(48.dp).testTag("back").clickable {}.semantics { contentDescription = "Back" })
                    Box(Modifier.height(100.dp))
                    if (hasPost) {
                        when (holder) {
                            Holder.RoomRow -> Box(Modifier.fillMaxWidth().semantics { isTraversalGroup = true }) {
                                Spacer(
                                    Modifier.matchParentSize().testTag("row").semantics {
                                        contentDescription = "Alice, Interactive, post"
                                        onClick { true }
                                    }
                                )
                                Box(Modifier.padding(horizontal = 40.dp).semantics(mergeDescendants = true) {}) { Post() }
                            }
                            Holder.MergingRow -> Box(
                                Modifier.fillMaxWidth().testTag("row").clickable {}.semantics(mergeDescendants = true) { contentDescription = "Alice, post" }
                            ) {
                                Post()
                            }
                            Holder.None -> Post()
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(80.dp).testTag("next").clickable {}.semantics { contentDescription = "Next message" })
                }
                if (isOpen) Box(Modifier.fillMaxSize().clickable {}.semantics { contentDescription = "Close" })
                if (isScreenShown) focusReturn.Effect()
            }
        }
    }

    private fun composeView(): View = rule.activity.window.decorView.findViewWith { it is RootForTest }!!

    private fun View.findViewWith(predicate: (View) -> Boolean): View? = when {
        predicate(this) -> this
        this is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findViewWith(predicate) }
        else -> null
    }

    /** The person moves TalkBack's focus to [tag] themselves (a swipe, a touch). */
    private fun focusByHand(tag: String) {
        val id = idOf(tag)
        rule.runOnUiThread { composeView().accessibilityNodeProvider.performAction(id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) }
    }

    @Composable
    private fun Post() {
        Box(Modifier.size(200.dp).then(focusReturn.place(POST))) {
            if (hasDisc) Box(Modifier.size(48.dp).testTag("disc").clickable {}.semantics { contentDescription = "Open full screen" })
        }
    }

    private fun openThenClose(returnFocus: Boolean = true, whileOpen: () -> Unit = {}, afterClose: () -> Unit = {}) {
        focusReturn.opened(POST)
        isOpen = true
        rule.waitForIdle()
        whileOpen()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        isOpen = false
        focusReturn.closed(returnFocus)
        afterClose()
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
    }

    /**
     * Where the reader's focus went last, as TalkBack hears it: the node of Compose's last «accessibility focused» event (the virtual id
     * is the high half of the event's source).
     */
    private fun focusedId(): Int? = rule.runOnIdle {
        val manager = rule.activity.getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).sentAccessibilityEvents
            .lastOrNull { it.eventType == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED }
            ?.let { (ReflectionHelpers.callInstanceMethod<Long>(it, "getSourceNodeId") ushr 32).toInt() }
    }

    private fun idOf(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().id

    @Test
    fun `closing the viewer puts the reader's focus on the post's row, not on Back`() {
        showScreen()
        openThenClose()
        assertThat(focusedId()).isEqualTo(idOf("row"))
        assertThat(focusReturn.request).isNull()
    }

    @Test
    fun `a row that merges the post gets the focus`() {
        showScreen(Holder.MergingRow)
        openThenClose()
        assertThat(focusedId()).isEqualTo(idOf("row"))
    }

    @Test
    fun `a post in no row gets the focus on its own stop, once it shows again`() {
        showScreen(Holder.None)
        // The app moves back into its row a moment after the close: its «Open full screen» only then
        openThenClose(
            whileOpen = { hasDisc = false },
            afterClose = {
                repeat(10) { rule.mainClock.advanceTimeByFrame() }
                hasDisc = true
            },
        )
        assertThat(focusedId()).isEqualTo(idOf("disc"))
    }

    @Test
    fun `a post in no row whose own stop never shows leaves the focus on the nearest stop, not on Back`() {
        showScreen(Holder.None)
        openThenClose(whileOpen = { hasDisc = false })
        assertThat(focusedId()).isEqualTo(idOf("next"))
    }

    @Test
    fun `a post gone while it was open leaves the focus on what took its place, never on Back`() {
        showScreen()
        openThenClose(whileOpen = { hasPost = false })
        assertThat(focusedId()).isEqualTo(idOf("next"))
    }

    @Test
    fun `a screen that goes before the focus is placed takes the close with it`() {
        showScreen(Holder.None)
        openThenClose(
            whileOpen = { hasDisc = false },
            afterClose = {
                Snapshot.sendApplyNotifications()
                repeat(3) { rule.mainClock.advanceTimeByFrame() }
                assertThat(focusReturn.request).isNotNull()
                // Room details, a thread, the app to the background: the viewer's place leaves the screen
                isScreenShown = false
                Snapshot.sendApplyNotifications()
                repeat(3) { rule.mainClock.advanceTimeByFrame() }
            },
        )
        assertThat(focusReturn.request).isNull()
        // Back on the screen later, the post showing again: nothing pulls the focus
        hasDisc = true
        isScreenShown = true
        rule.waitForIdle()
        assertThat(focusedId()).isNull()
    }

    @Test
    fun `a screen gone before the close's effect starts takes the close with it`() {
        focusReturn.opened(POST)
        focusReturn.closed(returnFocus = true)
        val request = focusReturn.request
        assertThat(request).isNotNull()
        // A composition whose effects never run: the screen goes in the frame of the close, before the effect's body starts, so the
        // body's own finally never runs
        val recomposer = Recomposer(StandardTestDispatcher())
        val composition = Composition(NoNodes, recomposer)
        val view = View(rule.activity)
        composition.setContent { CompositionLocalProvider(LocalView provides view) { focusReturn.Effect() } }
        assertThat(focusReturn.request).isSameInstanceAs(request)
        composition.setContent {}
        assertThat(focusReturn.request).isNull()
        composition.dispose()
        recomposer.cancel()
    }

    /** A composition that makes no nodes: an effect's only. */
    private object NoNodes : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) = Unit

        override fun insertBottomUp(index: Int, instance: Unit) = Unit

        override fun remove(index: Int, count: Int) = Unit

        override fun move(from: Int, to: Int, count: Int) = Unit

        override fun onClear() = Unit
    }

    @Test
    fun `a stop the person moved to while the post's own was awaited is theirs`() {
        showScreen(Holder.None)
        openThenClose(
            whileOpen = { hasDisc = false },
            afterClose = {
                repeat(10) { rule.mainClock.advanceTimeByFrame() }
                focusByHand("next")
                repeat(10) { rule.mainClock.advanceTimeByFrame() }
                hasDisc = true
            },
        )
        assertThat(focusedId()).isEqualTo(idOf("next"))
    }

    @Test
    fun `a post opened again while the focus is awaited never has it moved inside its viewer`() {
        showScreen(Holder.None)
        openThenClose(
            whileOpen = { hasDisc = false },
            afterClose = {
                repeat(10) { rule.mainClock.advanceTimeByFrame() }
                focusReturn.opened(POST)
                isOpen = true
            },
        )
        rule.mainClock.advanceTimeBy(3_000)
        rule.waitForIdle()
        assertThat(focusReturn.request).isNull()
        assertThat(focusedId()).isNull()
    }

    @Test
    fun `the wait for the post's own stop is a second at 120 Hz too`() = runTest {
        hasDisc = false
        showScreen(Holder.None)
        focusReturn.opened(POST)
        isReader = true
        focusReturn.closed(returnFocus = true)
        val request = focusReturn.request!!
        // Taken off the screen, so only this test's clock drives the wait
        isScreenShown = false
        rule.waitForIdle()
        val clock = object : MonotonicFrameClock {
            var nanos = 0L

            override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
                nanos += 8_333_333L
                return onFrame(nanos)
            }
        }
        val view = composeView()
        withContext(clock) { focusReturn.placeFocus(request, (view as RootForTest).semanticsOwner, view.accessibilityNodeProvider) }
        assertThat(focusedId()).isEqualTo(idOf("next"))
        assertThat(clock.nanos).isAtLeast(1_000_000_000L)
    }

    @Test
    fun `while it waits, no stop's node is made to ask whether the reader's focus is on it`() = runTest {
        hasDisc = false
        showScreen(Holder.None)
        focusReturn.opened(POST)
        focusReturn.closed(returnFocus = true)
        val request = focusReturn.request!!
        isScreenShown = false
        rule.waitForIdle()
        val clock = object : MonotonicFrameClock {
            var nanos = 0L

            override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
                nanos += 16_666_667L
                return onFrame(nanos)
            }
        }
        val view = composeView()
        val screen = view.accessibilityNodeProvider
        var made = 0
        // The screen's provider, counting the nodes asked of it
        val counting = object : AccessibilityNodeProvider() {
            override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? {
                made++
                return screen.createAccessibilityNodeInfo(virtualViewId)
            }

            override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?) = screen.performAction(virtualViewId, action, arguments)

            override fun findFocus(focus: Int): AccessibilityNodeInfo? = screen.findFocus(focus)
        }
        withContext(clock) { focusReturn.placeFocus(request, (view as RootForTest).semanticsOwner, counting) }
        assertThat(focusedId()).isEqualTo(idOf("next"))
        // A second of frames over the screen's stops with no reader's focus anywhere: nothing was made to find it
        assertThat(made).isEqualTo(0)
    }

    @Test
    fun `without a screen reader exploring nothing is asked`() {
        isReader = false
        showScreen()
        openThenClose()
        assertThat(focusReturn.request).isNull()
        assertThat(focusedId()).isNull()
    }

    @Test
    fun `a close under a ringing call leaves the focus be`() {
        showScreen()
        openThenClose(returnFocus = false)
        assertThat(focusedId()).isNull()
    }

    @Test
    fun `the nearest stop is the one in the place, then the closest up or down, then the smallest`() {
        val where = Rect(0f, 500f, 1000f, 800f)
        val back = 1 to Rect(0f, 0f, 100f, 100f)
        val page = 2 to Rect(0f, 0f, 1000f, 2000f)
        val inPlace = 3 to Rect(800f, 500f, 900f, 600f)
        val below = 4 to Rect(0f, 820f, 1000f, 900f)
        assertThat(nearestStop(listOf(back, page, inPlace, below), where)).isEqualTo(3)
        assertThat(nearestStop(listOf(back, below), where)).isEqualTo(4)
        assertThat(nearestStop(emptyList(), where)).isNull()
    }

    private companion object {
        val POST = EventId("\$post")
    }
}
