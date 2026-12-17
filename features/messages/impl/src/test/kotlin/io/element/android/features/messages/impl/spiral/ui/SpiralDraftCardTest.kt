/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.spiral.drafts.SpiralDraftCardEvent
import io.element.android.features.messages.impl.spiral.drafts.SpiralDraftCardState
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.spiralpost.api.LocalSpiralPostTimeline
import io.element.android.features.spiralpost.api.SpiralPostCode
import io.element.android.features.spiralpost.api.SpiralPostCover
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.features.spiralpost.api.SpiralPostTimeline
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppManifest
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test

/** A draft's card (I6 § 2.5): its preview mounts in the thread's timeline, its hold is the row's menu, and its line sits under the bubble. */
class SpiralDraftCardTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val content = SpiralDraftContent(title = "Poll", version = 2, plainBody = "", draft = null)

    private val preview = SpiralPostRef(
        eventId = EventId("\$draft"),
        sha256 = "aa",
        code = SpiralPostCode.Preview(SpiralAppArtifact("aa", aSpiralAppManifest(), byteArrayOf(1), isCompiled = false)) {
            Result.success(RoomId("!group:server.org"))
        },
        runtime = "1",
        senderId = UserId("@assistant-owner:server.org"),
        title = "Poll",
    )

    /** A timeline whose post shows its cover as [shown], holding the hold it was given; below API 34 the real one does just that. */
    private class FakeSpiralPostTimeline(private val shown: SpiralPostCover) : SpiralPostTimeline {
        val mounted = mutableListOf<SpiralPostRef>()
        var hold: (() -> Unit)? = null

        @Composable
        override fun Post(post: SpiralPostRef, modifier: Modifier, onLongClick: (() -> Unit)?, cover: @Composable (SpiralPostCover) -> Unit) {
            mounted += post
            hold = onLongClick
            Box(modifier) { cover(shown) }
        }

        override fun tapToOpen(post: SpiralPostRef) = Unit

        override fun retry(post: SpiralPostRef) = Unit

        override fun expand(post: SpiralPostRef) = Unit

        @Composable
        override fun Viewer(over: @Composable () -> Unit) = over()

        override val isViewerOpen = MutableStateFlow(false)

        override fun setCovered(covered: Boolean) = Unit

        override fun close() = Unit
    }

    private var longClicks = 0
    private val sent = mutableListOf<Any>()

    private fun state(
        verdict: SpiralDraftCardState.Verdict,
        preview: SpiralPostRef? = null,
        livePost: SpiralDraftCardState.LivePost = SpiralDraftCardState.LivePost.None,
        isRechecking: Boolean = false,
    ) = SpiralDraftCardState(
        verdict = verdict,
        livePost = livePost,
        isPublishing = false,
        isRechecking = isRechecking,
        preview = preview,
        eventSink = { sent += it },
    )

    private fun show(state: SpiralDraftCardState, shown: SpiralPostCover = SpiralPostCover()): FakeSpiralPostTimeline {
        val timeline = FakeSpiralPostTimeline(shown)
        rule.setContent {
            CompositionLocalProvider(LocalSpiralPostTimeline provides timeline) {
                Column {
                    SpiralDraftView(content, state, onContentLayoutChange = {}, onLongClick = { longClicks++ })
                    SpiralDraftLine(content, state)
                }
            }
        }
        return timeline
    }

    private fun text(id: Int, vararg args: Any) = rule.activity.getString(id, *args)

    @Test
    fun `a draft that can go mounts its preview in the timeline, and a hold on it is the row's menu`() = with(rule) {
        val timeline = show(state(SpiralDraftCardState.Verdict.Sendable, preview))
        assertThat(timeline.mounted.map { it.eventId }.distinct()).containsExactly(EventId("\$draft"))
        timeline.hold!!.invoke()
        assertThat(longClicks).isEqualTo(1)
        // Its face is the cover, and Send works whatever the phone plays
        onNode(hasText(text(CommonStrings.action_send)) and hasClickAction()).assertIsEnabled()
        Unit
    }

    @Test
    fun `a draft that can't go shows its face only, and its reason under the bubble`() = with(rule) {
        val timeline = show(state(SpiralDraftCardState.Verdict.BadDigest))
        assertThat(timeline.mounted).isEmpty()
        // Once: in the line, not in the bubble too
        onAllNodes(hasText(text(SpiralStrings.screen_room_interactive_draft_bad_digest)), useUnmergedTree = true).assertCountEquals(1)
        Unit
    }

    @Test
    fun `the version is the line under the bubble, not a line in it`() = with(rule) {
        show(state(SpiralDraftCardState.Verdict.Sendable, preview))
        onAllNodes(hasText(text(SpiralStrings.screen_room_interactive_draft_version, 2)), useUnmergedTree = true).assertCountEquals(1)
        Unit
    }

    @Test
    fun `a thread whose live post couldn't be checked says so, offers Retry first and publish as new beside it, never Send`() = with(rule) {
        show(state(SpiralDraftCardState.Verdict.Sendable, preview, SpiralDraftCardState.LivePost.Unchecked))
        val unknown = text(SpiralStrings.screen_room_interactive_draft_live_post_unknown)
        onAllNodes(hasText(unknown), useUnmergedTree = true).assertCountEquals(1)
        onAllNodes(hasText(text(CommonStrings.action_send)), useUnmergedTree = true).assertCountEquals(0)
        // TalkBack reads the line as the buttons' value, since the line itself is seen only
        onNode(hasText(text(CommonStrings.action_retry)) and hasClickAction())
            .assertIsEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, unknown))
            .performClick()
        onNode(hasText(text(SpiralStrings.screen_room_interactive_post_publish_new)) and hasClickAction()).assertIsEnabled().performClick()
        assertThat(sent).containsExactly(SpiralDraftCardEvent.RetryCheck, SpiralDraftCardEvent.PublishAsNew).inOrder()
        Unit
    }

    @Test
    fun `while the thread's live post is read, the card says it checks and nothing goes`() = with(rule) {
        show(state(SpiralDraftCardState.Verdict.Sendable, preview, SpiralDraftCardState.LivePost.Checking))
        mainClock.advanceTimeBy(300)
        onNode(hasText(text(SpiralStrings.screen_room_interactive_draft_checking)) and hasClickAction()).assertIsNotEnabled()
        onAllNodes(hasText(text(SpiralStrings.screen_room_interactive_post_publish_new)), useUnmergedTree = true).assertCountEquals(0)
        onAllNodes(hasText(text(CommonStrings.action_send)), useUnmergedTree = true).assertCountEquals(0)
        Unit
    }

    @Test
    fun `the first read never says Send, and a quick one shows no spinner`() = with(rule) {
        mainClock.autoAdvance = false
        show(state(SpiralDraftCardState.Verdict.Sendable, preview, SpiralDraftCardState.LivePost.Checking))
        mainClock.advanceTimeBy(100)
        onAllNodes(hasText(text(CommonStrings.action_send)), useUnmergedTree = true).assertCountEquals(0)
        onNode(hasText(text(SpiralStrings.screen_room_interactive_draft_checking)) and hasClickAction()).assertIsNotEnabled()
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo), useUnmergedTree = true).assertCountEquals(0)
        Unit
    }

    @Test
    fun `a re-read keeps the card's buttons where they were, off, at the same height`() = with(rule) {
        var rechecking by mutableStateOf(false)
        var height = 0
        rule.setContent {
            CompositionLocalProvider(LocalSpiralPostTimeline provides FakeSpiralPostTimeline(SpiralPostCover())) {
                SpiralDraftView(
                    content,
                    state(SpiralDraftCardState.Verdict.Sendable, preview, SpiralDraftCardState.LivePost.Updatable, isRechecking = rechecking),
                    onContentLayoutChange = { height = it.contentHeight },
                )
            }
        }
        waitForIdle()
        val settled = height
        rechecking = true
        mainClock.advanceTimeBy(300)
        onNode(hasText(text(SpiralStrings.screen_room_interactive_post_update)) and hasClickAction()).assertIsNotEnabled()
        onNode(hasText(text(SpiralStrings.screen_room_interactive_post_publish_new)) and hasClickAction()).assertIsNotEnabled()
        onAllNodes(hasText(text(CommonStrings.action_send)), useUnmergedTree = true).assertCountEquals(0)
        assertThat(height).isEqualTo(settled)
        Unit
    }

    @Test
    fun `a retry keeps couldn't check, its retry and publish as new, off, and never flashes Send`() = with(rule) {
        mainClock.autoAdvance = false
        show(state(SpiralDraftCardState.Verdict.Sendable, preview, SpiralDraftCardState.LivePost.Unchecked, isRechecking = true))
        mainClock.advanceTimeBy(100)
        onAllNodes(hasText(text(CommonStrings.action_send)), useUnmergedTree = true).assertCountEquals(0)
        onAllNodes(hasText(text(SpiralStrings.screen_room_interactive_draft_live_post_unknown)), useUnmergedTree = true).assertCountEquals(1)
        onNode(hasText(text(CommonStrings.action_retry)) and hasClickAction()).assertIsNotEnabled()
        onNode(hasText(text(SpiralStrings.screen_room_interactive_post_publish_new)) and hasClickAction()).assertIsNotEnabled()
        Unit
    }

    @Test
    fun `a thread with a live post offers Update, and publish as new beside it`() = with(rule) {
        show(state(SpiralDraftCardState.Verdict.Sendable, preview, SpiralDraftCardState.LivePost.Updatable))
        onNode(hasText(text(SpiralStrings.screen_room_interactive_post_update)) and hasClickAction()).assertIsEnabled().performClick()
        onNode(hasText(text(SpiralStrings.screen_room_interactive_post_publish_new)) and hasClickAction()).assertIsEnabled()
        assertThat(sent).containsExactly(SpiralDraftCardEvent.Send)
        Unit
    }

    @Test
    fun `a refused draft in a thread that couldn't be read says only why it can't go, with no Retry`() = with(rule) {
        show(state(SpiralDraftCardState.Verdict.TooLarge, livePost = SpiralDraftCardState.LivePost.Unchecked))
        val tooLarge = text(SpiralStrings.screen_room_interactive_post_too_large_to_send)
        onAllNodes(hasText(tooLarge), useUnmergedTree = true).assertCountEquals(1)
        onAllNodes(hasText(text(SpiralStrings.screen_room_interactive_draft_live_post_unknown)), useUnmergedTree = true).assertCountEquals(0)
        onAllNodes(hasText(text(CommonStrings.action_retry)), useUnmergedTree = true).assertCountEquals(0)
        onNode(hasText(text(CommonStrings.action_send)) and hasClickAction())
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, tooLarge))
        Unit
    }

    @Test
    fun `a draft for a newer app still goes, its face saying why it doesn't play here`() = with(rule) {
        show(state(SpiralDraftCardState.Verdict.Sendable, preview), shown = SpiralPostCover(needsNewerApp = true))
        onAllNodes(hasText(text(SpiralStrings.spiral_app_needs_update)), useUnmergedTree = true).assertCountEquals(1)
        onNode(hasText(text(CommonStrings.action_send)) and hasClickAction()).assertIsEnabled()
        Unit
    }
}
