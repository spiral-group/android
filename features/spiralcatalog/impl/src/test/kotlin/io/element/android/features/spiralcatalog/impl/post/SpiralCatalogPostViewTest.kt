/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.post

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcatalog.impl.backgammon
import io.element.android.features.spiralcatalog.impl.dots
import io.element.android.features.spiralcatalog.impl.seaBattle
import io.element.android.features.spiralcatalog.impl.ticTacToe
import io.element.android.features.spiralcatalog.impl.whoWheel
import io.element.android.features.spiralpost.api.LocalSpiralPostTimeline
import io.element.android.features.spiralpost.api.SpiralPostCode
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.features.spiralpost.api.SpiralPreviewLanding
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.toImmutableList
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * I7 rows 12, 13, 15, 18, 19 and 21: what the page draws of its state. The post is a stand-in box from a fake timeline, which runs nothing:
 * a WebView or SurfaceView takes touches its own way, so row 15 is walked on the emulator too (AD68's phone box stays open).
 */
@OptIn(ExperimentalTestApi::class)
class SpiralCatalogPostViewTest : RobolectricTest() {
    private val timeline = FakeSpiralPostTimeline()
    private val twoShelf = listOf(ticTacToe, dots, seaBattle, backgammon)

    // Row 12

    @Test
    fun `the pill reads the shelf and n of N`() = runAndroidComposeUiTest<ComponentActivity> {
        setPage(aPostState(items = twoShelf, page = 2))

        // One element for a screen reader: «For two · 3 of 4»; the shelf's name alone is also a fact's words («For two, in any chat»)
        val position = activity!!.getString(SpiralStrings.screen_interactive_catalog_page_position, 3, 4)
        onNode(hasText("For two", substring = true) and hasText(position, substring = true)).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "fa")
    fun `the pill joins the shelf and its place with the language's separator`() = runAndroidComposeUiTest<ComponentActivity> {
        setPage(aPostState(items = twoShelf, page = 2))

        val position = activity!!.getString(SpiralStrings.screen_interactive_catalog_page_position, 3, 4)
        onNode(hasText("\u060C $position", substring = true)).assertIsDisplayed()
    }

    @Test
    fun `a swipe on the details turns the page`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = mutableListOf<SpiralCatalogPostEvent>()
        setPage(aPostState(items = twoShelf, page = 2, eventSink = { events += it }))

        onNode(hasText(seaBattle.description)).swipeBack(rootWidth())
        waitForIdle()

        assertThat(events.turns(from = 2)).containsExactly(SpiralCatalogPostEvent.ShowPage(1))
    }

    // Row 13

    @Test
    fun `the page in front plays through the post timeline, and no other page does`() = runAndroidComposeUiTest<ComponentActivity> {
        val state = aPostState(items = twoShelf, page = 2)
        setPage(state)

        onNodeWithTag(FAKE_POST_TAG).assertIsDisplayed()
        assertThat(timeline.composed.distinct()).containsExactly(state.current!!.live)
    }

    // Row 15

    @Test
    fun `a drag that starts on the post doesn't turn the page`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = mutableListOf<SpiralCatalogPostEvent>()
        setPage(aPostState(items = twoShelf, page = 2, eventSink = { events += it }))

        // The same gesture as on the details, which turns the page
        onNodeWithTag(FAKE_POST_TAG).swipeBack(rootWidth())
        waitForIdle()

        assertThat(events.turns(from = 2)).isEmpty()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h640dp")
    @Test
    fun `at 200 percent a drag up that starts on the post scrolls the page`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = mutableListOf<SpiralCatalogPostEvent>()
        setPage(aPostState(items = twoShelf, page = 2, eventSink = { events += it }), fontScale = 2f)
        val before = onNodeWithTag(FAKE_POST_TAG).bounds().top

        onNodeWithTag(FAKE_POST_TAG).performTouchInput {
            swipe(start = Offset(centerX, bottom - 10f), end = Offset(centerX, top + 10f), durationMillis = 300)
        }
        waitForIdle()

        assertThat(onNodeWithTag(FAKE_POST_TAG).bounds().top).isLessThan(before)
        assertThat(events.turns(from = 2)).isEmpty()
    }

    // A page that handles a drag itself claims it (Chromium asks its parents not to intercept): the page holds still under it
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h640dp")
    @Test
    fun `at 200 percent a drag the live post claims doesn't scroll the page`() = runAndroidComposeUiTest<ComponentActivity> {
        timeline.claimsGestures = true
        setPage(aPostState(items = twoShelf, page = 2), fontScale = 2f)
        val before = onNodeWithTag(FAKE_POST_TAG).bounds().top

        onNodeWithTag(FAKE_POST_TAG).performTouchInput {
            swipe(start = Offset(centerX, bottom - 10f), end = Offset(centerX, top + 10f), durationMillis = 300)
        }
        waitForIdle()

        assertThat(onNodeWithTag(FAKE_POST_TAG).bounds().top).isEqualTo(before)
    }

    // Row 18

    @Config(qualifiers = "w320dp-h2000dp")
    @Test
    fun `Send is labelled with the room it goes to`() = runAndroidComposeUiTest<ComponentActivity> {
        setPage(aPostState(items = listOf(whoWheel), page = 0))

        send().assertIsDisplayed().assertIsEnabled()
    }

    // Row 19

    @Config(qualifiers = "w320dp-h2000dp")
    @Test
    fun `a template over 2 MiB shows its line above the disabled Send`() = runAndroidComposeUiTest<ComponentActivity> {
        setPage(aPostState(items = listOf(whoWheel), page = 0, send = CatalogSend.TooLarge))

        val line = onNode(hasText(activity!!.getString(SpiralStrings.screen_room_interactive_post_too_large_to_send))).assertIsDisplayed()
        send().assertIsNotEnabled()
        assertThat(line.bounds().bottom).isAtMost(send().bounds().top)
    }

    @Config(qualifiers = "w320dp-h2000dp")
    @Test
    fun `files that didn't arrive say so above the disabled Send, with Retry`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = mutableListOf<SpiralCatalogPostEvent>()
        setPage(aPostState(items = listOf(whoWheel), page = 0, send = CatalogSend.Missing, eventSink = { events += it }))

        onNode(hasText(activity!!.getString(SpiralStrings.screen_interactive_catalog_error_hint))).assertIsDisplayed()
        send().assertIsNotEnabled()
        onNode(hasText(activity!!.getString(CommonStrings.action_retry))).performClick()

        assertThat(events).contains(SpiralCatalogPostEvent.RetryFiles)
    }

    @Config(qualifiers = "w320dp-h2000dp")
    @Test
    fun `Send names the template of its own page`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = mutableListOf<SpiralCatalogPostEvent>()
        setPage(aPostState(items = listOf(whoWheel), page = 0, eventSink = { events += it }))

        send().performClick()

        assertThat(events.filterIsInstance<SpiralCatalogPostEvent.Send>()).containsExactly(SpiralCatalogPostEvent.Send(whoWheel.id))
    }

    // Row 21: real text measuring, so that 200 % is as wide as on a phone

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h2000dp")
    @Test
    fun `at 200 percent the actions stack, the agent's button above Send`() = runAndroidComposeUiTest<ComponentActivity> {
        setPage(aPostState(items = listOf(whoWheel), page = 0), fontScale = 2f)

        val change = change().bounds()
        val send = send().bounds()
        assertThat(change.bottom).isAtMost(send.top)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h2000dp")
    @Test
    fun `at 100 percent the agent's button and Send share a row`() = runAndroidComposeUiTest<ComponentActivity> {
        setPage(aPostState(items = listOf(whoWheel), page = 0), fontScale = 1f)

        val change = change().bounds()
        val send = send().bounds()
        assertWithMessage("one row: each starts above the other's bottom").that(change.top < send.bottom && send.top < change.bottom).isTrue()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "ar-w320dp-h2000dp")
    @Test
    fun `at 200 percent in Arabic no fact chip, banner or action is cut`() = runAndroidComposeUiTest<ComponentActivity> {
        setPage(aPostState(items = listOf(whoWheel), page = 0), fontScale = 2f)
        val activity = activity!!
        val root = onRoot().bounds()
        val texts = listOf(
            // whoWheel's facts, as P4 gives them: PlayersGroup, Names, SameForAll
            activity.getString(SpiralStrings.screen_interactive_catalog_fact_players_group),
            activity.getString(SpiralStrings.screen_interactive_catalog_fact_names),
            activity.getString(SpiralStrings.screen_interactive_catalog_fact_same_for_all),
            activity.getString(SpiralStrings.screen_interactive_catalog_preview_try),
            activity.getString(CommonStrings.action_send),
        )

        for (text in texts) {
            val node = onAllNodes(hasText(text), useUnmergedTree = true).onFirst()
            val semantics = node.fetchSemanticsNode()
            val layouts = mutableListOf<TextLayoutResult>()
            semantics.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            assertWithMessage("«$text» overflows its line").that(layouts.single().hasVisualOverflow).isFalse()
            val shown = semantics.boundsInRoot
            assertWithMessage("«$text» is clipped by what holds it").that(shown.width).isWithin(1f).of(semantics.size.width.toFloat())
            assertWithMessage("«$text» is clipped by what holds it").that(shown.height).isWithin(1f).of(semantics.size.height.toFloat())
            assertWithMessage("«$text» leaves the screen").that(shown.left >= root.left && shown.right <= root.right).isTrue()
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "ar-w320dp-h2000dp")
    @Test
    fun `at 200 percent in Arabic the Fill in row is not cut`() = runAndroidComposeUiTest<ComponentActivity> {
        val ask = "Who's coming, and when?"
        setPage(aPostState(items = listOf(whoWheel), page = 0, choice = CatalogChoice.FillIn(ask)), fontScale = 2f)
        val activity = activity!!

        assertNothingCut(
            activity.getString(SpiralStrings.screen_interactive_catalog_fill_in),
            activity.getString(SpiralStrings.screen_interactive_catalog_preview_asks, ask),
        )
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "ar-w320dp-h2000dp")
    @Test
    fun `at 200 percent in Arabic the Create an agent row is not cut`() = runAndroidComposeUiTest<ComponentActivity> {
        setPage(aPostState(items = listOf(whoWheel), page = 0, choice = CatalogChoice.CreateAgent), fontScale = 2f)
        val activity = activity!!

        assertNothingCut(
            activity.getString(SpiralStrings.screen_interactive_catalog_create_agent),
            activity.getString(SpiralStrings.screen_interactive_catalog_agent_fills_hint),
        )
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "ar-w320dp-h2000dp")
    @Test
    fun `at 200 percent in Arabic the Setting up row is not cut`() = runAndroidComposeUiTest<ComponentActivity> {
        setPage(aPostState(items = listOf(whoWheel), page = 0, choice = CatalogChoice.AgentSettingUp), fontScale = 2f)
        val activity = activity!!

        assertNothingCut(
            activity.getString(SpiralStrings.screen_interactive_catalog_agent_setting_up_action),
            activity.getString(SpiralStrings.screen_interactive_catalog_agent_setting_up),
        )
    }

    /** Each of [texts] is drawn whole: no overflow of its line, not clipped by what holds it, and within the screen. */
    private fun AndroidComposeUiTest<ComponentActivity>.assertNothingCut(vararg texts: String) {
        val root = onRoot().bounds()
        for (text in texts) {
            val node = onAllNodes(hasText(text), useUnmergedTree = true).onFirst()
            val semantics = node.fetchSemanticsNode()
            val layouts = mutableListOf<TextLayoutResult>()
            semantics.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            assertWithMessage("«$text» overflows its line").that(layouts.single().hasVisualOverflow).isFalse()
            val shown = semantics.boundsInRoot
            assertWithMessage("«$text» is clipped by what holds it").that(shown.width).isWithin(1f).of(semantics.size.width.toFloat())
            assertWithMessage("«$text» is clipped by what holds it").that(shown.height).isWithin(1f).of(semantics.size.height.toFloat())
            assertWithMessage("«$text» leaves the screen").that(shown.left >= root.left && shown.right <= root.right).isTrue()
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setPage(state: SpiralCatalogPostState, fontScale: Float? = null) {
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalSpiralPostTimeline provides timeline,
                LocalDensity provides Density(density.density, fontScale ?: density.fontScale),
            ) {
                SpiralCatalogPostView(state = state, onBack = {})
            }
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.send(): SemanticsNodeInteraction =
        onAllNodes(hasContentDescription(activity!!.getString(SpiralStrings.a11y_interactive_post_send_to_chat, ROOM_NAME))).onFirst()

    private fun AndroidComposeUiTest<ComponentActivity>.change(): SemanticsNodeInteraction {
        val change = activity!!.getString(SpiralStrings.screen_interactive_catalog_change_with_agent)
        return onAllNodes(hasContentDescription(change) or hasText(change)).onFirst()
    }

    private fun SemanticsNodeInteraction.bounds(): Rect = fetchSemanticsNode().boundsInRoot

    private fun AndroidComposeUiTest<ComponentActivity>.rootWidth(): Float = onRoot().bounds().width

    /**
     * A drag toward the previous page (to the right, in English) that starts just inside this node's start and runs three quarters of the
     * screen: long enough to turn a page wherever it starts, however narrow the node.
     */
    private fun SemanticsNodeInteraction.swipeBack(screenWidth: Float) = performTouchInput {
        val start = Offset(left + 10f, centerY)
        swipe(start = start, end = start + Offset(screenWidth * 0.75f, 0f), durationMillis = 300)
    }

    /** The pages the pager settled on other than [from], the one it opened on. */
    private fun List<SpiralCatalogPostEvent>.turns(from: Int) = filterIsInstance<SpiralCatalogPostEvent.ShowPage>().filter { it.index != from }

    private companion object {
        const val ROOM_NAME = "Friends"
    }
}

/** A page over [items], the one at [page] in front with its post live; every other page shows its still. */
internal fun aPostState(
    items: List<SpiralCatalogItem>,
    page: Int,
    section: String = "For two",
    choice: CatalogChoice = CatalogChoice.Publish(canChange = true),
    send: CatalogSend = CatalogSend.Ready,
    eventSink: (SpiralCatalogPostEvent) -> Unit = {},
) = SpiralCatalogPostState(
    sectionTitle = section,
    pages = items.mapIndexed { index, item ->
        CatalogPostPage(
            item = item,
            aspect = 1.0,
            choice = choice,
            send = send,
            live = if (index == page) aLivePost(item) else null,
        )
    }.toImmutableList(),
    page = page,
    isSending = false,
    isStarting = false,
    agentPicker = null,
    roomName = "Friends",
    eventSink = eventSink,
)

internal fun aLivePost(item: SpiralCatalogItem) = SpiralPostRef(
    eventId = EventId("\$catalog-${item.id}"),
    sha256 = digestOf(item),
    code = SpiralPostCode.Preview(artifactOf(digestOf(item), "tpl-${item.id}"), SpiralPreviewLanding { Result.success(RoomId("!friends:server.org")) }),
    runtime = item.runtime,
    senderId = UserId("@me:server.org"),
    title = item.title,
)
