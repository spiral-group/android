/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.messages.impl.timeline.TimelineView
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.aTimelineRoomInfo
import io.element.android.features.messages.impl.timeline.aTimelineState
import io.element.android.features.messages.impl.timeline.di.LocalTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.di.aFakeTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.features.messages.impl.timeline.protection.aTimelineProtectionState
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.ui.messages.reply.InReplyToDetails
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test

/**
 * A post or a draft fills its bubble edge to edge, as on iOS (`TimelineItemBubbledStylerView.bubbleInsets`: zero), with no frame of the bubble's
 * colour round it; under a quote it keeps the quote's inset of 8. The bubble's own strip with the time is under it, so only its top and sides
 * are the bubble's.
 */
@OptIn(ExperimentalTestApi::class)
class SpiralPostBubbleFitTest : RobolectricTest() {
    @Test
    fun `an own post fills its bubble's top and sides`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(aTimelineItemEvent(isMine = true, content = aPost()))
        val (bubble, card) = bounds()
        assertThat(card.top).isEqualTo(bubble.top)
        assertThat(card.left).isEqualTo(bubble.left)
        assertThat(card.right).isEqualTo(bubble.right)
    }

    @Test
    fun `a peer's post fills its bubble's top and sides`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(aTimelineItemEvent(isMine = false, content = aPost()))
        val (bubble, card) = bounds()
        assertThat(card.top).isEqualTo(bubble.top)
        assertThat(card.left).isEqualTo(bubble.left)
        assertThat(card.right).isEqualTo(bubble.right)
    }

    @Test
    fun `an own draft fills its bubble's top and sides`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(aTimelineItemEvent(isMine = true, content = SpiralDraftContent(title = TITLE, version = 2, plainBody = TITLE)))
        val (bubble, card) = bounds()
        assertThat(card.top).isEqualTo(bubble.top)
        assertThat(card.left).isEqualTo(bubble.left)
        assertThat(card.right).isEqualTo(bubble.right)
    }

    @Test
    fun `a post under a quote keeps the quote's inset of 8 at its sides`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(aTimelineItemEvent(isMine = false, content = aPost(), inReplyTo = aQuote()))
        val (bubble, card) = bounds()
        assertThat(card.left - bubble.left).isEqualTo(8.dp)
        assertThat(bubble.right - card.right).isEqualTo(8.dp)
        assertThat(card.top).isGreaterThan(bubble.top)
    }

    @Test
    fun `a post's shape is its bubble's, square inside it, the bubble's clip rounds it`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(aTimelineItemEvent(isMine = true, content = aPost()))
        assertThat(cardNode().config[SemanticsProperties.Shape]).isEqualTo(RectangleShape)
    }

    @Test
    fun `a post under a quote takes a thumbnail's round`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(aTimelineItemEvent(isMine = false, content = aPost(), inReplyTo = aQuote()))
        assertThat(cardNode().config[SemanticsProperties.Shape]).isEqualTo(RoundedCornerShape(SpiralRadius.thumbnail))
    }

    @Test
    fun `a group post keeps a text's 2 dp under its sender's name`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(aTimelineItemEvent(isMine = false, senderDisplayName = SENDER, content = aPost()), isDm = false)
        val name = onNode(hasText(SENDER), useUnmergedTree = true).getBoundsInRoot()
        val card = with(density) { cardNode().boundsInRoot.top.toDp() }
        assertThat(card - name.bottom).isEqualTo(2.dp)
    }

    // The card: placed (a quote's column composes its content twice, and places the second), and not the row's own node, which taps
    private fun AndroidComposeUiTest<ComponentActivity>.cardNode(): SemanticsNode =
        onAllNodes(hasContentDescription(TITLE, substring = true), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .single { it.layoutInfo.isPlaced && SemanticsActions.OnClick !in it.config }

    private fun AndroidComposeUiTest<ComponentActivity>.bounds(): Pair<DpRect, DpRect> {
        val bubble = onNodeWithTag(TestTags.messageBubble.value, useUnmergedTree = true).getBoundsInRoot()
        val card = cardNode().boundsInRoot
        return bubble to with(density) { DpRect(card.left.toDp(), card.top.toDp(), card.right.toDp(), card.bottom.toDp()) }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setRow(event: TimelineItem.Event, isDm: Boolean = true) {
        val state = aTimelineState(timelineItems = persistentListOf(event), timelineRoomInfo = aTimelineRoomInfo(isDm = isDm))
        setSafeContent(clearAndroidUiDispatcher = true) {
            CompositionLocalProvider(LocalTimelineItemPresenterFactories provides aFakeTimelineItemPresenterFactories()) {
                TimelineView(
                    state = state,
                    timelineProtectionState = aTimelineProtectionState(),
                    onUserDataClick = {},
                    onLinkClick = {},
                    onContentClick = {},
                    onGalleryItemClick = { _, _ -> },
                    onMessageLongClick = {},
                    onSwipeToReply = {},
                    onReactionClick = { _, _ -> },
                    onReactionLongClick = { _, _ -> },
                    onMoreReactionsClick = {},
                    onReadReceiptClick = {},
                    onJoinCallClick = {},
                )
            }
        }
    }

    private fun aPost(): TimelineItemEventContent = SpiralPostContent(
        title = TITLE,
        appId = "tpl-poll",
        displayAspect = 4.0 / 3,
        runtime = "1",
        isRuntimeSupported = true,
        plainBody = TITLE,
        eventId = null,
        senderId = UserId("@alice:server.org"),
    )

    private fun aQuote() = InReplyToDetails.Ready(
        eventId = EventId("\$quoted"),
        senderId = UserId("@alice:server.org"),
        eventContent = MessageContent(
            body = "Kayaks included",
            inReplyTo = null,
            isEdited = false,
            threadInfo = null,
            type = TextMessageType("Kayaks included", null),
        ),
        textContent = "Kayaks included",
        senderProfile = ProfileDetails.Unavailable,
    )

    private companion object {
        const val TITLE = "Where shall we eat on Friday?"
        const val SENDER = "Alice Post"
    }
}
