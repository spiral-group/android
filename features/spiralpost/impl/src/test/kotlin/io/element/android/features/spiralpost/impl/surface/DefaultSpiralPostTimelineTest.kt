/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import android.content.Context
import android.os.Looper
import android.view.accessibility.AccessibilityManager
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralPostNotice
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.features.spiralpost.impl.registry.FakeSpiralPostRow
import io.element.android.features.spiralpost.impl.registry.SpiralPostRegistry
import io.element.android.features.spiralpost.impl.registry.SpiralPostWorld
import io.element.android.features.spiralpost.impl.session.DefaultSpiralPostNotices
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostOpening
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast
import java.time.Duration

/**
 * The timeline's wiring of the viewer (W9 § 4.8): the app's own ask, the reader's close, an incoming call's ring; and the room's posts'
 * notices, told by the timeline on screen.
 */
class DefaultSpiralPostTimelineTest : RobolectricTest() {
    private val foreground = FakeAppForegroundStateService()

    private val room = FakeBaseRoom()

    // Rust's answer, faked: what came in the clear stays shut once the room is encrypted (rings-and-clear-posts-1.0.5 § B3)
    private var sdkFails = false
    private val rules = FakeSpiralPostArtifacts(
        openingResult = { cameInClear, isEncrypted ->
            if (sdkFails) error("panicked")
            when {
                isEncrypted == null -> SpiralPostOpening.RoomNotKnown
                cameInClear && isEncrypted -> SpiralPostOpening.SentInClear
                else -> SpiralPostOpening.Opens
            }
        },
    )

    private fun TestScope.timelineOver(
        world: SpiralPostWorld,
        notices: DefaultSpiralPostNotices = DefaultSpiralPostNotices(),
        kept: SpiralPostKeptViewer = SpiralPostKeptViewer(backgroundScope),
    ): DefaultSpiralPostTimeline {
        world.show("a")
        advanceTimeBy(SpiralPostRegistry.SETTLE_MILLIS + SpiralPostRegistry.STILL_AFTER_MILLIS + 10)
        runCurrent()
        return newTimeline(world, notices, kept)
    }

    /** A timeline over [world]'s registry as a screen makes it: covered until its node starts. */
    private fun TestScope.newTimeline(
        world: SpiralPostWorld,
        notices: DefaultSpiralPostNotices = DefaultSpiralPostNotices(),
        kept: SpiralPostKeptViewer = SpiralPostKeptViewer(backgroundScope),
    ): DefaultSpiralPostTimeline {
        return DefaultSpiralPostTimeline(
            registry = world.registry,
            context = ApplicationProvider.getApplicationContext(),
            foreground = foreground,
            room = room,
            viewers = DefaultSpiralPostViewers(),
            notices = notices,
            rules = rules,
            kept = kept,
        ).also { idle() }
    }

    private fun SpiralPostWorld.ref(name: String) = post(name).let {
        SpiralPostRef(it.eventId, it.sha256, it.code, it.runtime, UserId("@alice:server.org"), "Lunch")
    }

