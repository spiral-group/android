/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui.preview

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.messages.impl.spiral.calltile.SpiralCallTileState
import io.element.android.features.messages.impl.spiral.drafts.SpiralDraftCardState
import io.element.android.features.messages.impl.spiral.notice.SpiralNoticeState
import io.element.android.features.messages.impl.spiral.posts.SpiralPostCardState
import io.element.android.features.messages.impl.spiral.ui.SpiralCallSummaryView
import io.element.android.features.messages.impl.spiral.ui.SpiralCallTileView
import io.element.android.features.messages.impl.spiral.ui.SpiralChatBackground
import io.element.android.features.messages.impl.spiral.ui.SpiralDraftCodeSheet
import io.element.android.features.messages.impl.spiral.ui.SpiralDraftLine
import io.element.android.features.messages.impl.spiral.ui.SpiralDraftView
import io.element.android.features.messages.impl.spiral.ui.SpiralGeneratingRow
import io.element.android.features.messages.impl.spiral.ui.SpiralNoticeCard
import io.element.android.features.messages.impl.spiral.ui.SpiralNoticeRow
import io.element.android.features.messages.impl.spiral.ui.SpiralPostView
import io.element.android.features.messages.impl.spiral.ui.SpiralToolRowView
import io.element.android.features.messages.impl.spiral.ui.SpiralWelcomeView
import io.element.android.features.messages.impl.spiral.welcome.SpiralWelcomeExtras
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.aTimelineRoomInfo
import io.element.android.features.messages.impl.timeline.components.MessageEventBubble
import io.element.android.features.messages.impl.timeline.di.LocalTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.di.TimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.di.TimelineItemPresenterFactory
import io.element.android.features.messages.impl.timeline.model.TimelineItemGroupPosition
import io.element.android.features.messages.impl.timeline.model.bubble.BubbleState
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallSummaryContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallTileContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralGeneratingContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralNoticeContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralToolRowContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralWelcomeContent
import io.element.android.features.spiralpost.api.LocalSpiralPostTimeline
import io.element.android.features.spiralpost.api.SpiralPostCode
import io.element.android.features.spiralpost.api.SpiralPostCover
import io.element.android.features.spiralpost.api.SpiralPostFailure
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolsRow
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.timeline.item.event.CallNotifyContent
import io.element.android.libraries.spiral.timeline.CallSummary
import io.element.android.libraries.spiral.timeline.SpiralNotice
import io.element.android.libraries.spiralrules.posts.SpiralPostFallback
import java.time.Instant
import java.time.ZoneOffset
import io.element.android.libraries.agents.api.tools.ToolsRowLine as Line

private val ME = UserId("@anna:spiral.md")

private val notices = listOf(
    SpiralNotice.ReferralJoined("@olena:spiral.md", "Olena Kovalenko-Shevchenko with a very long name that will not fit"),
    SpiralNotice.PhraseChanged("Pixel 9"),
    SpiralNotice.ReplyFailed,
    SpiralNotice.ActionDoneReplyFailed,
    SpiralNotice.ReplyWithheld,
    SpiralNotice.AiBudgetReached(Instant.parse("2026-12-01T09:00:00Z")),
    SpiralNotice.AiCategoryPaused(SpiralNotice.AiCategory.RoomTools, pauseUntil = null),
    SpiralNotice.MessagePassedToOwner("Anna", "Hi! Anna's assistant here."),
    SpiralNotice.IntroSuggestion("@agent-taras:spiral.md", "Taras runs a bakery two streets away.\n\nHe is looking for a designer.", "Hi Taras!"),
    SpiralNotice.SummaryMovedToDm("!room:spiral.md"),
    SpiralNotice.RecordingMovedToDm("!room:spiral.md"),
    SpiralNotice.RelayedToOwner("Can we move the call to Friday?", "@olena:spiral.md", "!room:spiral.md"),
    SpiralNotice.RelayedToOwner("I asked for the slides.", ME.value, "!room:spiral.md"),
    SpiralNotice.AiConsentNeeded("Nova"),
)

/** What happened to the account, its ways in and its number: a column of their own, as the timeline's column grew taller than the checks' window. */
private val accountNotices = listOf(SpiralNotice.AppleLinked, SpiralNotice.GoogleLinked, SpiralNotice.PhoneNumberMoved)

