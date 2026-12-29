/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)

package io.element.android.features.messages.impl.spiral.drafts

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.R
import io.element.android.features.messages.impl.crypto.sendfailure.VerifiedUserSendFailure
import io.element.android.features.messages.impl.spiral.posts.underPostViewer
import io.element.android.features.spiralpost.api.SpiralRefusalAnswer
import io.element.android.features.spiralpost.api.SpiralThreadStart
import io.element.android.libraries.designsystem.utils.snackbar.LocalSnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * What the room's screen shows over itself of a draft's send (I6 § 2.6): «Publishing…» while it runs, and the room going to the post; and
 * «Starting chat…» while a generation thread starts (§ 2.1); and the room's line about refused moves, whose «Review» opens the resolve
 * sheet (SDK spiral.28).
 */
class SpiralPostHostsTest : RobolectricTest() {
    private val h = SpiralPostHostsHarness()
    private val group = h.group
    private val draft = h.draft
    private val post = h.post
    private val openedThreads = h.openedThreads
    private val outcome = h.outcome
    private val drafts = h.drafts
    private val hosts = h.hosts

    @Test
    fun `«Publishing…» shows over the room while a draft is sent, and goes when it is done`() = runAndroidComposeUiTest {
        setSafeContent { hosts.Overlays() }
        val publishing = activity!!.getString(SpiralStrings.screen_room_interactive_draft_publishing)
        onNodeWithText(publishing).assertDoesNotExist()

        h.sendDraft()
        waitForIdle()
        onNodeWithText(publishing).assertExists()

        outcome.complete(h.published)
        waitForIdle()
        onNodeWithText(publishing).assertDoesNotExist()
    }

    @Test
    fun `the room's screen goes to a post published from a thread opened over it, once`() = runAndroidComposeUiTest {
        val jumps = mutableListOf<EventId>()
        setSafeContent { hosts.Overlays(onShowPost = { jumps += it }) }
        openedThreads.opened(draft.threadRoot, group)

        h.sendDraft()
        outcome.complete(h.published)
        waitForIdle()

        assertThat(jumps).containsExactly(post)
        // Gone to: a room opened again later doesn't go to it again
        assertThat(openedThreads.publishedPosts.value).isEmpty()
    }

    @Test
    fun `a thread's screen, with no way to the post, leaves it for the room's`() = runAndroidComposeUiTest {
        openedThreads.published(group, post)
        setSafeContent { hosts.Overlays() }
        waitForIdle()

        assertThat(openedThreads.publishedPosts.value).containsExactly(group, post)
    }

    @Test
    fun `a room closed before it came back to the front forgets its post, so a later visit doesn't go to it`() {
        openedThreads.published(group, post)
        h.closeRoom()
        assertThat(openedThreads.publishedPosts.value).isEmpty()
    }

    @Test
    fun `«Starting chat…» shows over the room while a thread's start runs, and goes when it is done`() = runAndroidComposeUiTest {
        setSafeContent { hosts.Overlays() }
        val starting = activity!!.getString(CommonStrings.common_starting_chat)
        onNodeWithText(starting).assertDoesNotExist()

        hosts.starts.pick(UserId("@assistant-owner:server.org"))
        waitForIdle()
        onNodeWithText(starting).assertExists()

        h.started.complete(SpiralThreadStart.Failed)
        waitForIdle()
        onNodeWithText(starting).assertDoesNotExist()
    }

    // D11: a post's start asked from another chat, held while this DM was an invite, runs now that the person accepted it here
    @Test
    fun `«Starting chat…» shows over the DM while a start held for its accept runs there, and goes when it is done`() = runAndroidComposeUiTest {
        setSafeContent { hosts.Overlays() }
        val starting = activity!!.getString(CommonStrings.common_starting_chat)
        val done = CompletableDeferred<Unit>()

        h.scope.launch { h.afterAccept.startingIn(RoomId("!another-dm:server.org")) { done.await() } }
        waitForIdle()
        onNodeWithText(starting).assertDoesNotExist()

        h.scope.launch { h.afterAccept.startingIn(group) { done.await() } }
        waitForIdle()
        onNodeWithText(starting).assertExists()

        done.complete(Unit)
        waitForIdle()
        onNodeWithText(starting).assertDoesNotExist()
    }