    private fun TestScope.idle() {
        repeat(3) {
            runCurrent()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `a row hands the registry its post's title, which the post's page is named by`() = runTest {
        val world = SpiralPostWorld(this)
        val source = world.ref("a").source()
        assertThat(source).isEqualTo(world.post("a").copy(title = "Lunch"))
        world.close()
    }

    @Test
    fun `a post's shown rows are counted from its own top, and none are said while all of it shows`() {
        // A post 600 tall at 100 in the window, its top 150 px under the room's bar at 250
        assertThat(shownRows(top = 100, shownTop = 250, shownBottom = 700, height = 600)).isEqualTo(150 until 600)
        // Its bottom past the list's end at 500
        assertThat(shownRows(top = 100, shownTop = 100, shownBottom = 500, height = 600)).isEqualTo(0 until 400)
        assertThat(shownRows(top = 100, shownTop = 100, shownBottom = 700, height = 600)).isNull()
        // Wholly hidden: no row shows
        assertThat(shownRows(top = 100, shownTop = 250, shownBottom = 250, height = 600)!!.isEmpty()).isTrue()
    }

    @Test
    fun `the app's own ask opens the post a row shows, and nothing for a post no row shows`() = runTest {
        val world = SpiralPostWorld(this)
        val timeline = timelineOver(world)
        val instance = world.slots.bindings.getValue(0).instance
        instance.requestExpand()
        idle()
        assertThat(timeline.openPost.value).isNull()

        val forget = timeline.track(world.ref("a"))
        instance.requestExpand()
        idle()
        assertThat(timeline.openPost.value).isEqualTo(world.ref("a"))
        assertThat(timeline.isViewerOpen.value).isTrue()
        forget()
        timeline.close()
    }

    @Test
    fun `close shuts the viewer even when the registry already let the post go`() = runTest {
        val world = SpiralPostWorld(this)
        val timeline = timelineOver(world)
        timeline.expand(world.ref("a"))
        idle()
        assertThat(timeline.openPost.value).isNotNull()
        // The registry and the viewer disagree for a moment: ✕ must still close what shows
        world.registry.collapse()
        timeline.closeViewer()
        assertThat(timeline.openPost.value).isNull()
        timeline.close()
    }

    @Test
    fun `an incoming call's ring closes the viewer`() = runTest {
        val world = SpiralPostWorld(this)
        val timeline = timelineOver(world)
        timeline.expand(world.ref("a"))
        idle()
        foreground.updateHasRingingCall(true)
        idle()
        assertThat(timeline.openPost.value).isNull()
        assertThat(world.registry.expanded.value).isNull()
        timeline.close()
    }

    @Test
    fun `a post that came in the clear leaves the viewer and stops once the room is encrypted`() = runTest {
        room.givenRoomInfo(aRoomInfo(isEncrypted = false))
        val world = SpiralPostWorld(this)
        val timeline = timelineOver(world)
        val post = world.ref("a").copy(cameInClear = true)
        val forget = timeline.track(post)
        timeline.expand(post)
        idle()
        assertThat(timeline.openPost.value).isNotNull()
        room.givenRoomInfo(aRoomInfo(isEncrypted = true))
        idle()
        assertThat(timeline.openPost.value).isNull()
        assertThat(world.registry.expanded.value).isNull()
        assertThat(world.slots.calls).contains("unmount 0")
        forget()
        timeline.close()
    }

    @Test
    fun `a failure of the SDK's answer when the room's encryption changes stops a post that came in the clear`() = runTest {
        room.givenRoomInfo(aRoomInfo(isEncrypted = false))
        val world = SpiralPostWorld(this)
        val timeline = timelineOver(world)
        val post = world.ref("a").copy(cameInClear = true)
        val forget = timeline.track(post)
        timeline.expand(post)
        idle()
        sdkFails = true
        room.givenRoomInfo(aRoomInfo(isEncrypted = true))
        idle()
        assertThat(timeline.openPost.value).isNull()
        assertThat(world.slots.calls).contains("unmount 0")
        forget()
        timeline.close()
    }

    @Test
    fun `a refused post runs again once its row holds a version that didn't come in the clear, as Rust then answers opens`() = runTest {
        room.givenRoomInfo(aRoomInfo(isEncrypted = false))
        val world = SpiralPostWorld(this)
        val timeline = timelineOver(world)
        val clear = world.ref("a").copy(cameInClear = true)
        val forgetClear = timeline.track(clear)
        room.givenRoomInfo(aRoomInfo(isEncrypted = true))
        idle()
        assertThat(world.slots.calls).contains("unmount 0")
        val mountsWhenRefused = world.slots.mounts.count { it.second == "a" }
        forgetClear()
        // The encrypted version (rings-and-clear-posts-1.0.5 § B2): same event, the fact turned
        val forget = timeline.track(clear.copy(cameInClear = false))
        world.show("a", top = 120)
        advanceTimeBy(SpiralPostRegistry.SETTLE_MILLIS + SpiralPostRegistry.STILL_AFTER_MILLIS + 10)
        idle()
        assertThat(world.slots.mounts.count { it.second == "a" }).isGreaterThan(mountsWhenRefused)
        forget()
        timeline.close()
    }

    @Test
    fun `an encrypted post stays open when the room becomes encrypted`() = runTest {
        room.givenRoomInfo(aRoomInfo(isEncrypted = false))
        val world = SpiralPostWorld(this)
        val timeline = timelineOver(world)
        val post = world.ref("a")
        val forget = timeline.track(post)
        timeline.expand(post)
        idle()
        room.givenRoomInfo(aRoomInfo(isEncrypted = true))
        idle()
        assertThat(timeline.openPost.value).isNotNull()
        assertThat(world.slots.calls).doesNotContain("unmount 0")
        forget()
        timeline.close()
    }

    /** TalkBack on, as the system tells it: a reader explores by touch. */
    private fun readerExplores() {
        val manager = ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).setEnabled(true)
        shadowOf(manager).setTouchExplorationEnabled(true)
    }

    private fun TestScope.openOnShow(world: SpiralPostWorld): DefaultSpiralPostTimeline {
        readerExplores()
        val timeline = timelineOver(world)
        timeline.setCovered(false)
        timeline.expand(world.ref("a"))
        idle()
        assertThat(timeline.openPost.value).isNotNull()
        return timeline
    }

    @Test
    fun `a close by ✕ asks for the reader's focus back on the post`() = runTest {
        val world = SpiralPostWorld(this)
        val timeline = openOnShow(world)
        timeline.closeViewer()
        idle()
        assertThat(timeline.focusRequest?.eventId).isEqualTo(world.ref("a").eventId)
        timeline.close()
    }

    @Test
    fun `a close by Back asks for the reader's focus back on the post`() = runTest {
        val world = SpiralPostWorld(this)
        val timeline = openOnShow(world)
        timeline.back.handleOnBackPressed()
        idle()
        assertThat(timeline.openPost.value).isNull()
        assertThat(timeline.focusRequest?.eventId).isEqualTo(world.ref("a").eventId)
        timeline.close()
    }

    @Test
    fun `the ring's close leaves the reader's focus to the call`() = runTest {
        val world = SpiralPostWorld(this)
        val timeline = openOnShow(world)
        foreground.updateHasRingingCall(true)
        idle()
        assertThat(timeline.openPost.value).isNull()
        assertThat(timeline.focusRequest).isNull()
        timeline.close()
    }

    @Test
    fun `a close while the screen is covered asks for no focus`() = runTest {
        val world = SpiralPostWorld(this)
        val timeline = openOnShow(world)
        // Another screen comes over the room: the viewer stays under it, its post stopped
        timeline.setCovered(true)
        idle()
        assertThat(timeline.openPost.value).isNotNull()
        // And the registry closes it there (the post refused meanwhile, say)
        world.registry.collapse()
        idle()
        assertThat(timeline.openPost.value).isNull()
        assertThat(timeline.focusRequest).isNull()
        timeline.close()
    }

    @Test
    fun `a close not yet acted on is dropped once the screen is covered`() = runTest {
        val world = SpiralPostWorld(this)
        val timeline = openOnShow(world)
        timeline.closeViewer()
        idle()
        assertThat(timeline.focusRequest).isNotNull()
        timeline.setCovered(true)
        assertThat(timeline.focusRequest).isNull()
        timeline.close()
    }

    @Test
    fun `a move that didn't count is toasted once per refused write, by the timeline on screen, and never told again`() = runTest {
        val world = SpiralPostWorld(this)
        val notices = DefaultSpiralPostNotices()
        val timeline = timelineOver(world, notices)
        timeline.setCovered(false)
        idle()
        notices.tell(SpiralPostNotice.MoveDidNotCount(world.post("a").eventId))
        idle()
        assertThat(ShadowToast.shownToastCount()).isEqualTo(1)
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo("Someone moved first, so your move didn't count.")
        // Covered and back (another screen over it, the app to the background and back): nothing is told again
        timeline.setCovered(true)
        idle()
        timeline.setCovered(false)
        idle()
        assertThat(ShadowToast.shownToastCount()).isEqualTo(1)
        // Another refused write: its own toast
        notices.tell(SpiralPostNotice.MoveDidNotCount(world.post("a").eventId))
        idle()
        assertThat(ShadowToast.shownToastCount()).isEqualTo(2)
        timeline.close()
        notices.tell(SpiralPostNotice.MoveDidNotCount(world.post("a").eventId))
        idle()
        assertThat(ShadowToast.shownToastCount()).isEqualTo(2)
    }

    @Test
    fun `a covered timeline toasts nothing, then or later, as the screen over it is the one that tells`() = runTest {
        val world = SpiralPostWorld(this)
        val notices = DefaultSpiralPostNotices()
        val timeline = timelineOver(world, notices)
        timeline.setCovered(true)
        idle()
        notices.tell(SpiralPostNotice.MoveDidNotCount(EventId("\$post")))
        idle()
        timeline.setCovered(false)
        idle()
        assertThat(ShadowToast.shownToastCount()).isEqualTo(0)
        timeline.close()
    }

    @Test
    fun `a move that didn't count replaces the toast of the one before, as iOS's indicator of one id does`() = runTest {
        val world = SpiralPostWorld(this)
        val notices = DefaultSpiralPostNotices()
        val timeline = timelineOver(world, notices)
        timeline.setCovered(false)
        idle()
        val toasts = List(3) {
            notices.tell(SpiralPostNotice.MoveDidNotCount(world.post("a").eventId))
            idle()
            ShadowToast.getLatestToast()
        }
        assertThat(toasts.distinct()).hasSize(3)
        // A fast game's refusals in a row never queue the same sentence: each one takes the last one's place
        assertThat(toasts.map { shadowOf(it).isCancelled }).containsExactly(true, true, false).inOrder()
        timeline.close()
    }

    @Test
    fun `leaving the room takes its toast away, so it never shows over the room list`() = runTest {
        val world = SpiralPostWorld(this)
        val notices = DefaultSpiralPostNotices()
        val timeline = timelineOver(world, notices)
        timeline.setCovered(false)
        idle()
        notices.tell(SpiralPostNotice.MoveDidNotCount(world.post("a").eventId))
        idle()
        val toast = ShadowToast.getLatestToast()
        assertThat(shadowOf(toast).isCancelled).isFalse()
        timeline.close()
        assertThat(shadowOf(toast).isCancelled).isTrue()
    }

    @Test
    fun `one refusal is one toast with the room covered by a thread over the same room`() = runTest {
        val notices = DefaultSpiralPostNotices()
        val room = timelineOver(SpiralPostWorld(this), notices)
        val thread = timelineOver(SpiralPostWorld(this), notices)
        room.setCovered(true)
        thread.setCovered(false)
        idle()
        notices.tell(SpiralPostNotice.MoveDidNotCount(EventId("\$post")))
        idle()
        assertThat(ShadowToast.shownToastCount()).isEqualTo(1)
        room.close()
        thread.close()
    }

    @Test
    fun `a refusal while the post is open full screen is toasted over the viewer`() = runTest {
        val world = SpiralPostWorld(this)
        val notices = DefaultSpiralPostNotices()
        val timeline = timelineOver(world, notices)
        timeline.setCovered(false)
        idle()
        timeline.expand(world.ref("a"))
        idle()
        assertThat(timeline.openPost.value).isNotNull()
        notices.tell(SpiralPostNotice.MoveDidNotCount(world.post("a").eventId))
        idle()
        assertThat(ShadowToast.shownToastCount()).isEqualTo(1)
        timeline.close()
    }

    @Test
    fun `a viewer open as its screen went opens again on its post in the screen made anew, showing the picture it had`() = runTest {
        val kept = SpiralPostKeptViewer(backgroundScope)
        val world = SpiralPostWorld(this)
        val timeline = timelineOver(world, kept = kept)
        timeline.setCovered(false)
        val forget = timeline.track(world.ref("a"))
        timeline.expand(world.ref("a"))
        world.registry.viewerMoved(world.id("a"), FakeSpiralPostRow("viewer", world.slots.calls, width = 1_080, height = 2_000))
        idle()
        assertThat(timeline.keptOpen.value).isEqualTo(world.id("a"))
        // The person goes to the phone's settings: the viewer stays, its page's picture taken for it
        foreground.givenIsInForeground(false)
        idle()
        advanceTimeBy(1_000)
        idle()
        assertThat(timeline.openPost.value).isEqualTo(world.ref("a"))
        // A new text size: the screen goes, to be made anew
        forget()
        timeline.isRecreating = { true }
        timeline.close()

        // The screen made anew, from its saved state
        foreground.givenIsInForeground(true)
        val again = SpiralPostWorld(this)
        val restored = newTimeline(again, kept = kept)
        restored.restoreViewer(again.id("a"))
        restored.setCovered(false)
        idle()
        assertThat(restored.keptOpen.value).isEqualTo(again.id("a"))
        val forgetAgain = restored.track(again.ref("a"))
        again.show("a")
        restored.attached(again.ref("a"))
        idle()
        assertThat(restored.openPost.value).isEqualTo(again.ref("a"))
        assertThat(restored.isViewerOpen.value).isTrue()
        assertThat(again.registry.expanded.value).isEqualTo(again.id("a"))
        assertThat(again.state("a").viewerPicture).isEqualTo("picture of a")
        // Back closes it, as any viewer
        assertThat(restored.back.isEnabled).isTrue()
        restored.back.handleOnBackPressed()
        idle()
        assertThat(restored.openPost.value).isNull()
        assertThat(again.registry.expanded.value).isNull()
        assertThat(restored.keptOpen.value).isNull()
        forgetAgain()
        restored.close()
    }

    @Test
    fun `a viewer to open again whose row doesn't come in time stays shut when the person scrolls to the post later`() = runTest {
        val world = SpiralPostWorld(this)
        val timeline = newTimeline(world)
        timeline.restoreViewer(world.id("a"))
        // Not on show yet: the window hasn't started
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(REOPEN_WINDOW_MILLIS * 2))
        idle()
        assertThat(timeline.keptOpen.value).isEqualTo(world.id("a"))
        timeline.setCovered(false)
        idle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(REOPEN_WINDOW_MILLIS + 1))
        idle()
        assertThat(timeline.keptOpen.value).isNull()