@PreviewsDayNight
@Composable
internal fun SpiralNoticeRowPreview() = ElementPreview {
    // The cards that read more read nothing here: the consent card offers the way, the relayed note's room isn't known
    val factories = remember {
        TimelineItemPresenterFactories(
            mapOf(SpiralNoticeContent::class to TimelineItemPresenterFactory<SpiralNoticeContent, SpiralNoticeState> { Presenter { aNoticeState() } })
        )
    }
    CompositionLocalProvider(LocalTimelineItemPresenterFactories provides factories) {
        Column {
            notices.forEach { notice ->
                SpiralNoticeRow(
                    event = aTimelineItemEvent(senderId = UserId("@assistant-anna:spiral.md"), senderDisplayName = "Nova"),
                    content = SpiralNoticeContent(notice, plainBody = null),
                    ownUserId = ME,
                    onOpenProfile = {},
                    zone = ZoneOffset.UTC,
                )
            }
        }
    }
}

/** What the consent card and the relayed note read: not allowed, allowed, a room's name and the person's, neither known. */
private val readNotices = listOf(
    SpiralNotice.AiConsentNeeded("Nova") to aNoticeState(readerAi = SpiralNoticeState.ReaderAi.NotAllowed),
    SpiralNotice.AiConsentNeeded("Nova") to aNoticeState(readerAi = SpiralNoticeState.ReaderAi.Allowed),
    SpiralNotice.RelayedToOwner("Can we move the call to Friday?", "@olena:spiral.md", "!team:spiral.md") to
        aNoticeState(roomName = "Team", personName = "Olena Koval"),
    SpiralNotice.RelayedToOwner("Can we move the call to Friday?", "@olena:spiral.md", "!dm:spiral.md") to aNoticeState(),
)

private fun aNoticeState(readerAi: SpiralNoticeState.ReaderAi = SpiralNoticeState.ReaderAi.NotAllowed, roomName: String? = null, personName: String? = null) =
    SpiralNoticeState(readerAi = readerAi, relayedRoomName = roomName, relayedPersonName = personName, isPlaceholderAllowed = false, eventSink = {})

