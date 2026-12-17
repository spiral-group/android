/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.content

import android.text.util.Linkify
import dev.zacsweers.metro.Inject
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallSummaryContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallTileContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralGeneratingContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralNoticeContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralToolRowContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralWelcomeContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextContent
import io.element.android.features.spiralpost.api.SpiralDraft
import io.element.android.libraries.agents.api.tools.RoomToolsRules
import io.element.android.libraries.androidutils.text.LinkifyHelper
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.eventformatter.api.SpiralPlainText
import io.element.android.libraries.eventformatter.api.SpiralTemplateTitles
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.core.asEventId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import io.element.android.libraries.matrix.api.timeline.item.EventThreadInfo
import io.element.android.libraries.matrix.api.timeline.item.event.CallNotifyContent
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.InteractiveDraftMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.InteractivePostMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.OtherMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.OtherState
import io.element.android.libraries.matrix.api.timeline.item.event.StateContent
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.UnknownContent
import io.element.android.libraries.spiral.timeline.CallFacts
import io.element.android.libraries.spiral.timeline.CallSummary
import io.element.android.libraries.spiral.timeline.SpiralNotice
import io.element.android.libraries.spiralrules.people.SpiralAgentId

/**
 * What an event is in Spiral's timeline when upstream would draw it otherwise (W3 § 2.1). Never suspends, does no I/O but reading
 * the event's own JSON, which only a tools event needs.
 */
