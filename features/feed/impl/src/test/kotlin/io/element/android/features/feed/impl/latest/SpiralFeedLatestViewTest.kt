/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.latest

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.api.FeedAuthorRef
import io.element.android.features.feed.api.FeedReportSubject
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedCardAction
import io.element.android.features.feed.impl.components.FeedCardCompositions
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.components.PREVIEW_NOW
import io.element.android.features.feed.impl.components.aPreviewPost
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.feed.api.PendingPost
import io.element.android.libraries.feed.api.core.FeedDelivery
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.platformsync.api.SyncLine
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.feed.FeedCounts
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
class SpiralFeedLatestViewTest : RobolectricTest() {
    private val scope = object : HomeTabScope {
        override val bottomBarPadding = PaddingValues()
        override val reselections = emptyFlow<Unit>()
        override fun open(route: HomeRoute) = Unit
    }

    @Test
    fun `pulling the list down under the tab bar asks for a refresh`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = mutableListOf<FeedLatestEvent>()
        setContent {
            SpiralFeedLatestView(state = aFeedLatestState(eventSink = { events += it }), scope = scope, onOpen = {}, fixedNow = PREVIEW_NOW)
        }
        onNodeWithTag(TestTags.spiralFeedList.value).performTouchInput { swipeDown(startY = top + 10f, endY = bottom) }
        waitForIdle()
        assertThat(events).contains(FeedLatestEvent.PullToRefresh)
    }

    @Test
    fun `the pill and the connection line float over the list, the first row keeps its place`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aFeedLatestState(pinned = null))
        setContent {
            SpiralFeedLatestView(state = state, scope = scope, onOpen = {}, fixedNow = PREVIEW_NOW)
        }
        val before = firstPost().fetchSemanticsNode().boundsInRoot
        state = state.copy(pill = FeedCounts.NewPosts.Count(3), line = SyncLine.Updating)
        waitForIdle()
        onNodeWithTag(TestTags.spiralFeedPill.value).assertIsDisplayed()
        assertThat(firstPost().fetchSemanticsNode().boundsInRoot).isEqualTo(before)
    }

    @Test
    fun `a failed first page says so with Retry, never an empty feed`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = mutableListOf<FeedLatestEvent>()
        setContent {
            SpiralFeedLatestView(
                state = aFeedLatestState(content = FeedLatestContent.Failed, posts = emptyList(), pinned = null, eventSink = { events += it }),
                scope = scope,
                onOpen = {},
            )
        }
        val activity = activity!!
        onNode(hasText(activity.getString(SpiralStrings.screen_feed_load_failed_title))).assertIsDisplayed()
        assertThat(onAllNodes(hasText(activity.getString(SpiralStrings.screen_feed_empty_title))).fetchSemanticsNodes()).isEmpty()
        onNodeWithTag(TestTags.spiralFeedRetry.value).performClick()
        assertThat(events).containsExactly(FeedLatestEvent.Retry)
    }

    @Test
    fun `a card opens its post, and its like goes to the presenter`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = mutableListOf<FeedLatestEvent>()
        val opened = mutableListOf<FeedTarget>()
        val post = aPreviewPost(id = "p1")
        setContent {
            SpiralFeedLatestView(
                state = aFeedLatestState(pinned = null, posts = listOf(post), pages = ALL_PAGES, eventSink = { events += it }),
                scope = scope,
                onOpen = { opened += it },
                fixedNow = PREVIEW_NOW,
            )
        }
        firstPost().performClick()
        firstPost().performCustomAction(activity!!.getString(SpiralStrings.a11y_feed_like))
        assertThat(opened).containsExactly(FeedTarget.Post("p1"))
        assertThat(events).contains(FeedLatestEvent.Card("p1", FeedCardAction.Like))
    }

    @Test
    fun `the person's own post on its way doesn't move what they read, and the request shows it at the top`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aFeedLatestState(pinned = null, posts = (1..30).map { aPreviewPost(id = "p$it", text = "Post $it") }))
        val listState = LazyListState()
        setContent {
            SpiralFeedLatestView(state = state, scope = scope, onOpen = {}, listState = listState, fixedNow = PREVIEW_NOW)
        }
        runOnUiThread { listState.requestScrollToItem(10) }
        waitForIdle()
        val reading = listState.layoutInfo.visibleItemsInfo.first().key
        val pending = FeedLatestItem.Pending(PendingPost("k1", "Mine", FeedDelivery.Sending, null))
        state = state.copy(items = (listOf(pending) + state.items).toImmutableList())
        waitForIdle()
        assertThat(listState.layoutInfo.visibleItemsInfo.first().key).isEqualTo(reading)
        state = state.copy(scrollToTopRequest = 1)
        waitForIdle()
        assertThat(listState.firstVisibleItemIndex).isEqualTo(0)
        assertThat(listState.layoutInfo.visibleItemsInfo.first().key).isEqualTo("k1")
    }

    @Test
    fun `a short page that lands while the end is in view asks for the next one`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = mutableListOf<FeedLatestEvent>()
        var state by mutableStateOf(
            aFeedLatestState(pinned = null, posts = listOf(aPreviewPost(id = "a")), more = FeedMoreRow.Loading, eventSink = { events += it })
        )
        setContent {
            SpiralFeedLatestView(state = state, scope = scope, onOpen = {}, fixedNow = PREVIEW_NOW)
        }
        waitForIdle()
        assertThat(events).isEmpty()
        // The page answered with one more post and a cursor: the end is still in view.
        state = state.copy(items = (state.items + FeedLatestItem.Post(aPreviewPost(id = "b"), "b")).toImmutableList(), more = FeedMoreRow.Idle)
        waitForIdle()
        assertThat(events).containsExactly(FeedLatestEvent.LoadMore(asked = false))
    }

    @Test
    fun `nothing is a button for a page this build hasn't`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            SpiralFeedLatestView(
                state = aFeedLatestState(pinned = null, posts = listOf(aPreviewPost(id = "a", text = "No link here", likes = 3)), bell = 2),
                scope = scope,
                onOpen = {},
                fixedNow = PREVIEW_NOW,
            )
        }
        val card = firstPost().fetchSemanticsNode().config
        assertThat(card.getOrNull(SemanticsActions.OnClick)).isNull()
        assertThat(card.getOrNull(SemanticsProperties.Role)).isNull()
        val actions = card[SemanticsActions.CustomActions].map { it.label }
        val activity = activity!!
        assertThat(actions).containsExactly(activity.getString(SpiralStrings.a11y_feed_like), activity.getString(SpiralStrings.screen_feed_hide_action))
        listOf(TestTags.spiralFeedBell, TestTags.spiralFeedOwnPosts).forEach { tag ->
            assertThat(onAllNodes(hasTestTag(tag.value) and hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes()).isEmpty()
        }
        assertThat(onAllNodes(hasClickAction()).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) })
            .containsNoneOf(TestTags.spiralFeedBell.value, TestTags.spiralFeedOwnPosts.value, TestTags.spiralFeedPost.value)
    }

    @Test
    fun `with the pages built, the card, the bell and the own avatar are buttons`() = runAndroidComposeUiTest<ComponentActivity> {
        val opened = mutableListOf<FeedTarget>()
        setContent {
            SpiralFeedLatestView(
                state = aFeedLatestState(pinned = null, posts = listOf(aPreviewPost(id = "a")), pages = ALL_PAGES),
                scope = scope,
                onOpen = { opened += it },
                fixedNow = PREVIEW_NOW,
            )
        }
        onNodeWithTag(TestTags.spiralFeedBell.value).performClick()
        onNodeWithTag(TestTags.spiralFeedOwnPosts.value).performClick()
        firstPost().performClick()
        assertThat(opened).containsExactly(FeedTarget.Activity, FeedTarget.OwnPosts, FeedTarget.Post("a")).inOrder()
    }

    @Test
    fun `Read more shows the whole pinned post in place while its page isn't built`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            // Six lines, whatever the test's font measures
            val pinned = aPreviewPost(id = "pinned", text = "One\nTwo\nThree\nFour\nFive\nSix")
            SpiralFeedLatestView(state = aFeedLatestState(pinned = pinned), scope = scope, onOpen = {}, fixedNow = PREVIEW_NOW)
        }
        fun shownLines(): Int {
            val node = onNode(hasText("One\nTwo", substring = true), useUnmergedTree = true).fetchSemanticsNode()
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            return layouts.single().lineCount
        }
        assertThat(shownLines()).isEqualTo(4)
        onNodeWithTag(TestTags.spiralFeedReadMore.value).performClick()
        waitForIdle()
        assertThat(onAllNodesWithTag(TestTags.spiralFeedReadMore.value).fetchSemanticsNodes()).isEmpty()
        assertThat(shownLines()).isEqualTo(6)
    }

    @Test
    fun `with this build's pages, the card, its author, likers, comment, share, report and the bell open them`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val opened = mutableListOf<FeedTarget>()
            setContent {
                SpiralFeedLatestView(
                    state = aFeedLatestState(
                        pinned = null,
                        posts = listOf(aPreviewPost(id = "a", text = "No link here", likes = 3)),
                        bell = 2,
                        pages = FeedPages.BUILT
                    ),
                    scope = scope,
                    onOpen = { opened += it },
                    fixedNow = PREVIEW_NOW,
                )
            }
            val activity = activity!!
            val actions = firstPost().fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
            assertThat(actions).containsExactly(
                activity.getString(SpiralStrings.a11y_feed_open_author, "Ann"),
                activity.getString(SpiralStrings.a11y_feed_like),
                activity.getString(SpiralStrings.a11y_feed_show_likers),
                activity.getString(SpiralStrings.a11y_feed_comment),
                activity.getString(SpiralStrings.screen_feed_share_action),
                activity.getString(SpiralStrings.screen_feed_hide_action),
                activity.getString(SpiralStrings.screen_feed_report_post_action),
            ).inOrder()
            firstPost().performCustomAction(activity.getString(SpiralStrings.a11y_feed_open_author, "Ann"))
            firstPost().performCustomAction(activity.getString(SpiralStrings.a11y_feed_show_likers))
            firstPost().performCustomAction(activity.getString(SpiralStrings.a11y_feed_comment))
            firstPost().performCustomAction(activity.getString(SpiralStrings.screen_feed_share_action))
            firstPost().performCustomAction(activity.getString(SpiralStrings.screen_feed_report_post_action))
            onNodeWithTag(TestTags.spiralFeedOwnPosts.value).performClick()
            onNodeWithTag(TestTags.spiralFeedBell.value).performClick()
            firstPost().performClick()
            assertThat(opened).containsExactly(
                FeedTarget.Author("@ann:spiral.md", FeedAuthorRef("Ann", null, null, isOfficial = false, isNameWithheld = false)),
                FeedTarget.Likers("a"),
                FeedTarget.Post("a"),
                FeedTarget.Share("a"),
                FeedTarget.Report(FeedReportSubject.Post("a")),
                FeedTarget.OwnPosts,
                FeedTarget.Activity,
                FeedTarget.Post("a"),
            ).inOrder()
        }

    @Test
    fun `Read more opens the pinned post's page`() = runAndroidComposeUiTest<ComponentActivity> {
        val opened = mutableListOf<FeedTarget>()
        setContent {
            val pinned = aPreviewPost(id = "pinned", text = "One\nTwo\nThree\nFour\nFive\nSix")
            SpiralFeedLatestView(
                state = aFeedLatestState(pinned = pinned, pages = FeedPages.BUILT),
                scope = scope,
                onOpen = { opened += it },
                fixedNow = PREVIEW_NOW,
            )
        }
        onNodeWithTag(TestTags.spiralFeedReadMore.value).performClick()
        assertThat(opened).containsExactly(FeedTarget.Post("pinned"))
    }

    @Test
    fun `a hide shows its progress only after 200 ms`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            SpiralFeedLatestView(state = aFeedLatestState(isHiding = true), scope = scope, onOpen = {}, fixedNow = PREVIEW_NOW)
        }
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(150)
        assertThat(onAllNodesWithTag(TestTags.spiralFeedHideProgress.value).fetchSemanticsNodes()).isEmpty()
        mainClock.advanceTimeBy(100)
        onNodeWithTag(TestTags.spiralFeedHideProgress.value).assertExists()
    }

    @Test
    fun `a like draws again only its own card`() = runAndroidComposeUiTest<ComponentActivity> {
        val composed = mutableListOf<String>()
        val posts = listOf(aPreviewPost(id = "a"), aPreviewPost(id = "b"), aPreviewPost(id = "c"))
        var state by mutableStateOf(aFeedLatestState(pinned = null, posts = posts))
        FeedCardCompositions.listener = { composed += it }
        try {
            setContent {
                SpiralFeedLatestView(state = state, scope = scope, onOpen = {}, fixedNow = PREVIEW_NOW)
            }
            waitForIdle()
            composed.clear()
            val liked = posts.map { if (it.id == "b") it.copy(isLiked = true, counts = it.counts.copy(likes = 1)) else it }
            // As the presenter gives it: a new state, a new list, the same posts but one
            state = aFeedLatestState(pinned = null, posts = liked).copy(eventSink = state.eventSink, revealed = state.revealed)
            waitForIdle()
            assertThat(composed).containsExactly("b")
        } finally {
            FeedCardCompositions.listener = null
        }
    }

    @Test
    fun `a request to show the top is carried out once and said so`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = mutableListOf<FeedLatestEvent>()
        val listState = LazyListState()
        setContent {
            SpiralFeedLatestView(
                state = aFeedLatestState(pinned = null, posts = (1..30).map { aPreviewPost(id = "p$it") }, eventSink = { events += it })
                    .copy(scrollToTopRequest = 1),
                scope = scope,
                onOpen = {},
                listState = listState,
                fixedNow = PREVIEW_NOW,
            )
        }
        waitForIdle()
        assertThat(events).contains(FeedLatestEvent.ScrolledToTop(1))
    }

    // Real text measuring, so that 200 % is as wide as on a phone
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun `the bell's count stays a corner badge inside the bar at 200 %, beside the pill`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                SpiralFeedLatestView(
                    state = aFeedLatestState(pill = FeedCounts.NewPosts.Count(3), bell = 3),
                    scope = scope,
                    onOpen = {},
                    fixedNow = PREVIEW_NOW,
                )
            }
        }
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val bell = onNodeWithTag(TestTags.spiralFeedBell.value, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val count = onNodeWithTag(TestTags.spiralFeedBellCount.value, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertThat(count.right).isAtMost(bell.right)
        assertThat(count.right).isAtMost(root.right)
        assertThat(count.top).isAtLeast(bell.top)
        // A corner badge: the bell's glyph, in the button's middle, stays in sight
        assertThat(count.contains(bell.center)).isFalse()
    }

    private fun androidx.compose.ui.test.ComposeUiTest.firstPost() = onAllNodesWithTag(TestTags.spiralFeedPost.value).onFirst()
}

internal val ALL_PAGES = FeedPages(post = true, author = true, likers = true, share = true, report = true, activity = true, ownPosts = true, notices = true)

/** TalkBack's way to a card's buttons. */
internal fun SemanticsNodeInteraction.performCustomAction(label: String) {
    val action = fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }
    action.action()
}
