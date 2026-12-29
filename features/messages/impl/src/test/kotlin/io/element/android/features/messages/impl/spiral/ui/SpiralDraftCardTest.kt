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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.messages.impl.spiral.drafts.SpiralDraftCardEvent
import io.element.android.features.messages.impl.spiral.drafts.SpiralDraftCardState
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.spiralpost.api.LocalSpiralPostTimeline
import io.element.android.features.spiralpost.api.SpiralPostCode
import io.element.android.features.spiralpost.api.SpiralPostCover
import io.element.android.features.spiralpost.api.SpiralPostFailure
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A draft's card (I6 § 2.5): its preview mounts in the thread's timeline, its hold is the row's menu, and its line sits under the bubble. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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

        val retried = mutableListOf<SpiralPostRef>()

        override fun retry(post: SpiralPostRef) {
            retried += post
        }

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

    private val ranOut = SpiralPostCover(failure = SpiralPostFailure.FailedToStart)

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
    fun `a draft whose file is gone says it can't be opened, under the bubble, and offers nothing to retry`() = with(rule) {
        val timeline = show(state(SpiralDraftCardState.Verdict.FileGone))
        assertThat(timeline.mounted).isEmpty()
        onAllNodes(hasText(text(SpiralStrings.screen_room_interactive_draft_file_gone)), useUnmergedTree = true).assertCountEquals(1)
        onAllNodes(hasText(text(CommonStrings.action_retry)) and hasClickAction()).assertCountEquals(0)
        onNode(hasText(text(CommonStrings.action_send)) and hasClickAction()).assertIsNotEnabled()
        Unit
    }

    @Test
    fun `a draft whose file couldn't be read says try again, and Retry reads it again`() = with(rule) {
        val timeline = show(state(SpiralDraftCardState.Verdict.Unavailable))
        assertThat(timeline.mounted).isEmpty()
        onAllNodes(hasText(text(SpiralStrings.screen_post_try_again_later))).assertCountEquals(1)
        onNode(hasText(text(CommonStrings.action_retry)) and hasClickAction()).performClick()
        assertThat(sent).containsExactly(SpiralDraftCardEvent.RetryRead)
        onNode(hasText(text(CommonStrings.action_send)) and hasClickAction()).assertIsNotEnabled()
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

    @Test
    fun `a draft whose preview's starts ran out says it couldn't start, and Retry starts it once a tap`() = with(rule) {
        val timeline = show(state(SpiralDraftCardState.Verdict.Sendable, preview), shown = ranOut)
        val failed = text(SpiralStrings.screen_post_failed_to_start)
        // Once, in the face: the layouts it measured and didn't show are silent (the merged tree is what TalkBack reads)
        onAllNodes(hasText(failed)).assertCountEquals(1)
        onNode(hasText(text(CommonStrings.action_retry)) and hasClickAction()).performClick()
        assertThat(timeline.retried).containsExactly(preview)
        // Send is the draft's, untouched
        onNode(hasText(text(CommonStrings.action_send)) and hasClickAction()).assertIsEnabled()
        Unit
    }

    @Test
    fun `TalkBack hears the failure in the face's label, and Retry is the face's own action`() = with(rule) {
        val timeline = show(state(SpiralDraftCardState.Verdict.Sendable, preview), shown = ranOut)
        val failed = text(SpiralStrings.screen_post_failed_to_start)
        val label = text(SpiralStrings.a11y_spiral_app_post, "Poll, ${text(SpiralStrings.screen_room_interactive_draft_version, 2)}, $failed")
        val face = onNode(hasContentDescription(label))
        // Its words once each: the layouts it measured and didn't show say nothing
        val words = face.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        assertThat(words.count { it == failed }).isEqualTo(1)
        assertThat(words.count { it == "Poll" }).isEqualTo(1)
        val retry = face.fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty().single()
        assertThat(retry.label).isEqualTo(text(CommonStrings.action_retry))
        runOnIdle { retry.action() }
        assertThat(timeline.retried).containsExactly(preview)
        // The visible button is no stop of its own
        onNode(hasText(text(CommonStrings.action_retry)) and hasClickAction()).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
        Unit
    }

    @Test
    fun `while Retry's start runs, the face says nothing of the failures before it`() = with(rule) {
        show(state(SpiralDraftCardState.Verdict.Sendable, preview), shown = ranOut.copy(isLoading = true))
        onAllNodes(hasText(text(SpiralStrings.screen_post_failed_to_start)), useUnmergedTree = true).assertCountEquals(0)
        onAllNodes(hasText(text(CommonStrings.action_retry)), useUnmergedTree = true).assertCountEquals(0)
        Unit
    }

    @Test
    fun `a draft for a newer app, or one that won't be opened, never offers Retry`() = with(rule) {
        show(state(SpiralDraftCardState.Verdict.Sendable, preview), shown = ranOut.copy(needsNewerApp = true))
        onAllNodes(hasText(text(SpiralStrings.screen_post_failed_to_start)), useUnmergedTree = true).assertCountEquals(0)
        onAllNodes(hasText(text(CommonStrings.action_retry)), useUnmergedTree = true).assertCountEquals(0)
        Unit
    }

    @Test
    fun `a draft still checked or refused has no preview to retry`() = with(rule) {
        var verdict by mutableStateOf(SpiralDraftCardState.Verdict.Checking)
        val timeline = FakeSpiralPostTimeline(ranOut)
        rule.setContent {
            CompositionLocalProvider(LocalSpiralPostTimeline provides timeline) {
                SpiralDraftView(content, state(verdict), onContentLayoutChange = {})
            }
        }
        listOf(SpiralDraftCardState.Verdict.Checking, SpiralDraftCardState.Verdict.BadDigest, SpiralDraftCardState.Verdict.Failed).forEach {
            verdict = it
            waitForIdle()
            assertThat(timeline.mounted).isEmpty()
            onAllNodes(hasText(text(SpiralStrings.screen_post_failed_to_start)), useUnmergedTree = true).assertCountEquals(0)
            // The draft's own buttons only: no Retry of the preview's
            onAllNodes(hasText(text(CommonStrings.action_retry)), useUnmergedTree = true).assertCountEquals(0)
        }
    }

    @Test
    fun `the row never grows for Retry, and Retry stays inside the face, whole, at any text size and shape`() = rowNeverGrows()

    @Test
    @Config(qualifiers = "uk")
    fun `in Ukrainian too, Retry stays inside the face and whole, the tall draft included`() = rowNeverGrows()

    @Test
    @Config(qualifiers = "uk")
    fun `a tall draft too narrow for the word Retry still shows its title, the line and Retry's glyph`() = with(rule) {
        rule.setContent {
            CompositionLocalProvider(LocalSpiralPostTimeline provides FakeSpiralPostTimeline(ranOut)) {
                SpiralDraftView(content.copy(displayAspect = 1.0 / 2), state(SpiralDraftCardState.Verdict.Sendable, preview), onContentLayoutChange = {})
            }
        }
        fun drawn(words: String) = onAllNodes(hasText(words), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .count { node -> generateSequence(node) { it.parent }.all { it.layoutInfo.isPlaced } }
        assertWithMessage("the title").that(drawn("Poll")).isEqualTo(1)
        assertWithMessage("the line").that(drawn(text(SpiralStrings.screen_post_failed_to_start))).isEqualTo(1)
        onNode(hasTestTag(DRAFT_RETRY_TAG)).assertExists()
        Unit
    }

    /** Every shape a draft has, at every text size: the face's height doesn't change for Retry, Retry is inside it and no word of it is cut. */
    private fun rowNeverGrows() = with(rule) {
        var cover by mutableStateOf(SpiralPostCover())
        var scale by mutableFloatStateOf(1f)
        var aspect by mutableStateOf(4.0 / 3)
        var height = 0
        rule.setContent {
            CompositionLocalProvider(
                LocalSpiralPostTimeline provides FakeSpiralPostTimeline(cover),
                LocalDensity provides Density(LocalDensity.current.density, fontScale = scale),
            ) {
                SpiralDraftView(
                    content.copy(displayAspect = aspect),
                    state(SpiralDraftCardState.Verdict.Sendable, preview),
                    onContentLayoutChange = { height = it.contentHeight },
                )
            }
        }
        listOf(4.0 / 3, 16.0 / 9, 4.0, 1.0 / 2).forEach { shape ->
            listOf(1f, 1.3f, 2f).forEach { fontScale ->
                val case = "$shape at $fontScale"
                aspect = shape
                scale = fontScale
                cover = SpiralPostCover()
                waitForIdle()
                val settled = height
                cover = ranOut
                waitForIdle()
                assertWithMessage(case).that(height).isEqualTo(settled)
                val face = onNode(hasContentDescription(text(SpiralStrings.screen_post_failed_to_start), substring = true)).getBoundsInRoot()
                val retry = onNode(hasTestTag(DRAFT_RETRY_TAG)).getBoundsInRoot()
                assertWithMessage("Retry inside the face, $case").that(
                    retry.top >= face.top && retry.bottom <= face.bottom && retry.left >= face.left && retry.right <= face.right
                ).isTrue()
                // No word drawn in the face is cut: not Retry's, not the line's, not the title's (the layouts it only measured aren't drawn)
                onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .filter { node -> generateSequence(node) { it.parent }.all { it.layoutInfo.isPlaced } }
                    .forEach { node ->
                        val layouts = mutableListOf<TextLayoutResult>()
                        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                        layouts.forEach { layout ->
                            assertWithMessage("«${layout.layoutInput.text}» whole, $case").that(layout.hasVisualOverflow).isFalse()
                        }
                    }
            }
        }
    }
}
