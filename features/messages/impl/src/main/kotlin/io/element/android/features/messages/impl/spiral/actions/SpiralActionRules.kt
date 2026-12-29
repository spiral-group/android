/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.actions

import io.element.android.features.messages.impl.UserEventPermissions
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction
import io.element.android.features.messages.impl.actionlist.model.TimelineItemActionComparator
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.TimelineItemThreadInfo
import io.element.android.features.messages.impl.timeline.model.event.SpiralContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemAttachmentsContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEncryptedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContentWithAttachment
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemGalleryContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemLegacyCallInviteContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemPollContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRedactedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRtcNotificationContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemStateContent
import io.element.android.features.messages.impl.timeline.model.event.canBeCopied
import io.element.android.features.messages.impl.timeline.model.event.canBeForwarded
import io.element.android.features.messages.impl.timeline.model.event.canReact
import io.element.android.features.messages.impl.timeline.model.event.captionOrNull
import io.element.android.libraries.matrix.api.timeline.Timeline

/**
 * The message menu's rules, all in one place (W3 § 15.1, A15 § 9.1): which actions a message offers, by its kind, whose it is, the
 * person's permissions, and where the menu opens. The sheet shows what [actions] returns, in the comparator's order.
 */
object SpiralActionRules {
    data class Flags(
        val timelineMode: Timeline.Mode,
        val isThreadsEnabled: Boolean,
        val isDeveloperModeEnabled: Boolean,
        val isEventPinned: Boolean,
        /**
         * A post's opening, Rust's answer with the room's encryption: «Change» only for one that opens (rings-and-clear-posts-1.0.5 § B3a).
         * No default, so a caller that forgets it can't open a post sent in the clear; true for anything that isn't a post.
         */
        val postOpens: Boolean,
    )

    private val comparator = TimelineItemActionComparator()

    /** What a message that failed to send, or whose edit, removal or reaction did, still offers (W3 § 6.2.1). */
    private val failedActions = setOf(
        TimelineItemAction.CopyText,
        TimelineItemAction.CopyCaption,
        TimelineItemAction.Edit,
        TimelineItemAction.EditPoll,
        TimelineItemAction.EditCaption,
        TimelineItemAction.AddCaption,
        TimelineItemAction.Redact,
        TimelineItemAction.ViewSource,
    )

    fun actions(
        item: TimelineItem.Event,
        permissions: UserEventPermissions,
        flags: Flags,
        hasReaders: Boolean,
    ): List<TimelineItemAction> {
        val content = item.content
        val actions = when {
            // A state row, a call, a card or a tile isn't a message: no menu at all
            !content.isMessage() -> emptySet()
            flags.timelineMode is Timeline.Mode.PinnedEvents -> pinnedListActions(item, permissions, flags)
            content is TimelineItemRedactedContent -> redactedActions(item, permissions, flags, hasReaders)
            content is TimelineItemEncryptedContent -> undecryptableActions(item, flags, hasReaders)
            item.failedToSend -> messageActions(item, permissions, flags, hasReaders).intersect(failedActions)
            else -> messageActions(item, permissions, flags, hasReaders)
        }
        return actions.sortedWith(comparator)
    }

    /** Whether the menu offers reactions: on a message that is on the server, in the timeline, a focused one or a thread. */
    fun canReact(item: TimelineItem.Event, permissions: UserEventPermissions, flags: Flags): Boolean =
        permissions.canSendReaction &&
            item.content.canReact() &&
            !item.failedToSend &&
            flags.timelineMode !is Timeline.Mode.PinnedEvents

    private fun TimelineItemEventContent.isMessage(): Boolean = when (this) {
        is TimelineItemStateContent,
        is TimelineItemRtcNotificationContent,
        is TimelineItemLegacyCallInviteContent -> false
        is SpiralContent -> isMessage
        else -> true
    }

    /** The power to remove it from the room. */
    private fun TimelineItem.Event.hasRedactRight(permissions: UserEventPermissions) =
        isMine && permissions.canRedactOwn || !isMine && permissions.canRedactOther

    /** Removing my message that never reached the server only takes it out of the send queue, which needs no power level. */
    private fun TimelineItem.Event.canRedact(permissions: UserEventPermissions) = hasRedactRight(permissions) || isMine && !isRemote