@Inject
class SpiralContentFactory(
    private val sessionId: SessionId,
    private val toolsRules: RoomToolsRules,
    private val postRules: SpiralPostArtifacts,
    private val templateTitles: SpiralTemplateTitles,
) {
    /** What the event is to Spiral. */
    sealed interface Result {
        /** Upstream's row. */
        data object Upstream : Result

        /** No row at all. */
        data object Hidden : Result

        data class Row(val content: SpiralContent) : Result

        /** Upstream's text bubble, worded as Spiral's own: a live-post marker, whose digits are no phone number. */
        data class Text(val content: TimelineItemTextContent) : Result
    }

    /**
     * @param content the event's, as the SDK maps it.
     * @param eventId the event's; none for a local echo.
     * @param sender the event's sender.
     * @param senderName the sender's disambiguated name, for a tools row.
     * @param timestamp the event's, in milliseconds.
     * @param rawJson the event's JSON; null where there is none to read, as in a thread's latest reply.
     */
    fun create(
        content: EventContent,
        eventId: EventId?,
        sender: UserId,
        senderName: String,
        timestamp: Long,
        rawJson: (() -> String?)?,
    ): Result = when (content) {
        is MessageContent -> message(content, eventId, sender, timestamp, rawJson)
        is CallNotifyContent -> Result.Row(SpiralCallTileContent(content.facts(sender)))
        is StateContent -> toolsState(content, sender, senderName, rawJson)
        UnknownContent -> toolsFallback(sender, senderName, rawJson)
        else -> Result.Upstream
    }

    private fun message(content: MessageContent, eventId: EventId?, sender: UserId, timestamp: Long, rawJson: (() -> String?)?): Result = when (
        val type = content.type
    ) {
        is TextMessageType -> ownLivePostMarker(type, content, sender, rawJson)
        is OtherMessageType -> when (type.msgType) {
            // Only this server's agent makes a card or the generating row (AD66); anyone else's is its body
            SpiralNotice.MSGTYPE -> if (isLocalAgent(sender)) notice(type, sender, timestamp) else Result.Upstream
            GENERATING_MSGTYPE -> if (isLocalAgent(sender)) Result.Row(SpiralGeneratingContent(body = type.body, sinceMillis = timestamp)) else Result.Upstream
            else -> Result.Upstream
        }
        is InteractivePostMessageType -> Result.Row(
            SpiralPostContent(
                // A post sent from the catalogue is titled in the reader's language, on its card and its row alike (I7 § 2.5)
                SpiralPlainText.postTitle(type, templateTitles),
                type.appId,
                // A failure of the SDK is no shape and no runtime: the row is square, and the post doesn't play
                displayAspect = runCatchingExceptions { postRules.displayAspect(type.aspect) }.getOrDefault(1.0),
                runtime = type.runtime,
                isRuntimeSupported = runCatchingExceptions { postRules.isRuntimeSupported(type.runtime) }.getOrDefault(false),
                plainBody = type.body,
                eventId = eventId,
                senderId = sender,
                artifactSha256 = type.sha256,
                artifactSource = type.source,
                isEdited = content.isEdited,
            )
        )
        is InteractiveDraftMessageType -> if (isLocalAgent(sender)) {
            Result.Row(
                SpiralDraftContent(
                    title = type.title,
                    version = type.version,
                    plainBody = type.body,
                    // The SDK's reading has no error (`spiral_post_display_aspect` returns 1 for an aspect that says nothing usable); only a
                    // panic in it could throw, and the row then takes that same answer rather than fail to draw
                    displayAspect = runCatchingExceptions { postRules.displayAspect(type.aspect) }.getOrDefault(1.0),
                    draft = eventId?.let { draft(type, it, content.threadInfo, sender) },
                )
            )
        } else {
            Result.Upstream
        }
        else -> Result.Upstream
    }

    /** The draft as Send reads it; a draft outside a thread is its own thread's root, so its markers would start one under it. */
    private fun draft(type: InteractiveDraftMessageType, eventId: EventId, threadInfo: EventThreadInfo?, sender: UserId) = SpiralDraft(
        eventId = eventId,
        threadRoot = (threadInfo as? EventThreadInfo.ThreadResponse)?.threadRootId?.asEventId() ?: eventId,
        sender = sender,
        title = type.title,
        aspect = type.aspect,
        manifestJson = type.manifestJson,
        source = type.source,
        sha256 = type.sha256,
        targetRoomId = type.targetRoomId,
        version = type.version,
    )

    /**
     * The live-post marker this person's client wrote into a generation thread («📌 Published in «Room 2024»», I6 § 5.55), as the SDK
     * reads it from the event (only my own count): its words are Spiral's, so a room name's digits are no phone number to call. Web
     * addresses and emails stay links; iOS links no phone numbers at all. Any other text is upstream's.
     */
    private fun ownLivePostMarker(type: TextMessageType, content: MessageContent, sender: UserId, rawJson: (() -> String?)?): Result {
        if (sender != sessionId || type.formatted != null || rawJson == null) return Result.Upstream
        val isMarker = runCatchingExceptions {
            type.body.startsWith(postRules.livePostMarkerBodyPrefix()) && rawJson()?.let { postRules.livePostMarker(it, sessionId) } != null
        }.getOrDefault(false)
        if (!isMarker) return Result.Upstream
        val body = type.body.trimEnd()
        return Result.Text(
            TimelineItemTextContent(
                body = body,
                htmlDocument = null,
                formattedBody = LinkifyHelper.linkify(body, Linkify.WEB_URLS or Linkify.EMAIL_ADDRESSES),
                isEdited = content.isEdited,
            )
        )
    }

    /** A notice this build can't draw is its `body`, as a text bubble. */
    private fun notice(type: OtherMessageType, sender: UserId, timestamp: Long): Result {
        CallSummary.parse(type.data)?.let { return Result.Row(SpiralCallSummaryContent(it, plainBody = type.body)) }
        return when (val notice = SpiralNotice.parse(type.data)) {
            null -> Result.Upstream
            is SpiralNotice.Welcome -> Result.Row(SpiralWelcomeContent(notice.ownerFirstName, notice.isPersonalAssistant, sender, plainBody = type.body))
            else -> Result.Row(SpiralNoticeContent(notice, plainBody = type.body, sentAt = timestamp))
        }
    }

    private fun toolsState(content: StateContent, sender: UserId, senderName: String, rawJson: (() -> String?)?): Result {
        val state = content.content as? OtherState.Custom ?: return Result.Upstream
        if (state.eventType != RoomToolsRules.STATE_TYPE) return Result.Hidden
        val row = toolsRules.stateRow(rawJson?.invoke(), sender.value, content.stateKey, sessionId.value)
        return row?.let { Result.Row(SpiralToolRowContent(it, senderName, isState = true)) } ?: Result.Hidden
    }

    /** The message that stands in for the tools state is the only unknown event with a row; the rest have none (W3 § 2.1). */
    private fun toolsFallback(sender: UserId, senderName: String, rawJson: (() -> String?)?): Result {
        if (rawJson == null) return Result.Upstream
        val row = toolsRules.fallbackRow(rawJson(), sender.value, sessionId.value)
        return row?.let { Result.Row(SpiralToolRowContent(it, senderName, isState = false)) } ?: Result.Hidden
    }

    private fun isLocalAgent(sender: UserId) = SpiralAgentId.isLocalAgent(sender.value, sessionId.value)

    private fun CallNotifyContent.facts(sender: UserId) = CallFacts(
        sender = sender.value,
        notificationType = notificationType,
        isVoice = callIntent == CallIntent.AUDIO,
        declinedBy = declinedBy.map { it.value },
        activeMembers = activeMembers.map { it.value },
        isJoined = isJoined,
        answeredBy = outcome?.answeredBy.orEmpty().map { it.value },
        answeredTs = outcome?.answeredTimestamp,
        firstJoinedTs = outcome?.firstJoinedTimestamp,
        ownJoined = outcome?.ownUserJoined ?: false,
        endedTs = outcome?.endedTimestamp,
    )

    private companion object {
        const val GENERATING_MSGTYPE = "com.spiral.app.generating"
    }
}