    // ---- the room's line about refused moves (SDK spiral.28, docs/DESIGNS/posts-moves-simplified.md)

    /** The line up or waiting its turn: the dispatcher's head. */
    private val line get() = (h.movesLine.dispatcher.snackbarMessage as StateFlow<SnackbarMessage?>).value

    @Test
    fun `a refused move puts up the room's line with «Review», and no sheet`() = runAndroidComposeUiTest {
        setSafeContent { hosts.Overlays() }
        h.movesPaused.refused(h.bobsDevices)
        settle()

        assertThat(line?.messageResId).isEqualTo(SpiralStrings.screen_room_spiral_post_moves_paused)
        assertThat(line?.actionResId).isEqualTo(SpiralStrings.screen_room_spiral_post_moves_paused_review)
        assertThat(h.prompts.prompt.value).isNull()
        assertThat(h.ignoredDevices).isEmpty()
    }

    @Test
    fun `«Review» of a refusal that names nobody says the generic error on the line, and asks nothing`() = runAndroidComposeUiTest {
        setSafeContent { hosts.Overlays() }
        h.movesPaused.refused(SpiralRawSendException.IdentityViolations(emptyList()))
        settle()

        val screen = activity!!
        onNodeWithText(screen.getString(SpiralStrings.screen_room_spiral_post_moves_paused_review)).performClick()
        settle()

        assertThat(h.prompts.prompt.value).isNull()
        assertThat(line?.messageResId).isEqualTo(CommonStrings.error_unknown)
        onNodeWithText(screen.getString(CommonStrings.error_unknown)).assertIsDisplayed()
    }

    /** What a screen's snackbar host does with the line's head: shows it, then it goes, its action tapped if [tap]. */
    private fun takeHead(tap: Boolean = false): SnackbarMessage {
        val head = line!!
        head.isDisplayed.set(true)
        h.movesLine.dispatcher.clear()
        if (tap) head.action()
        h.scope.testScheduler.runCurrent()
        return head
    }

    @Test
    fun `a review's error not shown yet gives way to a new line, which is all that waits`() {
        h.movesLine.shown()
        h.movesPaused.refused(SpiralRawSendException.IdentityViolations(emptyList()))
        h.scope.testScheduler.runCurrent()
        takeHead(tap = true)
        assertThat(line?.messageResId).isEqualTo(CommonStrings.error_unknown)

        h.movesPaused.refused(h.bobsDevices)
        h.scope.testScheduler.runCurrent()

        assertThat(line?.messageResId).isEqualTo(SpiralStrings.screen_room_spiral_post_moves_paused)
        takeHead()
        assertThat(line).isNull()
    }

    @Test
    fun `a review failing while a newer line is up puts no error behind it`() {
        h.movesLine.shown()
        h.movesPaused.refused(h.bobsDevices)
        h.scope.testScheduler.runCurrent()
        // «Review»: its question waits for a sheet no screen shows here, and a newer refusal's line comes meanwhile
        takeHead(tap = true)
        h.movesPaused.refused(h.bobsDevices)
        h.scope.testScheduler.runCurrent()
        val newer = line

        h.scope.testScheduler.advanceTimeBy(SpiralRefusalPrompts.APPEARANCE_DEADLINE_MILLIS + 1)
        h.scope.testScheduler.runCurrent()

        assertThat(line).isSameInstanceAs(newer)
        takeHead()
        assertThat(line).isNull()
    }

    @Test
    fun `a review's error not shown yet goes with the last screen of the room`() {
        val screen = h.movesLine.shown()
        h.movesPaused.refused(SpiralRawSendException.IdentityViolations(emptyList()))
        h.scope.testScheduler.runCurrent()
        takeHead(tap = true)
        assertThat(line?.messageResId).isEqualTo(CommonStrings.error_unknown)

        screen.close()

        assertThat(line).isNull()
    }