    private fun pinnedListActions(item: TimelineItem.Event, permissions: UserEventPermissions, flags: Flags) = buildSet {
        add(TimelineItemAction.ViewInTimeline)
        addPinOrUnpin(item, permissions, flags)
        if (item.isRemote && item.content.canBeForwarded()) add(TimelineItemAction.Forward)
    }

    private fun redactedActions(item: TimelineItem.Event, permissions: UserEventPermissions, flags: Flags, hasReaders: Boolean) = buildSet {
        if (flags.isDeveloperModeEnabled) add(TimelineItemAction.ViewSource)
        if (hasReaders) add(TimelineItemAction.SeenBy)
        if (flags.isEventPinned && permissions.canPinUnpin && item.isRemote) add(TimelineItemAction.Unpin)
    }

    private fun undecryptableActions(item: TimelineItem.Event, flags: Flags, hasReaders: Boolean) = buildSet {
        if (item.isRemote) add(TimelineItemAction.CopyLink)
        if (hasReaders) add(TimelineItemAction.SeenBy)
        if (flags.isDeveloperModeEnabled) add(TimelineItemAction.ViewSource)
    }

    private fun MutableSet<TimelineItemAction>.addPinOrUnpin(item: TimelineItem.Event, permissions: UserEventPermissions, flags: Flags) {
        if (permissions.canPinUnpin && item.isRemote) {
            add(if (flags.isEventPinned) TimelineItemAction.Unpin else TimelineItemAction.Pin)
        }
    }

    /** Upstream's rules for a message, as `DefaultActionListPresenter.buildActions` had them. */
    private fun messageActions(item: TimelineItem.Event, permissions: UserEventPermissions, flags: Flags, hasReaders: Boolean) = buildSet {
        val content = item.content
        if (item.canBeRepliedTo && permissions.canSendMessage) {
            when {
                flags.isThreadsEnabled && flags.timelineMode !is Timeline.Mode.Thread && item.isRemote -> {
                    add(TimelineItemAction.ReplyInThread)
                    add(TimelineItemAction.Reply)
                }
                // Without threads, a message already in a thread is answered there
                !flags.isThreadsEnabled && item.threadInfo is TimelineItemThreadInfo.ThreadResponse -> add(TimelineItemAction.ReplyInThread)
                else -> add(TimelineItemAction.Reply)
            }
        }
        if (item.isRemote && content.canBeForwarded()) add(TimelineItemAction.Forward)
        // A Spiral message is never edited as text: a post changes in its thread, a draft isn't the person's (I6 § 2.5.6, § 2.8)
        if (item.isEditable && permissions.canSendMessage && content !is SpiralContent) {
            when (content) {
                is TimelineItemEventContentWithAttachment, is TimelineItemGalleryContent, is TimelineItemAttachmentsContent -> {
                    if (content.captionOrNull() == null) {
                        add(TimelineItemAction.AddCaption)
                    } else {
                        add(TimelineItemAction.EditCaption)
                        add(TimelineItemAction.RemoveCaption)
                    }
                }
                is TimelineItemPollContent -> add(TimelineItemAction.EditPoll)
                else -> add(TimelineItemAction.Edit)
            }
        }
        // A draft's code, never Edit (I6 § 2.5.6); «Change» on my own post on the server, which happens in its thread (§ 2.8)
        if (content is SpiralDraftContent && content.draft != null) add(TimelineItemAction.SpiralCode)
        val isMineOnServer = item.isMine && item.isRemote
        val mayChange = isMineOnServer && permissions.canSendMessage && flags.postOpens
        if (content is SpiralPostContent && mayChange) add(TimelineItemAction.SpiralChangePost)
        // Ending a poll needs the real power to remove, even for my own poll that hasn't gone yet
        if (item.hasRedactRight(permissions) && content is TimelineItemPollContent && !content.isEnded) add(TimelineItemAction.EndPoll)
        addPinOrUnpin(item, permissions, flags)
        if (content.canBeCopied()) {
            add(TimelineItemAction.CopyText)
        } else if (!content.captionOrNull().isNullOrBlank()) {
            add(TimelineItemAction.CopyCaption)
        }
        if (item.isRemote) add(TimelineItemAction.CopyLink)
        if (hasReaders) add(TimelineItemAction.SeenBy)
        if (flags.isDeveloperModeEnabled) add(TimelineItemAction.ViewSource)
        if (!item.isMine) add(TimelineItemAction.ReportContent)
        if (item.canRedact(permissions)) add(TimelineItemAction.Redact)
    }
}
