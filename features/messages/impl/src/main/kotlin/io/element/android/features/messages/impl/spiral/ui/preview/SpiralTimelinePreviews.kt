/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui.preview

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withAnnotation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.element.android.features.messages.impl.spiral.ui.LocalSpiralReadProgress
import io.element.android.features.messages.impl.spiral.ui.SpiralChatBackground
import io.element.android.features.messages.impl.spiral.ui.SpiralReadProgress
import io.element.android.features.messages.impl.timeline.LocalTimelineEventRendererConfig
import io.element.android.features.messages.impl.timeline.aTimelineItemDaySeparator
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.aTimelineItemReactions
import io.element.android.features.messages.impl.timeline.aTimelineRoomInfo
import io.element.android.features.messages.impl.timeline.components.TimelineItemRow
import io.element.android.features.messages.impl.timeline.components.event.aGalleryItem
import io.element.android.features.messages.impl.timeline.components.event.aTimelineItemGalleryContent
import io.element.android.features.messages.impl.timeline.di.LocalTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.di.aFakeTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.TimelineItemGroupPosition
import io.element.android.features.messages.impl.timeline.model.TimelineItemSelectionData
import io.element.android.features.messages.impl.timeline.model.TimelineItemThreadInfo
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallSummaryContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRedactedContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemAudioContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemFileContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemImageContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemPollContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemStateEventContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemTextContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemVoiceContent
import io.element.android.features.messages.impl.timeline.protection.aTimelineProtectionState
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.htmlrenderer.api.DocumentNode
import io.element.android.libraries.htmlrenderer.api.HtmlMessageParser
import io.element.android.libraries.htmlrenderer.api.MentionNodeContent
import io.element.android.libraries.htmlrenderer.api.ParagraphNode
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.EmbeddedEventInfo
import io.element.android.libraries.matrix.api.timeline.item.ThreadSummary
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.MessageShield
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.api.user.DisplayedStatus
import io.element.android.libraries.matrix.api.user.UserStatus
import io.element.android.libraries.matrix.ui.components.A_BLUR_HASH
import io.element.android.libraries.matrix.ui.messages.reply.InReplyToDetails
import io.element.android.libraries.spiral.timeline.CallSummary
import io.element.android.libraries.spiral.timeline.ReadProgressState
import io.element.android.libraries.spiral.timeline.Reader
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf

/** A timeline's rows as the room draws them, on its background: the look of W3 §§ 4–6 in one picture per case. */
@Composable
private fun SpiralTimelineSample(rows: ImmutableList<TimelineItem>, isDm: Boolean = false) = ElementPreview {
    val progress = SpiralReadProgress(
        state = ReadProgressState(
            readersByEvent = mapOf(READ.value to listOf(Reader("@helena:spiral.md", 0))),
            readOwnMessages = setOf(SENT_EARLIER.value, READ.value),
        ),
        isShown = true,
        seenBy = { persistentListOf() },
    )
    CompositionLocalProvider(LocalSpiralReadProgress provides rememberUpdatedState(progress)) {
        SpiralChatBackground(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.Top) {
                rows.forEach { row ->
                    TimelineItemRow(
                        timelineItem = row,
                        timelineMode = Timeline.Mode.Live,
                        timelineRoomInfo = aTimelineRoomInfo(isDm = isDm, pinnedEventIds = persistentListOf(PINNED)),
                        isLastOutgoingMessage = false,
                        timelineProtectionState = aTimelineProtectionState(),
                        focusedEventId = null,
                        displayThreadSummaries = true,
                        selectionData = TimelineItemSelectionData(),
                        onUserDataClick = {},
                        onLinkClick = {},
                        onLinkLongClick = {},
                        onContentClick = {},
                        onGalleryItemClick = { _, _ -> },
                        onLongClick = {},
                        inReplyToClick = {},
                        onReactionClick = { _, _ -> },
                        onReactionLongClick = { _, _ -> },
                        onMoreReactionsClick = {},
                        onReadReceiptClick = {},
                        onJoinCallClick = {},
                        onSwipeToReply = {},
                        eventSink = {},
                    )
                }
            }
        }
    }
}

