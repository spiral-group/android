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
import io.element.android.features.messages.impl.spiral.drafts.SpiralDraftCardState
import io.element.android.features.messages.impl.spiral.notice.SpiralNoticeState
import io.element.android.features.messages.impl.spiral.posts.SpiralPostCardState
import io.element.android.features.messages.impl.spiral.ui.SpiralCallSummaryView
import io.element.android.features.messages.impl.spiral.ui.SpiralCallTileRow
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
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolsRow
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiral.timeline.CallFacts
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

/** The ways in added to the account: a column of their own, as the timeline's column grew taller than the checks' window. */
private val linkedAccountNotices = listOf(SpiralNotice.AppleLinked, SpiralNotice.GoogleLinked)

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

/** What the consent card and the relayed note read: not allowed, allowed, a room's name, a room not known. */
private val readNotices = listOf(
    SpiralNotice.AiConsentNeeded("Nova") to aNoticeState(readerAi = SpiralNoticeState.ReaderAi.NotAllowed),
    SpiralNotice.AiConsentNeeded("Nova") to aNoticeState(readerAi = SpiralNoticeState.ReaderAi.Allowed),
    SpiralNotice.RelayedToOwner("Can we move the call to Friday?", "@olena:spiral.md", "!team:spiral.md") to aNoticeState(roomName = "Team"),
    SpiralNotice.RelayedToOwner("Can we move the call to Friday?", "@olena:spiral.md", "!dm:spiral.md") to aNoticeState(),
)

private fun aNoticeState(readerAi: SpiralNoticeState.ReaderAi = SpiralNoticeState.ReaderAi.NotAllowed, roomName: String? = null) =
    SpiralNoticeState(readerAi = readerAi, relayedRoomName = roomName, isPlaceholderAllowed = false, eventSink = {})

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
        linkedAccountNotices.forEach { notice ->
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

private fun aCall(
    sender: String,
    activeMembers: List<String> = emptyList(),
    declinedBy: List<String> = emptyList(),
    answeredTs: Long? = null,
    firstJoinedTs: Long? = null,
    endedTs: Long? = 20_000,
    isVoice: Boolean = true,
    isJoined: Boolean = false,
) = CallFacts(
    sender = sender,
    notificationType = "ring",
    isVoice = isVoice,
    declinedBy = declinedBy,
    activeMembers = activeMembers,
    isJoined = isJoined,
    answeredBy = listOfNotNull(answeredTs?.let { "@olena:spiral.md" }),
    answeredTs = answeredTs,
    firstJoinedTs = firstJoinedTs,
    ownJoined = false,
    endedTs = endedTs,
)

private val calls = listOf(
    aCall(ME.value) to true,
    aCall("@olena:spiral.md") to true,
    aCall(ME.value, declinedBy = listOf("@olena:spiral.md")) to true,
    aCall("@olena:spiral.md", answeredTs = 1_000, endedTs = 141_000, isVoice = false) to true,
    aCall("@olena:spiral.md", firstJoinedTs = 1_000, endedTs = 3_601_000) to false,
    aCall("@olena:spiral.md", activeMembers = listOf("@olena:spiral.md")) to true,
    aCall("@olena:spiral.md", activeMembers = listOf("@olena:spiral.md", "@taras:spiral.md", ME.value), firstJoinedTs = 1_000) to false,
    aCall(ME.value, activeMembers = listOf(ME.value, "@olena:spiral.md"), answeredTs = 1_000, endedTs = null, isVoice = false, isJoined = true) to true,
)

@PreviewsDayNight
@Composable
internal fun SpiralCallTileRowPreview() = ElementPreview {
    Column {
        calls.forEach { (facts, isDm) ->
            SpiralCallTileRow(
                event = aTimelineItemEvent(senderId = UserId(facts.sender), senderDisplayName = "Olena"),
                content = SpiralCallTileContent(facts),
                isDm = isDm,
                ownUserId = ME,
                isInCallHere = facts.isJoined,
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
            1.0 / 2 to SpiralPostCardState("Pizza 3 · Sushi 2", inThreeHours, writerName = null, verdict = SpiralPostCardState.Verdict.Ready, fallback = null),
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
            4.0 / 1 to SpiralPostCardState("Bob voted Sushi", null, writerName = "Bob", verdict = SpiralPostCardState.Verdict.Partial, fallback = null),
            3.0 / 1 to SpiralPostCardState("Pizza 3 · Sushi 2", inThreeHours, writerName = null, verdict = SpiralPostCardState.Verdict.Ready, fallback = null),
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
            ),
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
 * read again over a live post and over couldn't check, and each reason it can't go (I6 § 2.5).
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
        code = "export default function App() {\n  return <Poll options={[\"Pizza\", \"Sushi\"]} />\n}",
        onDismiss = {},
    )
}