    @Test
    fun `going from the room to its pinned list keeps a line waiting behind a review's error on screen`() = runAndroidComposeUiTest {
        var onRoom by mutableStateOf(true)
        setSafeContent { if (onRoom) hosts.Overlays() else hosts.PinnedListOverlays() }
        h.movesPaused.refused(SpiralRawSendException.IdentityViolations(emptyList()))
        settle()
        val screen = activity!!
        onNodeWithText(screen.getString(SpiralStrings.screen_room_spiral_post_moves_paused_review)).performClick()
        settle()
        onNodeWithText(screen.getString(CommonStrings.error_unknown)).assertIsDisplayed()
        // A new refusal while the error is on screen: its line waits behind it
        h.movesPaused.refused(h.bobsDevices)
        settle()

        // In one frame: the room's screen goes, the pinned list comes
        onRoom = false
        settle()

        assertThat(line?.messageResId).isEqualTo(SpiralStrings.screen_room_spiral_post_moves_paused)
        onNodeWithText(screen.getString(SpiralStrings.screen_room_spiral_post_moves_paused)).assertIsDisplayed()
    }

    @Test
    fun `a review that fails once no screen of the room shows says nothing, and leaves nothing waiting`() {
        val screen = h.movesLine.shown()
        h.movesPaused.refused(SpiralRawSendException.IdentityViolations(emptyList()))
        h.scope.testScheduler.runCurrent()
        assertThat(line?.messageResId).isEqualTo(SpiralStrings.screen_room_spiral_post_moves_paused)
        screen.close()
        assertThat(line).isNull()

        // «Review» reached after the room left the screen: its failure has nowhere to be said
        h.movesLine.review()
        h.scope.testScheduler.runCurrent()

        assertThat(line).isNull()
    }

    @Test
    fun `a question the room's sheet puts up waits for the person past the deadline`() = runAndroidComposeUiTest {
        setSafeContent { hosts.Overlays() }
        val asked = h.scope.backgroundScope.async { h.prompts.ask(h.bobsDevices, h.room) }
        settle()
        onNodeWithText(unsignedTitle("Bob")).assertIsDisplayed()

        repeat((SpiralRefusalPrompts.APPEARANCE_DEADLINE_MILLIS / 1_000).toInt() + 1) { settle() }
        assertThat(asked.isCompleted).isFalse()
        h.prompts.answer(SpiralRefusalAnswer.NotNow)
        settle()

        assertThat(asked.getCompleted()).isEqualTo(SpiralRefusalAnswer.NotNow)
    }

    @Test
    fun `with TalkBack the line stays until acted on, with a close, so a screen reader can reach «Review»`() = runAndroidComposeUiTest {
        talkBack(on = true)
        setSafeContent { hosts.Overlays() }
        h.movesPaused.refused(h.bobsDevices)
        settle()

        assertThat(line?.duration).isEqualTo(SnackbarDuration.Indefinite)
        assertThat(line?.withDismissAction).isTrue()
    }

    @Test
    fun `without TalkBack the line is a long one, with a close`() = runAndroidComposeUiTest {
        talkBack(on = false)
        setSafeContent { hosts.Overlays() }
        h.movesPaused.refused(h.bobsDevices)
        settle()

        assertThat(line?.duration).isEqualTo(SnackbarDuration.Long)
        assertThat(line?.withDismissAction).isTrue()
    }