@Preview(name = "Day", heightDp = 900)
@Preview(name = "Night", heightDp = 900, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SpiralTimelineGroupPreview() = SpiralTimelineSample(
    persistentListOf(
        aTimelineItemDaySeparator(),
        aRow(HELENA, "Morning all! Who's in for the offsite on Friday?", TimelineItemGroupPosition.First),
        aRow(HELENA, "We need a headcount by tonight.", TimelineItemGroupPosition.Last),
        aRow(JACOB, "Count me in 🙋", TimelineItemGroupPosition.None),
        aRow(MARCUS, "Can we go somewhere with a garden this time?", TimelineItemGroupPosition.First),
        aRow(MARCUS, "Last year's room had no windows.", TimelineItemGroupPosition.Last),
        aRow(ME, "Kew has a greenhouse you can book", TimelineItemGroupPosition.First, eventId = SENT_EARLIER),
        aRow(ME, "Booked it", TimelineItemGroupPosition.Middle, eventId = READ),
        aRow(ME, "See you on Friday at ten, by the main gate. It's a long walk from the station, so give yourself time.", TimelineItemGroupPosition.Middle),
        aRow(ME, "Ok", TimelineItemGroupPosition.Last, sendState = LocalEventSendState.Sending.Event),
        aRow(ME, "Sending the packing list now", TimelineItemGroupPosition.None, sendState = LocalEventSendState.Failed.Unknown("", isRecoverable = false)),
    )
)

/** A mention in one's own bubble, in another's, and of the reader: each name reads on its pill (the staging walk, 2026-12-24). */
@Preview(name = "Day", heightDp = 400)
@Preview(name = "Night", heightDp = 400, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SpiralTimelineMentionsPreview() = CompositionLocalProvider(
    LocalTimelineEventRendererConfig provides LocalTimelineEventRendererConfig.current.copy(isComposeRendererEnabled = true, currentUserId = UserId(ME.first)),
) {
    SpiralTimelineSample(
        persistentListOf(
            aRow(ME, content = aMention(HELENA, "ask Helena if Friday works"), position = TimelineItemGroupPosition.None),
            aRow(HELENA, content = aMention(JACOB, "does Friday work for you?"), position = TimelineItemGroupPosition.First),
            aRow(HELENA, content = aMention(ME, "it does"), position = TimelineItemGroupPosition.Last),
        )
    )
}

/** A link in one's own bubble, where it has the text's ink and is underlined, and in another's: found by the app, under words, struck out. */
@Preview(name = "Day", heightDp = 400)
@Preview(name = "Night", heightDp = 400, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SpiralTimelineLinksPreview() = CompositionLocalProvider(
    LocalTimelineEventRendererConfig provides LocalTimelineEventRendererConfig.current.copy(isComposeRendererEnabled = true),
) {
    SpiralTimelineSample(
        persistentListOf(
            aRow(ME, content = aLink(), position = TimelineItemGroupPosition.None),
            aRow(HELENA, content = aLink(), position = TimelineItemGroupPosition.None),
        )
    )
}

private fun aLink() = aTimelineItemTextContent(body = "The plan is on example.org, the map is here, not on old.example.org").copy(
    messageTree = DocumentNode(
        persistentListOf(
            ParagraphNode(
                text = buildAnnotatedString {
                    append("The plan is on example.org, the map is ")
                    withAnnotation(HtmlMessageParser.LINK_ANNOTATION_TAG, "https://example.org/map") { append("here") }
                    append(", not on ")
                    withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append("old.example.org") }
                },
                inlineContent = persistentMapOf(),
            )
        )
    )
)

private fun aMention(person: Pair<String, String>, words: String) = aTimelineItemTextContent(body = "${person.second} $words").copy(
    messageTree = DocumentNode(
        persistentListOf(
            ParagraphNode(
                text = buildAnnotatedString {
                    appendInlineContent("mention_0", person.first)
                    append(" $words")
                },
                inlineContent = persistentMapOf(
                    "mention_0" to MentionNodeContent.User(
                        displayText = "@${person.second}",
                        userId = UserId(person.first),
                        permalinkUrl = "https://matrix.to/#/${person.first}",
                    )
                ),
            )
        )
    )
)

@Preview(name = "Day", heightDp = 1100)
@Preview(name = "Night", heightDp = 1100, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SpiralTimelineDetailsPreview() = SpiralTimelineSample(
    persistentListOf(
        aRow(
            HELENA,
            content = aTimelineItemImageContent(aspectRatio = 1.5f).copy(caption = "The cabin 🏡", width = 900, height = 600),
            position = TimelineItemGroupPosition.None,
        ),
        aRow(JACOB, "Looks amazing. Is there a lake?", TimelineItemGroupPosition.None, shield = MessageShield.UnverifiedIdentity(true)),
        aRow(
            HELENA,
            "Two minutes' walk. Kayaks included!",
            TimelineItemGroupPosition.None,
            reactions = true,
            shield = MessageShield.AuthenticityNotGuaranteed(false)
        ),
        aRow(MARCUS, "Who's driving?", TimelineItemGroupPosition.None, thread = true),
        aRow(ME, "I can take four", TimelineItemGroupPosition.First, quote = true, eventId = PINNED),
        aRow(ME, content = TimelineItemRedactedContent, position = TimelineItemGroupPosition.Last),
        aRow(HELENA, content = aTimelineItemStateEventContent(body = "Priya Shah joined the room"), position = TimelineItemGroupPosition.None),
    )
)

@Preview(name = "Day", heightDp = 1150)
@Preview(name = "Night", heightDp = 1150, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SpiralTimelineAlbumsPreview() = SpiralTimelineSample(
    persistentListOf(
        aRow(
            HELENA,
            content = anAlbum(listOf(1920 to 1280, 1080 to 1440, 1200 to 1200, 1920 to 1080, 900 to 1200, 1200 to 800, 800 to 800)),
            position = TimelineItemGroupPosition.None
        ),
        aRow(
            ME,
            content = anAlbum(listOf(1920 to 1280, 1080 to 1440, 1200 to 1200), caption = "The view from the top"),
            position = TimelineItemGroupPosition.First
        ),
        aRow(ME, content = aTimelineItemImageContent(aspectRatio = 0.75f).copy(width = 750, height = 1000), position = TimelineItemGroupPosition.Last),
        aRow(JACOB, content = aTimelineItemImageContent(aspectRatio = null).copy(width = null, height = null), position = TimelineItemGroupPosition.None),
    )
)

private fun anAlbum(sizes: List<Pair<Int, Int>>, caption: String? = null) = aTimelineItemGalleryContent(
    caption = caption,
    items = sizes.map { (width, height) -> aGalleryItem(width = width, height = height).copy(blurhash = A_BLUR_HASH) },
)

@Preview(name = "Day", heightDp = 1000)
@Preview(name = "Night", heightDp = 1000, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SpiralTimelineOwnContentPreview() = CompositionLocalProvider(LocalTimelineItemPresenterFactories provides aFakeTimelineItemPresenterFactories()) {
    SpiralTimelineSample(
        persistentListOf(
            aRow(ME, content = aTimelineItemFileContent(), position = TimelineItemGroupPosition.First),
            aRow(ME, content = aTimelineItemAudioContent(), position = TimelineItemGroupPosition.Middle),
            aRow(ME, content = aTimelineItemVoiceContent(caption = null), position = TimelineItemGroupPosition.Last),
            aRow(ME, content = aTimelineItemPollContent(isMine = true), position = TimelineItemGroupPosition.None),
            aRow(HELENA, content = aTimelineItemFileContent(), position = TimelineItemGroupPosition.First),
            aRow(HELENA, content = aTimelineItemVoiceContent(caption = null), position = TimelineItemGroupPosition.Last),
        )
    )
}

// A draft's card is a live post's size: tall enough for the call summary under it at twice the text
@Preview(name = "Day", heightDp = 1300)
@Preview(name = "Night", heightDp = 1300, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SpiralTimelinePostsPreview() = CompositionLocalProvider(LocalTimelineItemPresenterFactories provides aFakeTimelineItemPresenterFactories()) {
    SpiralTimelineSample(
        persistentListOf(
            aRow(
                HELENA,
                content = SpiralPostContent(
                    title = "Where do we eat on Friday?",
                    appId = "tpl-poll",
                    displayAspect = 4.0 / 3,
                    runtime = "1.2",
                    isRuntimeSupported = true,
                    plainBody = "Poll",
                    eventId = null,
                    senderId = UserId("@alice:server.org"),
                ),
                position = TimelineItemGroupPosition.None
            ),
            // An own post on the blue: drawn in the theme's colours, as its page is
            aRow(
                ME,
                content = SpiralPostContent(
                    title = "Who brings what?",
                    appId = "tpl-poll",
                    displayAspect = 16.0 / 9,
                    runtime = "1.2",
                    isRuntimeSupported = true,
                    plainBody = "Poll",
                    eventId = null,
                    senderId = UserId("@me:spiral.md"),
                ),
                position = TimelineItemGroupPosition.None
            ),
            aRow(ME, content = SpiralDraftContent(title = "Packing list", version = 2, plainBody = "Packing list"), position = TimelineItemGroupPosition.None),
            aRow(
                HELENA,
                content = SpiralCallSummaryContent(
                    CallSummary(
                        "We agreed on Friday at ten.",
                        title = null,
                        decisionsTitle = null,
                        decisions = listOf("Meet at the main gate"),
                        actionItemsTitle = null,
                        actionItems = emptyList()
                    ),
                    plainBody = "We agreed on Friday at ten.",
                ),
                position = TimelineItemGroupPosition.None,
            ),
        )
    )
}

/** Posts in a direct chat, as iOS draws them: the card fills its bubble, the time in a strip under it; under a quote, 8 in. */
@Preview(name = "Day", heightDp = 1300)
@Preview(name = "Night", heightDp = 1300, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SpiralTimelinePostsDmPreview() = CompositionLocalProvider(LocalTimelineItemPresenterFactories provides aFakeTimelineItemPresenterFactories()) {
    SpiralTimelineSample(
        persistentListOf(
            // The day, as the chat shows it: the sample's heading, as a room's title is the screen's
            aTimelineItemDaySeparator(),
            aRow(HELENA, content = aDmPost("Tic-tac-toe", aspect = 1.0), position = TimelineItemGroupPosition.None),
            aRow(ME, content = aDmPost("Bird game", aspect = 4.0 / 3), position = TimelineItemGroupPosition.None),
            aRow(ME, content = aDmPost("Who brings what?", aspect = 16.0 / 9), position = TimelineItemGroupPosition.None, quote = true),
        ),
        isDm = true,
    )
}

private fun aDmPost(title: String, aspect: Double) = SpiralPostContent(
    title = title,
    appId = "tpl-game",
    displayAspect = aspect,
    runtime = "1.2",
    isRuntimeSupported = true,
    plainBody = title,
    eventId = null,
    senderId = UserId("@alice:server.org"),
)

@Preview(name = "Day", heightDp = 500)
@Preview(name = "Night", heightDp = 500, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SpiralTimelineDmPreview() = SpiralTimelineSample(
    isDm = true,
    rows = persistentListOf(
        aRow(HELENA, "Are you still up for Friday?", TimelineItemGroupPosition.First),
        aRow(HELENA, "I found the tickets", TimelineItemGroupPosition.Last),
        aRow(ME, "Yes! Send them over", TimelineItemGroupPosition.None, eventId = READ),
    ),
)

/** Others' statuses after their names in a group (1.0.4): the emoji at the name's size, a long name gives way first. */
@Preview(name = "Day", heightDp = 400)
@Preview(name = "Night", heightDp = 400, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SpiralTimelineUserStatusPreview() = SpiralTimelineSample(
    persistentListOf(
        aRow(HELENA, "Back on Monday", TimelineItemGroupPosition.None, status = DisplayedStatus.UserSet(UserStatus(emoji = "🌴", text = "Away"))),
        aRow(
            "@alexandra:spiral.md" to "Alexandra Konstantinopolskaya-Whitfield",
            "In the meeting till three",
            TimelineItemGroupPosition.None,
            status = DisplayedStatus.UserSet(UserStatus(emoji = "💬", text = "In a meeting")),
        ),
        aRow(ME, "See you then", TimelineItemGroupPosition.None),
    )
)

/** A critical encryption mark on the own bubble: the solid red on a white disc; an incoming one beside it, as it was. */
@Preview(name = "Day", heightDp = 320)
@Preview(name = "Night", heightDp = 320, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SpiralTimelineCriticalMarkPreview() = SpiralTimelineSample(
    persistentListOf(
        aRow(JACOB, "Did it reach you?", TimelineItemGroupPosition.None, shield = MessageShield.UnverifiedIdentity(true)),
        aRow(ME, "Sent from my new phone", TimelineItemGroupPosition.None, shield = MessageShield.UnknownDevice(true)),
        aRow(ME, "And from the old one", TimelineItemGroupPosition.None, shield = MessageShield.AuthenticityNotGuaranteed(false)),
    )
)

/**
 * «Not translated» (docs/DESIGNS/skipped-translation-marker.md § 5): one quiet line under a message an agent's translation skipped, in a
 * group, with reactions and under my own; none where a translation answers.
 */
@Preview(name = "Day", heightDp = 900)
@Preview(name = "Night", heightDp = 900, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SpiralTimelineNotTranslatedPreview() = SpiralTimelineSample(
    persistentListOf(
        aRow(HELENA, "¿Quién viene el viernes?", TimelineItemGroupPosition.First, notTranslated = true),
        aRow(HELENA, "Necesito saberlo hoy.", TimelineItemGroupPosition.Last, reactions = true, notTranslated = true),
        aRow(TRANSLATOR, "Who's coming on Friday?", TimelineItemGroupPosition.None),
        aRow(JACOB, "Count me in", TimelineItemGroupPosition.None),
        aRow(ME, "Je serai là à dix heures", TimelineItemGroupPosition.None, notTranslated = true),
    )
)

/**
 * An assistant's reply that says it is AI (docs/DESIGNS/ai-notice-line-1.0.5.png): a long and a short one, one under a quote, one the
 * server didn't mark, and one written the other way.
 */
@Preview(name = "Day", heightDp = 900)
@Preview(name = "Night", heightDp = 900, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SpiralTimelineAiNoticePreview() = SpiralTimelineSample(
    persistentListOf(
        aRow(ME, "How do I congratulate a colleague?", TimelineItemGroupPosition.None),
        aNoticedRow("Congratulations on the new role! You earned it, and I'm glad your work was noticed. Shall I make it warmer?"),
        aRow(ME, "Yes, a little", TimelineItemGroupPosition.None),
        aRow(ASSISTANT, "So happy for you! Good luck in the new place.", TimelineItemGroupPosition.None),
        aRow(HELENA, "Who has the tickets?", TimelineItemGroupPosition.None),
        aNoticedRow("Helena does", quote = true),
        aNoticedRow("כן"),
    )
)

private fun aNoticedRow(body: String, quote: Boolean = false) =
    aRow(ASSISTANT, position = TimelineItemGroupPosition.None, content = aTimelineItemTextContent(body = body).copy(hasAiNotice = true), quote = quote)

private val ME = "@me:spiral.md" to "Me"
private val ASSISTANT = "@assistant-olena:spiral.md" to "Olena · assistant"
private val TRANSLATOR = "@assistant-translator:spiral.md" to "Translator"
private val HELENA = "@helena:spiral.md" to "Helena Ortiz"
private val JACOB = "@jacob:spiral.md" to "Jacob"
private val MARCUS = "@marcus:spiral.md" to "Marcus Lee"
private val SENT_EARLIER = EventId("\$sent")
private val READ = EventId("\$read")
private val PINNED = EventId("\$pinned")

private fun aRow(
    sender: Pair<String, String>,
    body: String = "",
    position: TimelineItemGroupPosition,
    content: TimelineItemEventContent = aTimelineItemTextContent(body = body),
    eventId: EventId = EventId("\$" + body.hashCode() + sender.first),
    sendState: LocalEventSendState? = null,
    reactions: Boolean = false,
    thread: Boolean = false,
    quote: Boolean = false,
    shield: MessageShield? = null,
    status: DisplayedStatus? = null,
    notTranslated: Boolean = false,
): TimelineItem.Event {
    val isMine = sender == ME
    val event = aTimelineItemEvent(
        eventId = eventId,
        isMine = isMine,
        canBeRepliedTo = true,
        senderId = UserId(sender.first),
        senderDisplayName = sender.second,
        content = content,
        groupPosition = position,
        sendState = sendState,
        timelineItemReactions = if (reactions) aTimelineItemReactions(count = 2, isHighlighted = true) else aTimelineItemReactions(count = 0),
        inReplyTo = if (quote) aQuote() else null,
        threadInfo = if (thread) aThread() else null,
        messageShield = shield,
    )
    return event.copy(
        senderAvatar = AvatarData(sender.first, sender.second, size = AvatarSize.TimelineSender),
        senderProfile = ProfileDetails.Ready(
            displayName = sender.second,
            displayNameAmbiguous = false,
            avatarUrl = null,
            displayedStatus = status,
        ),
        sentTime = "9:3${position.ordinal()}",
        notTranslated = notTranslated,
    )
}

private fun TimelineItemGroupPosition.ordinal() = when (this) {
    TimelineItemGroupPosition.First -> 1
    TimelineItemGroupPosition.Middle -> 2
    TimelineItemGroupPosition.Last -> 3
    TimelineItemGroupPosition.None -> 4
}

private fun aQuote() = InReplyToDetails.Ready(
    eventId = EventId("\$quoted"),
    senderId = UserId(HELENA.first),
    eventContent = MessageContent(
        body = "Two minutes' walk. Kayaks included!",
        inReplyTo = null,
        isEdited = false,
        threadInfo = null,
        type = TextMessageType("Two minutes' walk. Kayaks included!", null)
    ),
    textContent = "Two minutes' walk. Kayaks included!",
    senderProfile = ProfileDetails.Ready(displayName = HELENA.second, displayNameAmbiguous = false, avatarUrl = null, displayedStatus = null),
)

private fun aThread() = TimelineItemThreadInfo.ThreadRoot(
    latestEventText = "I can take the car",
    summary = ThreadSummary(
        latestEvent = AsyncData.Success(
            EmbeddedEventInfo(
                eventOrTransactionId = EventOrTransactionId.Event(EventId("\$latest")),
                content = MessageContent(
                    body = "I can take the car",
                    inReplyTo = null,
                    isEdited = false,
                    threadInfo = null,
                    type = TextMessageType("I can take the car", null)
                ),
                senderId = UserId("@priya:spiral.md"),
                senderProfile = ProfileDetails.Ready(displayName = "Priya Shah", avatarUrl = null, displayNameAmbiguous = false, displayedStatus = null),
                timestamp = 0L,
            )
        ),
        numberOfReplies = 3L,
    ),
)
