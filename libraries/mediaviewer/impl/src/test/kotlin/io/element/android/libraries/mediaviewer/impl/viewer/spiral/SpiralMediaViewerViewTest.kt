/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import android.net.Uri
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.ui.media.contentvalidation.ContentValidationValue
import io.element.android.libraries.matrix.ui.media.contentvalidation.NoopContentValidationState
import io.element.android.libraries.mediaviewer.api.aVideoMediaInfo
import io.element.android.libraries.mediaviewer.api.anImageMediaInfo
import io.element.android.libraries.mediaviewer.api.local.LocalMedia
import io.element.android.libraries.mediaviewer.impl.viewer.MediaViewerEvent
import io.element.android.libraries.mediaviewer.impl.viewer.MediaViewerPageData
import io.element.android.libraries.mediaviewer.impl.viewer.aMediaViewerPageData
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import io.mockk.mockk
import org.junit.Test
import org.robolectric.annotation.Config

class SpiralMediaViewerViewTest : RobolectricTest() {
    private val uri: Uri = mockk("localMediaUri")

    private fun picture(key: Long, downloaded: AsyncData<LocalMedia> = AsyncData.Success(LocalMedia(uri, anImageMediaInfo()))) =
        aMediaViewerPageData(downloadedMedia = downloaded, eventId = EventId("\$e$key"), pagerKey = key)

    private fun AndroidComposeUiTest<ComponentActivity>.setView(
        state: SpiralMediaViewerState,
        onBackClick: () -> Unit = {},
        closeRequested: Boolean = false,
    ) {
        setSafeContent {
            SpiralMediaViewerView(
                state = state,
                textFileViewer = { _, _ -> },
                audioFocus = null,
                onBackClick = onBackClick,
                closeRequested = closeRequested,
            )
        }
    }