@PreviewsDayNight
@Composable
internal fun SpiralNoticeCardPreview() = ElementPreview {
    Column {
        readNotices.forEach { (notice, state) ->
            SpiralNoticeCard(
                event = aTimelineItemEvent(senderId = UserId("@assistant-anna:spiral.md"), senderDisplayName = "Nova"),
                content = SpiralNoticeContent(notice, plainBody = null),
                state = state,
                ownUserId = ME,
                onOpenProfile = {},
                zone = ZoneOffset.UTC,
            )
        }
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralLinkedAccountNoticeRowPreview() = ElementPreview {
    Column {
        accountNotices.forEach { notice ->
            SpiralNoticeRow(
                event = aTimelineItemEvent(senderId = UserId("@assistant-anna:spiral.md"), senderDisplayName = "Nova"),
                content = SpiralNoticeContent(notice, plainBody = null),
                ownUserId = ME,
                onOpenProfile = {},
                zone = ZoneOffset.UTC,
            )
        }
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralWelcomeViewPreview() = ElementPreview {
    // Starters, Allow AI, and after the first message (or while the consent is read): nothing under the hello
    SpiralChatBackground {
        Column {
            listOf(SpiralWelcomeExtras.Starters, SpiralWelcomeExtras.AllowAi, SpiralWelcomeExtras.None).forEach { extras ->
                SpiralWelcomeView(
                    event = aTimelineItemEvent(senderId = UserId("@assistant-anna:spiral.md")),
                    content = SpiralWelcomeContent(
                        ownerFirstName = "Anna",
                        isPersonalAssistant = true,
                        senderId = UserId("@assistant-anna:spiral.md"),
                        plainBody = null,
                        awaitsOwner = extras != SpiralWelcomeExtras.None,
                    ),
                    extras = extras,
                    onEvent = {},
                )
            }
        }
    }
}

private val summaries = listOf(
    CallSummary("We agreed on the launch.", title = "Call with Olena", null, emptyList(), null, emptyList()),
    CallSummary(
        text = "The team went through the plan for the launch week, the press list and who answers the support inbox. ".repeat(4),
        title = "Launch call",
        decisionsTitle = "Decisions",
        decisions = listOf("Launch on Tuesday", "Olena writes the post", "No paid ads in the first week", "Support in two shifts"),
        actionItemsTitle = "Action items",
        actionItems = listOf("Anna: book the room", "Taras: the price list"),
    ),
    CallSummary("Short call, nothing decided.", title = null, null, emptyList(), null, emptyList()),
)

@PreviewsDayNight
@Composable
internal fun SpiralCallSummaryViewPreview() = ElementPreview {
    Column {
        summaries.forEachIndexed { index, summary ->
            MessageEventBubble(
                state = BubbleState(groupPosition = TimelineItemGroupPosition.None, isMine = false, timelineRoomInfo = aTimelineRoomInfo(isDm = true)),
                interactionSource = remember { MutableInteractionSource() },
                onClick = {},
                onLongClick = {},
            ) {
                SpiralCallSummaryView(SpiralCallSummaryContent(summary, plainBody = summary.text), itemKey = "s$index", onContentLayoutChange = {})
            }
        }
    }
}

private val toolRows = listOf(
    ToolsRow(listOf(Line.TurnedOn(isByYou = true, tool = ToolLabel(RoomToolKind.CallRecording))), isByYou = true),
    ToolsRow(
        listOf(
            Line.TurnedOff(isByYou = false, tool = ToolLabel(RoomToolKind.Translate, language = "uk")),
            Line.TurnedOffBySystem(tool = ToolLabel(RoomToolKind.CallSummary)),
        ),
        isByYou = false,
    ),
    ToolsRow(listOf(Line.LanguageChanged(isByYou = false, from = "uk", to = "en")), isByYou = false),
    ToolsRow(
        listOf(Line.Snapshot(listOf(ToolLabel(RoomToolKind.CallRecording), ToolLabel(RoomToolKind.Simplify)))),
        isByYou = false
    ),
    ToolsRow(listOf(Line.Snapshot(emptyList())), isByYou = false),
    ToolsRow(listOf(Line.Updated), isByYou = false),
)

@PreviewsDayNight
@Composable
internal fun SpiralToolRowViewPreview() = ElementPreview {
    Column {
        toolRows.forEach { SpiralToolRowView(SpiralToolRowContent(it, agentName = "Nova", isState = true)) }
    }
}

private val olena = UserId("@olena:spiral.md")

private fun aTile(
    outcome: SpiralCall.Outcome,
    direction: SpiralCall.Direction = SpiralCall.Direction.Incoming,
    kind: SpiralCall.Kind = SpiralCall.Kind.Voice,
    isDm: Boolean = true,
    members: List<UserId> = emptyList(),
    isMissed: Boolean = outcome == SpiralCall.Outcome.Missed,
    ringsUntilMillis: Long? = null,
) = Triple(
    SpiralCallTileContent(
        notify = CallNotifyContent(
            callIntent = if (kind == SpiralCall.Kind.Voice) CallIntent.AUDIO else CallIntent.VIDEO,
            declinedBy = emptyList(),
            activeMembers = members,
            isJoined = ME in members,
            callStartTsMillis = null,
        ),
        sender = if (direction == SpiralCall.Direction.Outgoing) ME else olena,
        ringTsMillis = 0,
        sendFailed = false,
    ),
    SpiralCallTileState(
        call = SpiralCall(outcome, kind, direction, isMissed, ringsUntilMillis),
        isDm = isDm,
        isOwnRing = direction == SpiralCall.Direction.Outgoing,
    ),
    ME in members,
)

private fun running(isGroup: Boolean = false, isCallerAlone: Boolean = false, startedMillis: Long? = null, canJoin: Boolean = true) =
    SpiralCall.Outcome.Running(startedMillis, isGroup, isCallerAlone, isOwnInCall = false, canJoin = canJoin)

/** Every answer of Rust's a tile draws (1.0.5), and one it has none for. */
private val tiles = listOf(
    aTile(running(isCallerAlone = true, canJoin = false), SpiralCall.Direction.Outgoing, members = listOf(ME)),
    aTile(running(isCallerAlone = true), members = listOf(olena)),
    aTile(running(isGroup = true, startedMillis = 1_000), isDm = false, members = listOf(olena, UserId("@taras:spiral.md"), ME, olena)),
    aTile(running(startedMillis = 1_000), SpiralCall.Direction.Outgoing, SpiralCall.Kind.Video, members = listOf(ME, olena)),
    aTile(SpiralCall.Outcome.Missed),
    aTile(SpiralCall.Outcome.Cancelled, SpiralCall.Direction.Outgoing),
    aTile(SpiralCall.Outcome.Declined(isByMe = false), SpiralCall.Direction.Outgoing),
    aTile(SpiralCall.Outcome.Declined(isByMe = true)),
    aTile(SpiralCall.Outcome.Answered(lengthSecs = 89), kind = SpiralCall.Kind.Video),
    aTile(SpiralCall.Outcome.Answered(lengthSecs = 1458), SpiralCall.Direction.Outgoing),
    aTile(SpiralCall.Outcome.Group(lengthSecs = 3600, isOwnJoined = false), isDm = false),
    aTile(SpiralCall.Outcome.GroupDeclined(isByMe = true), isDm = false),
    aTile(SpiralCall.Outcome.Ended, isDm = false),
)

@PreviewsDayNight
@Composable
internal fun SpiralCallTileViewPreview() = ElementPreview {
    Column {
        tiles.forEach { (content, state, isInCallHere) ->
            SpiralCallTileView(
                event = aTimelineItemEvent(senderId = content.sender, senderDisplayName = "Olena"),
                content = content,
                state = state,
                isInCallHere = isInCallHere,
                onCall = {},
            )
        }
        // A call Rust has no answer for
        val (content, _, _) = tiles.last()
        SpiralCallTileView(
            event = aTimelineItemEvent(senderId = content.sender, senderDisplayName = "Olena"),
            content = content,
            state = SpiralCallTileState(call = null, isDm = true, isOwnRing = false),
            isInCallHere = false,
            onCall = {},
        )
    }
}

/** The ended calls whose line carries a length, joined by the language's separator (the preview above is cut before them). */
@PreviewsDayNight
@Composable
internal fun SpiralCallTileLengthsPreview() = ElementPreview {
    Column {
        listOf(
            aTile(SpiralCall.Outcome.Answered(lengthSecs = 89), kind = SpiralCall.Kind.Video),
            aTile(SpiralCall.Outcome.Answered(lengthSecs = 1458), SpiralCall.Direction.Outgoing),
            aTile(SpiralCall.Outcome.Group(lengthSecs = 3600, isOwnJoined = false), isDm = false),
        ).forEach { (content, state, isInCallHere) ->
            SpiralCallTileView(
                event = aTimelineItemEvent(senderId = content.sender, senderDisplayName = "Olena"),
                content = content,
                state = state,
                isInCallHere = isInCallHere,
                onCall = {},
            )
        }
    }
}

/** Someone's ring before the room has the call, the same call once I missed it, a group's that others talked in and one nobody joined. */
@PreviewsDayNight
@Composable
internal fun SpiralCallTileMissedPreview() = ElementPreview {
    Column {
        listOf(
            aTile(SpiralCall.Outcome.Ringing, ringsUntilMillis = 30_000),
            aTile(SpiralCall.Outcome.Missed),
            aTile(SpiralCall.Outcome.Group(lengthSecs = 725, isOwnJoined = false), isDm = false, isMissed = true),
            aTile(SpiralCall.Outcome.Ended, isDm = false, isMissed = true),
        ).forEach { (content, state, isInCallHere) ->
            SpiralCallTileView(
                event = aTimelineItemEvent(senderId = content.sender, senderDisplayName = "Olena"),
                content = content,
                state = state,
                isInCallHere = isInCallHere,
                onCall = {},
            )
        }
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralPostViewPreview() = ElementPreview {
    Column {
        val inThreeHours = System.currentTimeMillis() + 3 * 60 * 60 * 1000L + 30_000
        listOf(
            4.0 / 3 to SpiralPostCardState.NotRead,
            1.0 / 2 to
                SpiralPostCardState(
                    "Pizza 3 · Sushi 2",
                    inThreeHours,
                    writerName = null,
                    verdict = SpiralPostCardState.Verdict.Ready,
                    fallback = null,
                    waitsForRoom = false
                ),
        ).forEach { (aspect, state) -> SpiralPostView(aPostContent(aspect), state = state, onContentLayoutChange = {}) }
    }
}

/** The widest posts, whose card has no height for a column. */
@PreviewsDayNight
@Composable
internal fun SpiralWidePostViewPreview() = ElementPreview {
    Column {
        val inThreeHours = System.currentTimeMillis() + 3 * 60 * 60 * 1000L + 30_000
        listOf(
            4.0 / 1 to SpiralPostCardState.NotRead,
            4.0 / 1 to
                SpiralPostCardState(
                    "Bob voted Sushi",
                    null,
                    writerName = "Bob",
                    verdict = SpiralPostCardState.Verdict.Partial,
                    fallback = null,
                    waitsForRoom = false
                ),
            3.0 / 1 to
                SpiralPostCardState(
                    "Pizza 3 · Sushi 2",
                    inThreeHours,
                    writerName = null,
                    verdict = SpiralPostCardState.Verdict.Ready,
                    fallback = null,
                    waitsForRoom = false
                ),
        ).forEach { (aspect, state) -> SpiralPostView(aPostContent(aspect), state = state, onContentLayoutChange = {}) }
    }
}

/** The fallback card (W9 § 9): a phone that can't play posts, an old WebView with its update, a post for a newer runtime. */
@PreviewsDayNight
@Composable
internal fun SpiralPostFallbackCardPreview() = ElementPreview {
    Column {
        val inThreeHours = System.currentTimeMillis() + 3 * 60 * 60 * 1000L + 30_000
        listOf(
            4.0 / 3 to SpiralPostCardState.NotRead.copy(fallback = SpiralPostFallback.PhoneCannotPlay),
            4.0 / 3 to SpiralPostCardState.NotRead.copy(fallback = SpiralPostFallback.NeedsWebViewUpdate("com.google.android.webview")),
            1.0 / 1 to SpiralPostCardState(
                line = "Pizza 3 · Sushi 2",
                countdownToMs = inThreeHours,
                writerName = "Bob",
                verdict = SpiralPostCardState.Verdict.Ready,
                fallback = SpiralPostFallback.NeedsNewerApp,
                waitsForRoom = false,
            ),
        ).forEach { (aspect, state) -> SpiralPostView(aPostContent(aspect), state = state, onContentLayoutChange = {}) }
    }
}

/**
 * A post that came in the clear (rings-and-clear-posts-1.0.5 § B3): its card saying it wasn't opened once the room is encrypted, and the
 * card as it looks while loading until the room's encryption is known.
 */
@PreviewsDayNight
@Composable
internal fun SpiralPostNotOpenedCardPreview() = ElementPreview {
    Column {
        listOf(
            4.0 / 3 to SpiralPostCardState.NotRead.copy(fallback = SpiralPostFallback.SentInClear),
            4.0 / 3 to SpiralPostCardState.NotRead.copy(waitsForRoom = true),
        ).forEach { (aspect, state) -> SpiralPostView(aPostContent(aspect), state = state, onContentLayoutChange = {}) }
    }
}

/** The fallback card with a long body, as a person may write it, in a column and in a row. */
@PreviewsDayNight
@Composable
internal fun SpiralPostFallbackCardLongTextPreview() = ElementPreview {
    Column {
        val title = "Where shall we eat on Friday after the long planning meeting, and who is bringing the dessert this time?"
        val state = SpiralPostCardState.NotRead.copy(fallback = SpiralPostFallback.NeedsWebViewUpdate("com.google.android.webview"))
        listOf(16.0 / 9, 4.0 / 1).forEach { SpiralPostView(aPostContent(it, title = title), state = state, onContentLayoutChange = {}) }
    }
}

/** The fallback card in the widest posts, whose card has no height for a column. */
@PreviewsDayNight
@Composable
internal fun SpiralWidePostFallbackCardPreview() = ElementPreview {
    Column {
        listOf(
            4.0 / 1 to SpiralPostCardState.NotRead.copy(fallback = SpiralPostFallback.PhoneCannotPlay),
            4.0 / 1 to SpiralPostCardState.NotRead.copy(fallback = SpiralPostFallback.NeedsWebViewUpdate("com.google.android.webview")),
            3.0 / 1 to SpiralPostCardState.NotRead.copy(fallback = SpiralPostFallback.NeedsNewerApp),
        ).forEach { (aspect, state) -> SpiralPostView(aPostContent(aspect), state = state, onContentLayoutChange = {}) }
    }
}

private fun aPostContent(aspect: Double, title: String = "Where shall we eat on Friday?") = SpiralPostContent(
    title = title,
    appId = "tpl-poll",
    displayAspect = aspect,
    runtime = "1.2",
    isRuntimeSupported = true,
    plainBody = "",
    eventId = null,
    senderId = UserId("@alice:server.org"),
)

@PreviewsDayNight
@Composable
internal fun SpiralGeneratingRowPreview() = ElementPreview {
    Column {
        SpiralGeneratingRow(aTimelineItemEvent(), SpiralGeneratingContent(body = "Making a poll for Friday", sinceMillis = System.currentTimeMillis()))
        SpiralGeneratingRow(aTimelineItemEvent(), SpiralGeneratingContent(body = "Making a poll for Friday", sinceMillis = 0))
    }
}

/**
 * A draft's states: sendable, a live post to update, being sent, a thread whose live post couldn't be checked, the first read running, a
 * read again over a live post and over couldn't check, and each reason it can't go (I6 § 2.5), last a draft that came in the clear.
 */
internal class SpiralDraftCardStatePreviewParam : PreviewParameterProvider<SpiralDraftCardState> {
    override val values = sequenceOf(
        aDraftState(SpiralDraftCardState.Verdict.Sendable),
        aDraftState(SpiralDraftCardState.Verdict.Sendable, SpiralDraftCardState.LivePost.Updatable),
        aDraftState(SpiralDraftCardState.Verdict.Sendable, isPublishing = true),
        aDraftState(SpiralDraftCardState.Verdict.Sendable, SpiralDraftCardState.LivePost.Unchecked),
        aDraftState(SpiralDraftCardState.Verdict.BadDigest, SpiralDraftCardState.LivePost.Updatable),
        aDraftState(SpiralDraftCardState.Verdict.TooLarge, SpiralDraftCardState.LivePost.Unchecked),
        aDraftState(SpiralDraftCardState.Verdict.Checking),
        aDraftState(SpiralDraftCardState.Verdict.Sendable, SpiralDraftCardState.LivePost.Checking),
        aDraftState(SpiralDraftCardState.Verdict.Sendable, SpiralDraftCardState.LivePost.Updatable, isRechecking = true),
        aDraftState(SpiralDraftCardState.Verdict.Sendable, SpiralDraftCardState.LivePost.Unchecked, isRechecking = true),
        aDraftState(SpiralDraftCardState.Verdict.SentInClear, SpiralDraftCardState.LivePost.None),
    )
}

/** A draft and the line under its bubble, one state a picture. */
@PreviewsDayNight
@Composable
internal fun SpiralDraftViewPreview(@PreviewParameter(SpiralDraftCardStatePreviewParam::class) state: SpiralDraftCardState) = ElementPreview {
    val content = SpiralDraftContent(title = "Team lunch poll", version = 3, plainBody = "", displayAspect = 4.0 / 3)
    Column {
        SpiralDraftView(content, state, onContentLayoutChange = {})
        SpiralDraftLine(content, state)
    }
}

/**
 * A draft whose code is a file (1.0.5 large posts, iOS `InteractiveDraftRoomTimelineView`), one state a picture: its file being read (the
 * spinner at the card's size, nothing goes), read and ready, its file gone from the server, and its file not read now with Retry.
 */
internal class SpiralDraftCardStateOfFilePreviewParam : PreviewParameterProvider<SpiralDraftCardState> {
    override val values = sequenceOf(
        aDraftState(SpiralDraftCardState.Verdict.Checking),
        aDraftState(SpiralDraftCardState.Verdict.Sendable),
        aDraftState(SpiralDraftCardState.Verdict.FileGone),
        aDraftState(SpiralDraftCardState.Verdict.Unavailable),
    )
}

/** A file draft and the line under its bubble, one state a picture. */
@PreviewsDayNight
@Composable
internal fun SpiralDraftFileViewPreview(@PreviewParameter(SpiralDraftCardStateOfFilePreviewParam::class) state: SpiralDraftCardState) = ElementPreview {
    val content = SpiralDraftContent(title = "Team lunch poll", version = 3, plainBody = "", displayAspect = 4.0 / 3)
    Column {
        SpiralDraftView(content, state, onContentLayoutChange = {})
        SpiralDraftLine(content, state)
    }
}

private fun aDraftState(
    verdict: SpiralDraftCardState.Verdict,
    livePost: SpiralDraftCardState.LivePost = SpiralDraftCardState.LivePost.None,
    isPublishing: Boolean = false,
    isRechecking: Boolean = false,
) = SpiralDraftCardState(
    verdict = verdict,
    livePost = livePost,
    isPublishing = isPublishing,
    isRechecking = isRechecking,
    preview = null,
    eventSink = {},
)

@PreviewsDayNight
@Composable
internal fun SpiralDraftCodeSheetPreview() = ElementPreview {
    SpiralDraftCodeSheet(
        title = "Team lunch poll",
        code = """
            export default function App() {
              return <Poll options={["Pizza", "Sushi"]} />
            }
        """.trimIndent(),
        onDismiss = {},
    )
}

/**
 * A draft whose preview's starts ran out (1.0.5, iOS «a draft whose preview couldn't start»), one state a picture: its face as it starts;
 * «Couldn't start this post» with Retry; the same while Retry's start runs (the line goes, the spinner shows); a draft for a newer app,
 * which never offers Retry; and the failure in a wide (16:9), the widest (4:1) and a tall (1:2) draft: the face never grows.
 */
internal class SpiralDraftStartCasePreviewParam : PreviewParameterProvider<SpiralDraftStartCase> {
    override val values = sequenceOf(
        SpiralDraftStartCase(SpiralPostCover(), 4.0 / 3),
        SpiralDraftStartCase(ranOut, 4.0 / 3),
        SpiralDraftStartCase(ranOut.copy(isLoading = true), 4.0 / 3),
        SpiralDraftStartCase(ranOut.copy(needsNewerApp = true), 4.0 / 3),
        SpiralDraftStartCase(ranOut, 16.0 / 9),
        SpiralDraftStartCase(ranOut, 4.0 / 1),
        SpiralDraftStartCase(ranOut, 1.0 / 2),
    )
}

/** A draft's preview in [cover]'s state, in a draft of [aspect]. */
internal data class SpiralDraftStartCase(val cover: SpiralPostCover, val aspect: Double)

@PreviewsDayNight
@Composable
internal fun SpiralDraftStartFailedPreview(@PreviewParameter(SpiralDraftStartCasePreviewParam::class) case: SpiralDraftStartCase) = ElementPreview {
    DraftIn(case.cover, aspect = case.aspect)
}

private val ranOut = SpiralPostCover(failure = SpiralPostFailure.FailedToStart)

@Composable
private fun DraftIn(cover: SpiralPostCover, aspect: Double) {
    val content = SpiralDraftContent(title = "Team lunch poll", version = 3, plainBody = "", displayAspect = aspect)
    val state = SpiralDraftCardState(
        verdict = SpiralDraftCardState.Verdict.Sendable,
        livePost = SpiralDraftCardState.LivePost.None,
        isPublishing = false,
        isRechecking = false,
        preview = aPreviewRef,
        eventSink = {},
    )
    CompositionLocalProvider(LocalSpiralPostTimeline provides PreviewTimeline(cover)) {
        Column {
            SpiralDraftView(content, state, onContentLayoutChange = {})
            SpiralDraftLine(content, state)
        }
    }
}

// The fake timeline draws only the cover: what code the ref names doesn't matter here
private val aPreviewRef = SpiralPostRef(
    eventId = EventId("\$draft"),
    sha256 = "0".repeat(64),
    code = SpiralPostCode.Remote(MediaSource("mxc://server.org/draft")),
    runtime = "1.3",
    senderId = UserId("@assistant-alice:server.org"),
    title = "Team lunch poll",
)
