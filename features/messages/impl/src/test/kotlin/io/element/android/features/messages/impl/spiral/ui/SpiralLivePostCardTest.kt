/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.spiral.posts.SpiralPostCardState
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.spiralpost.api.LocalSpiralPostTimeline
import io.element.android.features.spiralpost.api.SpiralPostCover
import io.element.android.features.spiralpost.api.SpiralPostFailure
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.features.spiralpost.api.SpiralPostTimeline
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test

/** A live post's card when it couldn't start or waits for a slot (W9 § 4.10, § 8.7; iOS lane AY): what it says, Retry, the tap. */
class SpiralLivePostCardTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val content = SpiralPostContent(
        title = "Where shall we eat on Friday?",
        appId = "tpl-poll",
        displayAspect = 4.0 / 3,
        runtime = "1.3",
        isRuntimeSupported = true,
        plainBody = "Poll",
        eventId = EventId("\$post"),
        senderId = UserId("@alice:server.org"),
        artifactSha256 = "0".repeat(64),
        artifactSource = MediaSource("mxc://server.org/post"),
    )

    private class FakeSpiralPostTimeline(private val shown: SpiralPostCover) : SpiralPostTimeline {
        val retries = mutableListOf<SpiralPostRef>()
        val taps = mutableListOf<SpiralPostRef>()

        @Composable
        override fun Post(post: SpiralPostRef, modifier: Modifier, onLongClick: (() -> Unit)?, cover: @Composable (SpiralPostCover) -> Unit) =
            Box(modifier) { cover(shown) }

        override fun tapToOpen(post: SpiralPostRef) {
            taps += post
        }

        override fun retry(post: SpiralPostRef) {
            retries += post
        }

        override fun expand(post: SpiralPostRef) = Unit

        @Composable
        override fun Viewer(over: @Composable () -> Unit) = over()

        override val isViewerOpen = MutableStateFlow(false)

        override fun setCovered(covered: Boolean) = Unit

        override fun close() = Unit
    }

    private var longClicks = 0

    private fun show(cover: SpiralPostCover, displayAspect: Double = 4.0 / 3): FakeSpiralPostTimeline {
        val timeline = FakeSpiralPostTimeline(cover)
        rule.setContent {
            CompositionLocalProvider(LocalSpiralPostTimeline provides timeline) {
                SpiralPostView(
                    content.copy(displayAspect = displayAspect),
                    SpiralPostCardState.NotRead,
                    onContentLayoutChange = {},
                    onLongClick = { longClicks++ },
                )
            }
        }
        return timeline
    }

    private fun card(words: Int) = hasContentDescription(text(words), substring = true)

    private fun text(id: Int) = rule.activity.getString(id)

    @Test
    fun `a post that couldn't start says so, not Element's error, and Retry starts it`() = with(rule) {
        val timeline = show(SpiralPostCover(failure = SpiralPostFailure.FailedToStart))
        onNode(hasContentDescription(text(SpiralStrings.screen_post_failed_to_start), substring = true)).assertExists()
        onNode(hasText(text(CommonStrings.error_unknown))).assertDoesNotExist()
        onNode(hasText(text(CommonStrings.action_retry)) and hasClickAction()).assertIsEnabled().performClick()
        assertThat(timeline.retries.map { it.eventId }).containsExactly(EventId("\$post"))
        // Retry is ours: the card itself takes no tap
        onNode(hasContentDescription(text(SpiralStrings.screen_post_failed_to_start), substring = true) and hasClickAction()).assertDoesNotExist()
        Unit
    }

    @Test
    fun `a failure a moment may cure asks to try again, and Retry is held while a try loads`() = with(rule) {
        show(SpiralPostCover(failure = SpiralPostFailure.Temporary, isLoading = true))
        onNode(hasContentDescription(text(SpiralStrings.screen_post_try_again_later), substring = true)).assertExists()
        onNode(hasText(text(CommonStrings.action_retry))).assertIsNotEnabled()
        Unit
    }

    @Test
    fun `a post waiting for a slot says tap to open, and a tap on the card asks for one`() = with(rule) {
        val timeline = show(SpiralPostCover(waitsForTap = true))
        onNode(hasContentDescription(text(SpiralStrings.screen_post_tap_to_open), substring = true) and hasClickAction()).performClick()
        assertThat(timeline.taps.map { it.eventId }).containsExactly(EventId("\$post"))
        onNode(hasText(text(CommonStrings.action_retry))).assertDoesNotExist()
        Unit
    }

    @Test
    fun `a long press on the tap to open card still reaches the bubble, and the tap says what it does`() = with(rule) {
        val timeline = show(SpiralPostCover(waitsForTap = true))
        val node = onNode(card(SpiralStrings.screen_post_tap_to_open) and hasClickAction())
        node.performTouchInput { longClick() }
        assertThat(longClicks).isEqualTo(1)
        assertThat(timeline.taps).isEmpty()
        assertThat(node.fetchSemanticsNode().config[SemanticsActions.OnClick].label).isEqualTo(text(SpiralStrings.screen_media_viewer_open))
        Unit
    }

    @Test
    fun `Retry is the card's own action for a screen reader, not a stop of its own`() = with(rule) {
        val timeline = show(SpiralPostCover(failure = SpiralPostFailure.Temporary))
        val node = onNode(card(SpiralStrings.screen_post_try_again_later)).fetchSemanticsNode()
        val retry = node.config[SemanticsActions.CustomActions].single { it.label == text(CommonStrings.action_retry) }
        retry.action()
        assertThat(timeline.retries).hasSize(1)
        onNode(hasText(text(CommonStrings.action_retry))).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
        Unit
    }

    @Test
    fun `no Retry action while a try loads`() = with(rule) {
        show(SpiralPostCover(failure = SpiralPostFailure.Temporary, isLoading = true))
        val node = onNode(card(SpiralStrings.screen_post_try_again_later)).fetchSemanticsNode()
        assertThat(node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }).doesNotContain(text(CommonStrings.action_retry))
        Unit
    }

    @Test
    fun `a runtime this build doesn't carry beats a failure, with no Retry`() = with(rule) {
        show(SpiralPostCover(failure = SpiralPostFailure.FailedToStart, needsNewerApp = true))
        onNode(card(SpiralStrings.spiral_app_needs_update)).assertExists()
        onNode(card(SpiralStrings.screen_post_failed_to_start)).assertDoesNotExist()
        onNode(hasText(text(CommonStrings.action_retry))).assertDoesNotExist()
        Unit
    }

    @Test
    fun `a wide post lays out Retry and the tap in its row`() = with(rule) {
        val failed = show(SpiralPostCover(failure = SpiralPostFailure.FailedToStart), displayAspect = 4.0)
        onNode(hasText(text(CommonStrings.action_retry)) and hasClickAction()).assertIsEnabled().performClick()
        assertThat(failed.retries).hasSize(1)
        Unit
    }

    @Test
    fun `a wide post waiting for a slot takes the tap`() = with(rule) {
        val waiting = show(SpiralPostCover(waitsForTap = true), displayAspect = 4.0)
        onNode(card(SpiralStrings.screen_post_tap_to_open) and hasClickAction()).performClick()
        assertThat(waiting.taps).hasSize(1)
        Unit
    }
}