    @Test
    fun `a tap on the picture hides the chrome and another brings it back`() = runAndroidComposeUiTest {
        setView(aSpiralMediaViewerState(listOf(picture(0))))
        val image = activity!!.getString(CommonStrings.common_image)
        onNodeWithTag(MediaViewerTestTags.CLOSE).assertExists()
        onNodeWithContentDescription(image).performClick()
        // Waited for: on a busy machine the tap can take longer than any fixed time to be known as a single one
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag(MediaViewerTestTags.CLOSE).fetchSemanticsNodes().isEmpty() }
        onNodeWithTag(MediaViewerTestTags.SHARE).assertDoesNotExist()
        onNodeWithContentDescription(image).performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag(MediaViewerTestTags.CLOSE).fetchSemanticsNodes().isNotEmpty() }
    }

    // The time ends in a digit and the position starts with one: a «·» between them reads as a zero in Persian
    @Test
    @Config(qualifiers = "fa")
    fun `the day and the position join with the language's separator`() = runAndroidComposeUiTest {
        val dated = aMediaViewerPageData(
            downloadedMedia = AsyncData.Success(LocalMedia(uri, anImageMediaInfo())),
            mediaInfo = anImageMediaInfo(dateSent = "14:03"),
            eventId = EventId("\$e1"),
            pagerKey = 1,
        )
        setView(aSpiralMediaViewerState(listOf(dated, picture(0))))
        val position = activity!!.getString(SpiralStrings.screen_media_viewer_position, 2, 2)
        onNodeWithText("14:03\u060C $position", substring = true, useUnmergedTree = true).assertExists()
    }

    private fun avatarState(name: String, downloaded: AsyncData<LocalMedia> = AsyncData.Success(LocalMedia(uri, anImageMediaInfo()))) =
        aSpiralMediaViewerState(
            listOf(aMediaViewerPageData(downloadedMedia = downloaded, mediaInfo = anImageMediaInfo(senderId = null).copy(filename = name), eventId = null)),
            isAvatar = true,
        )

    @Test
    fun `an avatar's name is the one heading, which only a screen reader hears`() = runAndroidComposeUiTest {
        setView(avatarState("Alice"))
        onNode(isHeading() and hasContentDescription("Alice")).assertExists().assertIsDisplayed()
        onAllNodes(isHeading()).assertCountEquals(1)
        // Nothing drawn: no text says the name
        onNodeWithText("Alice").assertDoesNotExist()
    }

    @Test
    fun `an avatar without a name is still a heading a screen reader can name`() {
        for (blank in listOf("", "   ")) {
            runAndroidComposeUiTest {
                setView(avatarState(blank))
                val avatar = activity!!.getString(CommonStrings.a11y_avatar)
                onNode(isHeading() and hasContentDescription(avatar)).assertExists().assertIsDisplayed()
                onAllNodes(isHeading()).assertCountEquals(1)
            }
        }
    }

    @Test
    fun `an avatar's heading stays when its download fails`() = runAndroidComposeUiTest {
        setView(avatarState("Alice", downloaded = AsyncData.Failure(IllegalStateException("offline"))))
        onNode(isHeading() and hasContentDescription("Alice")).assertExists().assertIsDisplayed()
        onAllNodes(isHeading()).assertCountEquals(1)
    }

    @Test
    fun `share waits disabled in its place until the file is downloaded`() = runAndroidComposeUiTest {
        setView(aSpiralMediaViewerState(listOf(picture(0, downloaded = AsyncData.Loading()))))
        onNodeWithTag(MediaViewerTestTags.SHARE).assertExists().assertIsNotEnabled()
    }

    @Test
    fun `share, forward and info act on the page on screen`() = runAndroidComposeUiTest {
        val events = mutableListOf<MediaViewerEvent>()
        val pages = listOf(picture(1), picture(0))
        val base = aSpiralMediaViewerState(pages, currentIndex = 1)
        setView(base.copy(viewer = base.viewer.copy(eventSink = { events += it })))
        onNodeWithTag(MediaViewerTestTags.SHARE).assertIsEnabled().performClick()
        onNodeWithTag(MediaViewerTestTags.FORWARD).performClick()
        onNodeWithTag(MediaViewerTestTags.INFO).performClick()
        val current = pages[1] as MediaViewerPageData.MediaViewerData
        assertThat(events.filter { it !is MediaViewerEvent.ValidateMedia && it !is MediaViewerEvent.LoadMedia && it !is MediaViewerEvent.CancelLoadingMedia })
            .containsExactly(
                MediaViewerEvent.Share(current),
                MediaViewerEvent.Forward(EventId("\$e0")),
                MediaViewerEvent.OpenInfo(current),
            )
            .inOrder()
    }

    @Test
    fun `reply closes the viewer, then asks for the reply to the page on screen`() = runAndroidComposeUiTest {
        val events = mutableListOf<SpiralMediaViewerEvent>()
        var closes = 0
        setView(aSpiralMediaViewerState(listOf(picture(0))).copy(eventSink = { events += it }), onBackClick = { closes++ })
        onNodeWithTag(MediaViewerTestTags.REPLY).performClick()
        mainClock.advanceTimeBy(1_000)
        assertThat(events).containsExactly(SpiralMediaViewerEvent.Reply(EventId("\$e0")))
        assertThat(closes).isEqualTo(1)
    }

    @Test
    fun `reply twice, or after close, asks once at most and closes once`() = runAndroidComposeUiTest {
        val events = mutableListOf<SpiralMediaViewerEvent>()
        var closes = 0
        setView(aSpiralMediaViewerState(listOf(picture(0))).copy(eventSink = { events += it }), onBackClick = { closes++ })
        mainClock.autoAdvance = false
        onNodeWithTag(MediaViewerTestTags.REPLY).performClick()
        onNodeWithTag(MediaViewerTestTags.REPLY).performClick()
        mainClock.advanceTimeBy(1_000)
        assertThat(events).containsExactly(SpiralMediaViewerEvent.Reply(EventId("\$e0")))
        assertThat(closes).isEqualTo(1)
    }

    @Test
    fun `reply after close asks nothing`() = runAndroidComposeUiTest {
        val events = mutableListOf<SpiralMediaViewerEvent>()
        var closes = 0
        setView(aSpiralMediaViewerState(listOf(picture(0))).copy(eventSink = { events += it }), onBackClick = { closes++ })
        mainClock.autoAdvance = false
        onNodeWithTag(MediaViewerTestTags.CLOSE).performClick()
        onNodeWithTag(MediaViewerTestTags.REPLY).performClick()
        mainClock.advanceTimeBy(1_000)
        assertThat(events).isEmpty()
        assertThat(closes).isEqualTo(1)
    }

    @Test
    fun `a second Back during the fade doesn't reach the screen below`() = runAndroidComposeUiTest {
        var below = 0
        var closes = 0
        setSafeContent {
            BackHandler { below++ }
            SpiralMediaViewerView(
                state = aSpiralMediaViewerState(listOf(picture(0))),
                textFileViewer = { _, _ -> },
                audioFocus = null,
                onBackClick = { closes++ },
            )
        }
        mainClock.autoAdvance = false
        runOnUiThread { activity!!.onBackPressedDispatcher.onBackPressed() }
        // Halfway through the fade
        mainClock.advanceTimeBy(100)
        runOnUiThread { activity!!.onBackPressedDispatcher.onBackPressed() }
        mainClock.advanceTimeBy(1_000)
        assertThat(closes).isEqualTo(1)
        assertThat(below).isEqualTo(0)
    }

    @Test
    fun `a picture arriving at the newest end leaves the chrome and its actions on the picture on screen`() = runAndroidComposeUiTest {
        val bob =
            aMediaViewerPageData(downloadedMedia = downloaded(), mediaInfo = anImageMediaInfo(senderName = "Bob"), eventId = EventId("\$bob"), pagerKey = 1)
        val alice =
            aMediaViewerPageData(downloadedMedia = downloaded(), mediaInfo = anImageMediaInfo(senderName = "Alice"), eventId = EventId("\$alice"), pagerKey = 2)
        val harness = PresenterHarness(listOf(bob), currentIndex = 0, openedEventId = EventId("\$bob"))
        setSafeContent { harness.View() }
        onNodeWithText("Bob").assertExists()
        // Newest first: Alice's arrives before Bob's
        harness.pages = listOf(alice, bob)
        waitForIdle()
        onNodeWithText("Bob").assertExists()
        onNodeWithText("Alice").assertDoesNotExist()
        assertThat(harness.currentIndex).isEqualTo(1)
        onNodeWithTag(MediaViewerTestTags.SHARE).performClick()
        assertThat(harness.events.filterIsInstance<MediaViewerEvent.Share>().single().data).isEqualTo(bob)
    }

    @Test
    fun `a newer picture going away leaves the chrome on the picture on screen`() = runAndroidComposeUiTest {
        val pages = listOf("Carol" to 3L, "Bob" to 2L, "Alice" to 1L).map { (name, key) ->
            aMediaViewerPageData(downloadedMedia = downloaded(), mediaInfo = anImageMediaInfo(senderName = name), eventId = EventId("\$$key"), pagerKey = key)
        }
        val harness = PresenterHarness(pages, currentIndex = 1, openedEventId = EventId("\$2"))
        setSafeContent { harness.View() }
        onNodeWithText("Bob").assertExists()
        harness.pages = pages.drop(1)
        waitForIdle()
        onNodeWithText("Bob").assertExists()
        assertThat(harness.currentIndex).isEqualTo(0)
        onNodeWithTag(MediaViewerTestTags.FORWARD).performClick()
        assertThat(harness.events.filterIsInstance<MediaViewerEvent.Forward>().single().eventId).isEqualTo(EventId("\$2"))
    }

    @Test
    fun `when the media can't be read, the page says so and offers Retry`() = runAndroidComposeUiTest {
        val events = mutableListOf<MediaViewerEvent>()
        val base = aSpiralMediaViewerState(listOf(MediaViewerPageData.Failure(IllegalStateException("offline"))))
        setView(base.copy(viewer = base.viewer.copy(eventSink = { events += it })))
        onNodeWithText(requireNotNull(activity).resources.getString(CommonStrings.error_unknown)).assertExists()
        onNodeWithTag(MediaViewerTestTags.RETRY).performClick()
        assertThat(events).contains(MediaViewerEvent.Retry)
    }

    @Test
    @Config(sdk = [34])
    fun `the window's bar behaviour is given back when the viewer goes`() = runAndroidComposeUiTest {
        var shown by mutableStateOf(true)
        var window: Window? = null
        setSafeContent {
            window = LocalActivity.current?.window
            if (shown) {
                SpiralMediaViewerView(state = aSpiralMediaViewerState(listOf(picture(0))), textFileViewer = { _, _ -> }, audioFocus = null, onBackClick = {})
            }
        }
        val controller = WindowCompat.getInsetsController(window!!, window!!.decorView)
        assertThat(controller.systemBarsBehavior).isEqualTo(WindowInsetsControllerCompat.BEHAVIOR_DEFAULT)
        onNodeWithContentDescription(requireNotNull(activity).resources.getString(CommonStrings.common_image)).performClick()
        mainClock.advanceTimeBy(1_000)
        onNodeWithTag(MediaViewerTestTags.CLOSE).assertDoesNotExist()
        assertThat(controller.systemBarsBehavior).isEqualTo(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE)
        shown = false
        waitForIdle()
        assertThat(controller.systemBarsBehavior).isEqualTo(WindowInsetsControllerCompat.BEHAVIOR_DEFAULT)
    }

    @Test
    fun `a video already downloading next door is kept when the network turns metered`() = runAndroidComposeUiTest {
        val metered = mutableStateOf(false)
        val video = aMediaViewerPageData(mediaInfo = aVideoMediaInfo(), eventId = EventId("\$v"), pagerKey = 3)
        val pages = listOf(picture(1), picture(2), video, picture(4))
        val events = mutableListOf<MediaViewerEvent>()
        val base = aSpiralMediaViewerState(pages, currentIndex = 0)
        setSafeContent {
            SpiralMediaViewerView(
                state = base.copy(viewer = base.viewer.copy(eventSink = { events += it })),
                textFileViewer = { _, _ -> },
                audioFocus = null,
                onBackClick = {},
                isMeteredNetwork = metered.value,
            )
        }
        waitForIdle()
        assertThat(events).contains(MediaViewerEvent.LoadMedia(video))
        // Its download started; the network turns metered
        (video.downloadedMedia as MutableState).value = AsyncData.Loading()
        metered.value = true
        waitForIdle()
        assertThat(events.filterIsInstance<MediaViewerEvent.CancelLoadingMedia>().map { it.data }).doesNotContain(video)
    }

    @Test
    fun `on a metered network a video next door waits, and moving to Wi-Fi fetches it without a swipe`() = runAndroidComposeUiTest {
        val metered = mutableStateOf(true)
        val video = aMediaViewerPageData(mediaInfo = aVideoMediaInfo(), eventId = EventId("\$v"), pagerKey = 3)
        val pages = listOf(picture(1), picture(2), video)
        val events = mutableListOf<MediaViewerEvent>()
        val base = aSpiralMediaViewerState(pages, currentIndex = 0)
        setSafeContent {
            SpiralMediaViewerView(
                state = base.copy(viewer = base.viewer.copy(eventSink = { events += it })),
                textFileViewer = { _, _ -> },
                audioFocus = null,
                onBackClick = {},
                isMeteredNetwork = metered.value,
            )
        }
        waitForIdle()
        assertThat(events).doesNotContain(MediaViewerEvent.LoadMedia(video))
        assertThat(events).contains(MediaViewerEvent.LoadMedia(pages[1] as MediaViewerPageData.MediaViewerData))
        metered.value = false
        waitForIdle()
        assertThat(events).contains(MediaViewerEvent.LoadMedia(video))
    }

    @Test
    fun `a thumbnail's scroll isn't taken back when the presenter finds the opened item again`() = runAndroidComposeUiTest {
        val pages = listOf("Carol" to 3L, "Bob" to 2L, "Alice" to 1L).map { (name, key) ->
            aMediaViewerPageData(downloadedMedia = downloaded(), mediaInfo = anImageMediaInfo(senderName = name), eventId = EventId("\$$key"), pagerKey = key)
        }
        // Opened on Carol's; the person is on Bob's
        val harness = PresenterHarness(pages, currentIndex = 1, openedEventId = EventId("\$3"))
        setSafeContent { harness.View() }
        mainClock.autoAdvance = false
        // Alice's, the oldest, is "1 of 3"
        onNodeWithContentDescription("1 of 3").performClick()
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        // Meanwhile the presenter finds the opened item (Carol's) again
        harness.currentIndex = 0
        mainClock.advanceTimeBy(2_000)
        mainClock.autoAdvance = true
        waitForIdle()
        onNodeWithText("Alice").assertExists()
        assertThat(harness.currentIndex).isEqualTo(2)
    }

    @Test
    fun `a page the presenter chooses after the first frame is shown`() = runAndroidComposeUiTest {
        val loader = MediaViewerPageData.Loading(Timeline.PaginationDirection.BACKWARDS, 0L, pagerKey = Long.MIN_VALUE)
        val harness = PresenterHarness(listOf(loader), currentIndex = 0, openedEventId = EventId("\$1"))
        setSafeContent { harness.View() }
        // The timeline loaded and the opened item is the oldest
        harness.pages = threeSenders()
        harness.currentIndex = 2
        waitForIdle()
        onNodeWithText("Alice").assertExists()
        assertThat(harness.currentIndex).isEqualTo(2)
        assertThat(harness.events.filterIsInstance<MediaViewerEvent.OnNavigateTo>()).isEmpty()
    }

    @Test
    fun `a drag on the loader before the timeline arrives doesn't keep the opened item from being placed`() = runAndroidComposeUiTest {
        val loader = MediaViewerPageData.Loading(Timeline.PaginationDirection.BACKWARDS, 0L, pagerKey = Long.MIN_VALUE)
        val harness = PresenterHarness(listOf(loader), currentIndex = 0, openedEventId = EventId("\$1"))
        setSafeContent { harness.View() }
        onNodeWithTag(MediaViewerTestTags.PAGER).performTouchInput { swipeRight() }
        waitForIdle()
        harness.pages = threeSenders()
        harness.currentIndex = 2
        waitForIdle()
        onNodeWithText("Alice").assertExists()
        assertThat(harness.currentIndex).isEqualTo(2)
    }

    @Test
    fun `a page moved to without a drag, as TalkBack does, stays when the presenter finds the opened item again`() = runAndroidComposeUiTest {
        val harness = PresenterHarness(threeSenders(), currentIndex = 0, openedEventId = EventId("\$3"))
        setSafeContent { harness.View() }
        onNodeWithText("Carol").assertExists()
        // TalkBack's scroll action on the pager: no drag
        onNodeWithTag(MediaViewerTestTags.PAGER).performScrollToIndex(1)
        waitForIdle()
        onNodeWithText("Bob").assertExists()
        assertThat(harness.currentIndex).isEqualTo(1)
        harness.currentIndex = 0
        waitForIdle()
        onNodeWithText("Bob").assertExists()
        assertThat(harness.currentIndex).isEqualTo(1)
    }

    @Test
    fun `a thumbnail's page stays when the presenter finds the opened item again`() = runAndroidComposeUiTest {
        val harness = PresenterHarness(threeSenders(), currentIndex = 0, openedEventId = EventId("\$3"))
        setSafeContent { harness.View() }
        onNodeWithContentDescription("1 of 3").performClick()
        waitForIdle()
        onNodeWithText("Alice").assertExists()
        harness.currentIndex = 0
        waitForIdle()
        onNodeWithText("Alice").assertExists()
        assertThat(harness.currentIndex).isEqualTo(2)
    }

    @Test
    fun `after the person moved, a picture arriving before the page keeps chrome and presenter on it`() = runAndroidComposeUiTest {
        val pages = threeSenders()
        val harness = PresenterHarness(pages, currentIndex = 0, openedEventId = EventId("\$3"))
        setSafeContent { harness.View() }
        onAllNodesWithTag(MediaViewerTestTags.PAGE)[0].performTouchInput { swipeRight() }
        waitForIdle()
        onNodeWithText("Bob").assertExists()
        val dave =
            aMediaViewerPageData(downloadedMedia = downloaded(), mediaInfo = anImageMediaInfo(senderName = "Dave"), eventId = EventId("\$4"), pagerKey = 4)
        harness.pages = listOf(dave) + pages
        waitForIdle()
        onNodeWithText("Bob").assertExists()
        assertThat(harness.currentIndex).isEqualTo(2)
    }

    private fun threeSenders() = listOf("Carol" to 3L, "Bob" to 2L, "Alice" to 1L).map { (name, key) ->
        aMediaViewerPageData(downloadedMedia = downloaded(), mediaInfo = anImageMediaInfo(senderName = name), eventId = EventId("\$$key"), pagerKey = key)
    }

    @Test
    fun `a page the person swiped to stays when a pagination ends and the presenter finds the opened item again`() = runAndroidComposeUiTest {
        val loader = MediaViewerPageData.Loading(Timeline.PaginationDirection.FORWARDS, 0L, pagerKey = -1L)
        val pages = listOf("Carol" to 3L, "Bob" to 2L, "Alice" to 1L).map { (name, key) ->
            aMediaViewerPageData(downloadedMedia = downloaded(), mediaInfo = anImageMediaInfo(senderName = name), eventId = EventId("\$$key"), pagerKey = key)
        }
        // Opened on Carol's, with newer media still to load
        val harness = PresenterHarness(listOf(loader) + pages, currentIndex = 1, openedEventId = EventId("\$3"))
        setSafeContent { harness.View() }
        onNodeWithText("Carol").assertExists()
        // The person swipes to the older one, Bob's
        onAllNodesWithTag(MediaViewerTestTags.PAGE)[0].performTouchInput { swipeRight() }
        waitForIdle()
        onNodeWithText("Bob").assertExists()
        assertThat(harness.currentIndex).isEqualTo(2)
        // The live end is reached: the loader goes, and upstream's presenter finds the opened item again
        harness.pages = pages
        harness.currentIndex = 0
        waitForIdle()
        onNodeWithText("Bob").assertExists()
        onNodeWithText("Carol").assertDoesNotExist()
        assertThat(harness.currentIndex).isEqualTo(1)
    }

    private fun downloaded() = AsyncData.Success(LocalMedia(uri, anImageMediaInfo()))

    /** Upstream's presenter as far as the page goes: OnNavigateTo moves its index. */
    private class PresenterHarness(
        pages: List<MediaViewerPageData>,
        currentIndex: Int,
        private val openedEventId: EventId? = null,
    ) {
        var pages by mutableStateOf(pages)
        var currentIndex by mutableIntStateOf(currentIndex)
        val events = mutableListOf<MediaViewerEvent>()

        @Composable
        fun View() {
            val base = aSpiralMediaViewerState(pages, currentIndex = currentIndex)
            SpiralMediaViewerView(
                state = base.copy(
                    viewer = base.viewer.copy(initiallySelectedEventId = openedEventId, eventSink = { event ->
                        events += event
                        if (event is MediaViewerEvent.OnNavigateTo) currentIndex = event.index
                    }),
                ),
                textFileViewer = { _, _ -> },
                audioFocus = null,
                onBackClick = {},
            )
        }
    }

    @Test
    fun `close, Back, a drag and a removal close the viewer once between them`() = runAndroidComposeUiTest {
        var closes = 0
        var removed by mutableStateOf(false)
        setSafeContent {
            SpiralMediaViewerView(
                state = aSpiralMediaViewerState(listOf(picture(0))),
                textFileViewer = { _, _ -> },
                audioFocus = null,
                onBackClick = { closes++ },
                closeRequested = removed,
            )
        }
        onNodeWithTag(MediaViewerTestTags.CLOSE).performClick()
        runOnUiThread { activity!!.onBackPressedDispatcher.onBackPressed() }
        removed = true
        onAllNodesWithTag(MediaViewerTestTags.PAGE)[0].performTouchInput { swipeDown(startY = centerY) }
        mainClock.advanceTimeBy(1_000)
        assertThat(closes).isEqualTo(1)
    }

    @Test
    fun `a drag far enough down closes the viewer`() = runAndroidComposeUiTest {
        var closes = 0
        setView(aSpiralMediaViewerState(listOf(picture(0))), onBackClick = { closes++ })
        onAllNodesWithTag(MediaViewerTestTags.PAGE)[0].performTouchInput { swipeDown(startY = centerY) }
        mainClock.advanceTimeBy(1_000)
        assertThat(closes).isEqualTo(1)
    }

    @Test
    fun `a failed download offers Retry in the page and keeps the chrome`() = runAndroidComposeUiTest {
        val events = mutableListOf<MediaViewerEvent>()
        val failed = picture(0, downloaded = AsyncData.Failure(IllegalStateException("offline")))
        val base = aSpiralMediaViewerState(listOf(failed))
        setView(base.copy(viewer = base.viewer.copy(eventSink = { events += it })))
        events.clear()
        onNodeWithTag(MediaViewerTestTags.CLOSE).assertExists()
        onNodeWithTag(MediaViewerTestTags.RETRY).performClick()
        assertThat(events).contains(MediaViewerEvent.LoadMedia(failed))
    }

    @Test
    fun `the strip shows the page a thumbnail stands for`() = runAndroidComposeUiTest {
        val events = mutableListOf<MediaViewerEvent>()
        val pages = listOf(picture(2), picture(1), picture(0))
        val base = aSpiralMediaViewerState(pages, currentIndex = 0)
        setView(base.copy(viewer = base.viewer.copy(eventSink = { events += it })))
        // The oldest is "1 of 3".
        onNodeWithContentDescription("1 of 3").performClick()
        mainClock.advanceTimeBy(2_000)
        assertThat(events).contains(MediaViewerEvent.OnNavigateTo(2))
    }

    @Test
    fun `TalkBack reads the top first, then the media, then the bottom`() = runAndroidComposeUiTest {
        setView(aSpiralMediaViewerState(listOf(picture(1), picture(0))))
        fun indexOfGroupAround(tag: String): Float? {
            var node = onAllNodesWithTag(tag, useUnmergedTree = true)[0].fetchSemanticsNode()
            while (true) {
                if (node.config.contains(SemanticsProperties.TraversalIndex)) return node.config[SemanticsProperties.TraversalIndex]
                node = node.parent ?: return null
            }
        }
        val top = indexOfGroupAround(MediaViewerTestTags.CLOSE)!!
        val media = indexOfGroupAround(MediaViewerTestTags.PAGE)!!
        val bottom = indexOfGroupAround(MediaViewerTestTags.SHARE)!!
        assertThat(top).isLessThan(media)
        assertThat(media).isLessThan(bottom)
    }

    @Test
    fun `the strip shows no picture the content scanner refused`() = runAndroidComposeUiTest {
        val refused = NoopContentValidationState(ContentValidationValue.Invalid)
        val pages = listOf(
            aMediaViewerPageData(eventId = EventId("\$e1"), pagerKey = 1, validationState = refused, thumbnailSource = MediaSource("mxc://refused")),
            picture(0),
        )
        val state = aSpiralMediaViewerState(pages, currentIndex = 1)
        assertThat(state.thumbnails.first { it.pagerKey == 1L }.validationState).isSameInstanceAs(refused)
        setView(state)
        // Only the cleared one draws its picture; the refused one its kind's glyph.
        onAllNodesWithTag(MediaViewerTestTags.STRIP_PICTURE, useUnmergedTree = true).assertCountEquals(1)
    }
}