        val forget = timeline.track(world.ref("a"))
        world.show("a")
        timeline.attached(world.ref("a"))
        idle()
        assertThat(timeline.openPost.value).isNull()
        assertThat(world.registry.expanded.value).isNull()
        forget()
        timeline.close()
    }

    @Test
    fun `another post's row coming first opens nothing, and the kept picture is another post's for nobody`() = runTest {
        val kept = SpiralPostKeptViewer(backgroundScope)
        kept.keep(room.sessionId, EventId("\$b"), "picture of b")
        val world = SpiralPostWorld(this)
        val timeline = newTimeline(world, kept = kept)
        timeline.setCovered(false)
        timeline.restoreViewer(world.id("a"))
        world.show("b")
        timeline.attached(world.ref("b"))
        idle()
        assertThat(timeline.openPost.value).isNull()
        world.show("a")
        timeline.attached(world.ref("a"))
        idle()
        assertThat(timeline.openPost.value).isEqualTo(world.ref("a"))
        assertThat(world.state("a").viewerPicture).isNull()
        timeline.close()
    }

    @Test
    fun `a screen that goes for good leaves no picture of its viewer behind`() = runTest {
        val kept = SpiralPostKeptViewer(backgroundScope)
        val world = SpiralPostWorld(this)
        val timeline = timelineOver(world, kept = kept)
        timeline.setCovered(false)
        val forget = timeline.track(world.ref("a"))
        timeline.expand(world.ref("a"))
        world.registry.viewerMoved(world.id("a"), FakeSpiralPostRow("viewer", world.slots.calls, width = 1_080, height = 2_000))
        foreground.givenIsInForeground(false)
        idle()
        advanceTimeBy(1_000)
        idle()
        assertThat(world.registry.viewerStandIn(world.id("a"))).isNotNull()
        // A sign-out, or a jump to another room: no recreation is coming
        forget()
        timeline.close()
        assertThat(kept.take(room.sessionId, world.id("a"))).isNull()
    }

    @Test
    fun `the person closing the viewer ends a reopen still waiting for its row`() = runTest {
        val world = SpiralPostWorld(this)
        val timeline = newTimeline(world)
        timeline.setCovered(false)
        timeline.restoreViewer(world.id("a"))
        idle()
        assertThat(timeline.keptOpen.value).isEqualTo(world.id("a"))
        timeline.closeViewer()
        idle()
        assertThat(timeline.keptOpen.value).isNull()
        val forget = timeline.track(world.ref("a"))
        world.show("a")
        timeline.attached(world.ref("a"))
        idle()
        assertThat(timeline.openPost.value).isNull()
        forget()
        timeline.close()
    }

    @Test
    fun `Back is the open viewer's only while its timeline is on show, never under a screen over it`() = runTest {
        val world = SpiralPostWorld(this)
        val timeline = timelineOver(world)
        timeline.setCovered(false)
        val forget = timeline.track(world.ref("a"))
        timeline.expand(world.ref("a"))
        idle()
        assertThat(timeline.back.isEnabled).isTrue()
        // The media viewer over the room keeps the room's screen started: its Back is its own
        timeline.setCovered(true)
        idle()
        assertThat(timeline.openPost.value).isEqualTo(world.ref("a"))
        assertThat(timeline.back.isEnabled).isFalse()
        timeline.setCovered(false)
        idle()
        assertThat(timeline.back.isEnabled).isTrue()
        forget()
        timeline.close()
    }
}