    private fun talkBack(on: Boolean) {
        val manager = ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).setTouchExplorationEnabled(on)
    }

    @Test
    fun `a refused move with only the pinned list shown puts up the line there, and «Review» opens the sheet`() = runAndroidComposeUiTest {
        setSafeContent { hosts.PinnedListOverlays() }
        h.movesPaused.refused(h.bobsDevices)
        settle()

        onNode(hasText(review()) and hasClickAction()).assertIsDisplayed().performClick()
        settle()
        assertThat(h.prompts.prompt.value?.failure).isEqualTo(VerifiedUserSendFailure.UnsignedDevice.FromOther("Bob"))
    }

    @Test
    fun `a refused move in a room no screen shows puts up no line`() = runAndroidComposeUiTest<ComponentActivity> {
        h.movesPaused.refused(h.bobsDevices)
        settle()

        assertThat(line).isNull()
    }

    @Test
    fun `a refused move with a post open full screen shows the line over the viewer, and «Review» opens the sheet`() =
        runAndroidComposeUiTest {
            setSafeContent {
                Box(Modifier.fillMaxSize()) {
                    // The room under the viewer, as MessagesView: its own snackbar host, out of a screen reader's reach
                    Box(Modifier.fillMaxSize().underPostViewer(isViewerOpen = true)) {
                        CompositionLocalProvider(LocalSnackbarDispatcher provides h.snackbar) {
                            SnackbarHost(rememberSnackbarHostState(h.snackbar.collectSnackbarMessageAsState().value))
                        }
                    }
                    // The viewer, opaque, over the whole room
                    Box(Modifier.fillMaxSize().background(Color.Black))
                    hosts.Overlays()
                }
            }
            h.movesPaused.refused(h.bobsDevices)
            settle()

            onNodeWithText(activity!!.getString(SpiralStrings.screen_room_spiral_post_moves_paused)).assertIsDisplayed()
            onNode(hasText(review()) and hasClickAction()).assertIsDisplayed().performClick()
            settle()
            assertThat(h.prompts.prompt.value?.failure).isEqualTo(VerifiedUserSendFailure.UnsignedDevice.FromOther("Bob"))
        }

    @Test
    fun `the last screen of the room closing drops a line not yet shown`() = runAndroidComposeUiTest<ComponentActivity> {
        val screen = h.movesLine.shown()
        h.movesPaused.refused(h.bobsDevices)
        settle()
        assertThat(line).isNotNull()

        screen.close()
        settle()
        assertThat(line).isNull()
    }

    private fun AndroidComposeUiTest<*>.review() = activity!!.getString(SpiralStrings.screen_room_spiral_post_moves_paused_review)

    @Test
    fun `a second refused move while the line is up queues no second line, and «Review» opens the newer refusal`() = runAndroidComposeUiTest {
        setSafeContent { hosts.Overlays() }
        val carols = SpiralRawSendException.InsecureDevices(mapOf(UserId("@carol:server.org") to listOf(DeviceId("CAROLPAD"))))
        h.movesPaused.refused(h.bobsDevices)
        settle()
        val shown = line
        h.movesPaused.refused(carols)
        settle()

        assertThat(line).isSameInstanceAs(shown)
        shown!!.action()
        settle()
        assertThat(h.prompts.prompt.value?.failure).isEqualTo(VerifiedUserSendFailure.UnsignedDevice.FromOther("Carol"))
        // Gone, nothing queued behind it
        h.movesLine.dispatcher.clear()
        assertThat(line).isNull()
    }

    @Test
    fun `a refused move after the line went puts it up again, nothing remembered`() = runAndroidComposeUiTest {
        setSafeContent { hosts.Overlays() }
        h.movesPaused.refused(h.bobsDevices)
        settle()
        val first = line!!
        // Shown and dismissed
        first.isDisplayed.set(true)
        h.movesLine.dispatcher.clear()
        settle()
        h.movesPaused.refused(h.bobsDevices)
        settle()

        assertThat(line).isNotNull()
        assertThat(line!!.id).isNotEqualTo(first.id)
    }

    @Test
    fun `«Review» opens Element's resolve sheet for the refusal's users, and «send anyway» sets their devices aside, sending nothing`() =
        runAndroidComposeUiTest {
            setSafeContent { hosts.Overlays() }
            h.movesPaused.refused(h.bobsDevices)
            settle()
            line!!.action()
            settle()
            assertThat(h.prompts.prompt.value?.failure).isEqualTo(VerifiedUserSendFailure.UnsignedDevice.FromOther("Bob"))

            h.prompts.answer(SpiralRefusalAnswer.SendAnyway)
            settle()
            assertThat(h.ignoredDevices).containsExactly(h.bobsDevices.devices)
            assertThat(h.prompts.prompt.value).isNull()
        }

    @Test
    fun `«Review» on a refusal of this unverified session asks for Element's verification of this session, no sheet`() = runAndroidComposeUiTest {
        setSafeContent { hosts.Overlays() }
        val asked = mutableListOf<Unit>()
        val collecting = h.room.roomCoroutineScope.launch { h.verification.asks.collect { asked += it } }
        h.movesPaused.refused(SpiralRawSendException.CrossVerificationRequired())
        settle()
        line!!.action()
        settle()

        assertThat(asked).hasSize(1)
        assertThat(h.prompts.prompt.value).isNull()
        onNodeWithText(activity!!.getString(R.string.error_sending_failure_sending_from_unverified_device)).assertDoesNotExist()
        collecting.cancel()
    }

    @Test
    fun `going from the room to its pinned list keeps a question up, the pinned list showing it`() = runAndroidComposeUiTest {
        var onRoom by mutableStateOf(true)
        setSafeContent { if (onRoom) hosts.Overlays() else hosts.PinnedListOverlays() }
        val reviewed = h.scope.backgroundScope.async { h.movesPaused.review(h.bobsDevices, h.prompts) }
        settle()
        onNodeWithText(unsignedTitle("Bob")).assertIsDisplayed()

        // In one frame: the room's screen goes, the pinned list comes
        onRoom = false
        settle()

        assertThat(reviewed.isCompleted).isFalse()
        onNodeWithText(unsignedTitle("Bob")).assertIsDisplayed()
        h.prompts.answer(SpiralRefusalAnswer.NotNow)
        settle()
        assertThat(reviewed.getCompleted().isSuccess).isTrue()
    }

    @Test
    fun `refused again while the sheet hides after «try again», the new question is fully on screen`() = runAndroidComposeUiTest {
        setSafeContent { hosts.Overlays() }
        val first = h.scope.backgroundScope.async { h.prompts.ask(h.bobsDevices, h.room) }
        settle()
        onNodeWithText(unsignedTitle("Bob")).assertIsDisplayed()

        mainClock.autoAdvance = false
        h.prompts.answer(SpiralRefusalAnswer.TryAgain)
        h.scope.testScheduler.runCurrent()
        assertThat(first.getCompleted()).isEqualTo(SpiralRefusalAnswer.TryAgain)
        // The sheet is hiding, a tenth of a second in, when the send is refused again
        mainClock.advanceTimeBy(100)
        h.clock.now += SpiralRefusalPrompts.SWAP_GUARD_MILLIS
        val carol = SpiralRawSendException.InsecureDevices(mapOf(UserId("@carol:server.org") to listOf(DeviceId("CAROLPAD"))))
        val second = h.scope.backgroundScope.async { h.prompts.ask(carol, h.room) }
        h.scope.testScheduler.advanceTimeBy(1)
        h.scope.testScheduler.runCurrent()
        mainClock.autoAdvance = true
        settle()

        onNodeWithText(unsignedTitle("Carol")).assertIsDisplayed()
        onNodeWithText(activity!!.getString(CommonStrings.action_cancel_for_now)).assertIsDisplayed()
        second.cancel()
    }

    @Test
    fun `with the screen gone, a question still up is «not now», with nothing trusted`() = runAndroidComposeUiTest {
        var shown by mutableStateOf(true)
        setSafeContent { if (shown) hosts.Overlays() }
        val reviewed = h.scope.backgroundScope.async { h.movesPaused.review(h.bobsDevices, h.prompts) }
        settle()
        assertThat(h.prompts.prompt.value).isNotNull()

        shown = false
        settle()
        assertThat(reviewed.isCompleted).isTrue()
        assertThat(h.prompts.prompt.value).isNull()
        assertThat(h.ignoredDevices).isEmpty()
    }

    @Test
    fun `a refusal of two members names each in turn, and «not now» at the second sets aside only the first`() = runAndroidComposeUiTest {
        setSafeContent { hosts.Overlays() }
        val bob = UserId("@bob:server.org") to listOf(DeviceId("BOBPAD"))
        val carol = UserId("@carol:server.org") to listOf(DeviceId("CAROLPAD"))
        val reviewed = h.scope.backgroundScope.async { h.movesPaused.review(SpiralRawSendException.InsecureDevices(mapOf(bob, carol)), h.prompts) }
        settle()
        assertThat(h.prompts.prompt.value?.failure).isEqualTo(VerifiedUserSendFailure.UnsignedDevice.FromOther("Bob"))
        onNodeWithText(unsignedTitle("Bob")).assertIsDisplayed()

        h.prompts.answer(SpiralRefusalAnswer.SendAnyway)
        settle()
        // The same sheet, up all along, now names Carol
        onNodeWithText(unsignedTitle("Carol")).assertIsDisplayed()
        onNodeWithText(unsignedTitle("Bob")).assertDoesNotExist()
        assertThat(reviewed.isCompleted).isFalse()

        h.clock.now += SpiralRefusalPrompts.SWAP_GUARD_MILLIS
        h.prompts.answer(SpiralRefusalAnswer.NotNow)
        settle()
        assertThat(reviewed.isCompleted).isTrue()
        assertThat(h.ignoredDevices.map { it.keys }).containsExactly(setOf(UserId("@bob:server.org")))
    }

    @Test
    fun `the sheet stays on screen while Bob is set aside, then names Carol`() = runAndroidComposeUiTest {
        setSafeContent { hosts.Overlays() }
        val bob = SpiralRawSendException.InsecureDevices(mapOf(UserId("@bob:server.org") to listOf(DeviceId("BOBPAD"))))
        val carol = SpiralRawSendException.InsecureDevices(mapOf(UserId("@carol:server.org") to listOf(DeviceId("CAROLPAD"))))
        // As an asker goes through them: Bob, his devices set aside (here: as long as the test likes), Carol
        val asked = h.scope.backgroundScope.async { h.prompts.ask(bob, h.room) }
        settle()
        h.prompts.answer(SpiralRefusalAnswer.SendAnyway)
        settle()
        assertThat(asked.getCompleted()).isEqualTo(SpiralRefusalAnswer.SendAnyway)
        onNodeWithText(unsignedTitle("Bob")).assertIsDisplayed()

        val next = h.scope.backgroundScope.async { h.prompts.ask(carol, h.room) }
        settle()
        onNodeWithText(unsignedTitle("Carol")).assertIsDisplayed()
        h.clock.now += SpiralRefusalPrompts.SWAP_GUARD_MILLIS
        h.prompts.answer(SpiralRefusalAnswer.NotNow)
        settle()
        assertThat(next.getCompleted()).isEqualTo(SpiralRefusalAnswer.NotNow)
        onNodeWithText(unsignedTitle("Carol")).assertDoesNotExist()
    }

    @Test
    fun `a screen made again for a new configuration keeps the question up, and its answer is the review's`() = runAndroidComposeUiTest {
        // The language or the font size changed: the activity is made again, the room's screen with it
        val recreating = object : ComponentActivity() {
            override fun isChangingConfigurations() = true
        }
        var shown by mutableStateOf(true)
        setSafeContent { if (shown) CompositionLocalProvider(LocalActivity provides recreating) { hosts.Overlays() } }
        val reviewed = h.scope.backgroundScope.async { h.movesPaused.review(h.bobsDevices, h.prompts) }
        settle()
        assertThat(h.prompts.prompt.value).isNotNull()

        shown = false
        settle()
        assertThat(reviewed.isCompleted).isFalse()
        assertThat(h.prompts.prompt.value).isNotNull()

        shown = true
        settle()
        h.prompts.answer(SpiralRefusalAnswer.SendAnyway)
        settle()
        assertThat(reviewed.isCompleted).isTrue()
        assertThat(h.ignoredDevices).hasSize(1)
    }

    private fun AndroidComposeUiTest<*>.unsignedTitle(name: String) =
        activity!!.getString(R.string.screen_resolve_send_failure_unsigned_device_title, name)

    /**
     * The room's question runs on the test's clock (the name it asks with is read), the sheet on the screen's. The room's work is
     * background work, which only a move of the clock runs.
     */
    private fun ComposeUiTest.settle() {
        h.scope.testScheduler.advanceTimeBy(1_000)
        h.scope.testScheduler.runCurrent()
        waitForIdle()
    }
}
