/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.timeline.model.event

import androidx.compose.runtime.Immutable
import io.element.android.features.spiralpost.api.SpiralDraft
import io.element.android.libraries.agents.api.tools.ToolsRow
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.item.event.CallNotifyContent
import io.element.android.libraries.spiral.timeline.CallSummary
import io.element.android.libraries.spiral.timeline.SpiralNotice

/**
 * A row that Spiral draws and upstream doesn't know (W3 § 2.1). Declared here because a sealed child has to live in the package of
 * [TimelineItemEventContent]; the factory and the rows are in `messages.impl.spiral`.
 *
 * Only values: no name, avatar, `isDm`, formatted date, lambda or parsed HTML, so that a row is equal to the one built before it from
 * the same event, and the texts are made where they are drawn.
 */
@Immutable
sealed interface SpiralContent : TimelineItemEventContent {
    /** The text to copy and forward; null when there is none to take. */
    val plainBody: String?

    /** False: no menu, no reply, no reactions, not in a group of bubbles. */
    val isMessage: Boolean
}

/**
 * One of the agent's notice cards (W3 § 10.1). Not a message. `sentAt` is the event's time, in milliseconds: a newer AI consent notice reads
 * the reader's consent once more (SpiralNoticeReads).
 */
data class SpiralNoticeContent(val notice: SpiralNotice, override val plainBody: String?, val sentAt: Long = 0) : SpiralContent {
    override val type: String = "SpiralNoticeContent"
    override val isMessage: Boolean = false
}

/**
 * The assistant's welcome (W3 § 10.5): a bubble with the owner's first name. Not a message.
 *
 * @property ownerFirstName for «Hi, Anna!».
 * @property isPersonalAssistant what the notice says; only the person's agent spaces say whether it is their own assistant.
 * @property senderId the agent that posted it.
 * @property plainBody the fallback text.
 * @property awaitsOwner stamped by the rows pass: the live timeline holds no message of the person's yet, so starters may show.
 */
data class SpiralWelcomeContent(
    val ownerFirstName: String,
    val isPersonalAssistant: Boolean,
    val senderId: UserId,
    override val plainBody: String?,
    val awaitsOwner: Boolean = false,
) : SpiralContent {
    override val type: String = "SpiralWelcomeContent"
    override val isMessage: Boolean = false
}

/** A call's summary (W3 § 10.4): what the agent said, so a message. */
data class SpiralCallSummaryContent(val summary: CallSummary, override val plainBody: String) : SpiralContent {
    override val type: String = "SpiralCallSummaryContent"
    override val isMessage: Boolean = true
}

/**
 * An interactive post's card (W3 § 12, W9 § 9): its title, then the line its actions fold to (I2). A message.
 *
 * @property title the post's title; its `body` when it names none (the SDK's default).
 * @property appId the app, `tpl-<id>` for one of the catalogue.
 * @property displayAspect the card's shape, width over height: the SDK's reading of the post's `aspect`.
 * @property runtime the runtime it was written for.
 * @property isRuntimeSupported the SDK's answer for [runtime]: one this build doesn't carry asks for the app's update (W9 § 1.1).
 * @property plainBody the fallback text.
 * @property eventId the post, whose actions are read; none for a local echo, which has none yet.
 * @property senderId the post's author, so the card can say when its line is somebody else's.
 * @property artifactSha256 the digest of the code it runs (W9 § 2).
 * @property artifactSource where that code is kept; none: the post can only show its card.
 * @property isEdited whether «Update the post» replaced it (I6 § 2.7): its time says «edited», as a message's does.
 * @property cameInClear the event reached this device without encryption (the SDK's fact); whether it runs is Rust's answer with the
 *   room's encryption (rings-and-clear-posts-1.0.5 § B1).
 */
data class SpiralPostContent(
    val title: String,
    val appId: String,
    val displayAspect: Double,
    val runtime: String,
    val isRuntimeSupported: Boolean,
    override val plainBody: String,
    val eventId: EventId?,
    val senderId: UserId,
    val artifactSha256: String = "",
    val artifactSource: MediaSource? = null,
    override val isEdited: Boolean = false,
    val cameInClear: Boolean = false,
) : SpiralContent, TimelineItemEventMutableContent {
    override val type: String = "SpiralPostContent"
    override val isMessage: Boolean = true
}

/**
 * A draft of a post from an agent of this server (W3 § 12.3, I6 § 2.5). A message.
 *
 * @property title the draft's title.
 * @property version the draft's number in its thread.
 * @property plainBody the fallback text.
 * @property displayAspect the card's shape, width over height: the SDK's reading of the draft's `aspect`.
 * @property draft what Send, Update and «Code» need; none for a draft that isn't on the server yet.
 * @property cameInClear the event reached this device without encryption; as a post's (rings-and-clear-posts-1.0.5 § B2).
 */
data class SpiralDraftContent(
    val title: String,
    val version: Long?,
    override val plainBody: String,
    val displayAspect: Double = 1.0,
    val draft: SpiralDraft? = null,
    val cameInClear: Boolean = false,
) : SpiralContent {
    override val type: String = "SpiralDraftContent"
    override val isMessage: Boolean = true
}

/** That an agent is making a post (W3 § 12.4); red five minutes after [sinceMillis]. Not a message. */
data class SpiralGeneratingContent(val body: String, val sinceMillis: Long) : SpiralContent {
    override val type: String = "SpiralGeneratingContent"
    override val plainBody: String? = null
    override val isMessage: Boolean = false
}

/**
 * A call's tile (W3 § 9): the event as the SDK maps it, for Rust to say what it amounts to (`SpiralCallRules`, 1.0.5). Whether the room is
 * a DM is read where it is drawn, so an agent joining a chat makes its calls group calls without the row being rebuilt. Not a message.
 *
 * @property notify the event's content.
 * @property sender who rang.
 * @property ringTsMillis the event's timestamp, a local echo's too: my own ring reads as ringing for its lifetime from then.
 * @property sendFailed the event is a local echo the send queue gave up on: it rings for nobody.
 */
data class SpiralCallTileContent(
    val notify: CallNotifyContent,
    val sender: UserId,
    val ringTsMillis: Long,
    val sendFailed: Boolean,
) : SpiralContent {
    override val type: String = "SpiralCallTileContent"
    override val plainBody: String? = null
    override val isMessage: Boolean = false
}

/**
 * What an agent's tools event changed (W3 § 11).
 *
 * @property change its lines, before they are words, as the SDK's rules read the event.
 * @property agentName the sender's disambiguated name, which a line not by the reader names.
 * @property isState from the `com.spiral.tools` state event, which folds with other state rows; the message that stands in for it doesn't.
 */
data class SpiralToolRowContent(val change: ToolsRow, val agentName: String, val isState: Boolean) : SpiralContent {
    override val type: String = "SpiralToolRowContent"
    override val plainBody: String? = null
    override val isMessage: Boolean = false
}
