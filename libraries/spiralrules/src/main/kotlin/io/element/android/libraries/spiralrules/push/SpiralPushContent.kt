/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.push

import java.util.Locale

/** The channel a direct push is shown on (W1 § 4). */
enum class SpiralPushChannel { Approvals, Feed }

/** Android's notification category, by name: approvals and verifications remind, the feed is social (W1 § 2). */
enum class SpiralPushCategory { Reminder, Social, None }

/** What the words of a direct push are, by the string's key. */
sealed interface SpiralPushBody {
    /** The words come from `ApprovalEscalation.of(reason, null, false).pushText`, the card's own reading (W5 § 5.2). */
    data class Approval(val reason: String?) : SpiralPushBody

    /** @property key the string's name in iOS and in `spiral-strings`. */
    enum class Fixed(val key: String) : SpiralPushBody {
        Verification("notification_verification_body"),
        FeedNotice("notification_feed_notice_body"),
        FeedLike("notification_feed_like_body"),
        FeedComment("notification_feed_comment_body"),
        FeedReply("notification_feed_reply_body"),
        NeedsUpdate("notification_spiral_needs_update_body"),
    }
}

/** What a tap opens. A post's id is lowercased, as iOS routes it. */
sealed interface SpiralPushRoute {
    data class Approval(val id: String) : SpiralPushRoute
    data class Verification(val id: String) : SpiralPushRoute
    data object Notices : SpiralPushRoute
    data class Post(val id: String) : SpiralPushRoute
}

/**
 * A direct push, read (W1 § 2): its words, channel, category, whether it may carry Approve and Reject, what a tap opens, and the
 * feed activity entry it can be named from (W1 § 2.1). Generic words until named; an unknown kind asks for an update.
 */
data class SpiralPushContent(
    val body: SpiralPushBody,
    val channel: SpiralPushChannel,
    val category: SpiralPushCategory,
    val hasActions: Boolean,
    val route: SpiralPushRoute?,
    val entryId: String?,
) {
    companion object {
        /** A block request has no buttons: the card must be read first (operator question 88). */
        const val BLOCK_SENDER_REASON = "block_sender"

        fun of(subject: SpiralPushPayload.Subject): SpiralPushContent = when (subject.kind) {
            "approval" -> SpiralPushContent(
                body = SpiralPushBody.Approval(subject.reason),
                channel = SpiralPushChannel.Approvals,
                category = SpiralPushCategory.Reminder,
                hasActions = subject.reason != BLOCK_SENDER_REASON,
                route = SpiralPushRoute.Approval(subject.id),
                entryId = null,
            )
            "verification" -> SpiralPushContent(
                body = SpiralPushBody.Fixed.Verification,
                channel = SpiralPushChannel.Approvals,
                category = SpiralPushCategory.Reminder,
                hasActions = false,
                route = SpiralPushRoute.Verification(subject.id),
                entryId = null,
            )
            "feed_notice" -> feed(SpiralPushBody.Fixed.FeedNotice, SpiralPushCategory.None, SpiralPushRoute.Notices, entryId = null)
            "feed_like" -> feed(
                body = SpiralPushBody.Fixed.FeedLike,
                category = SpiralPushCategory.Social,
                route = SpiralPushRoute.Post(subject.id.lowercase(Locale.ROOT)),
                entryId = subject.group?.let { "like:${subject.id}:$it" },
            )
            "feed_comment" -> comment(subject, SpiralPushBody.Fixed.FeedComment, "comment")
            "feed_reply" -> comment(subject, SpiralPushBody.Fixed.FeedReply, "reply")
            else -> needsUpdate
        }

        private fun comment(subject: SpiralPushPayload.Subject, body: SpiralPushBody.Fixed, entryKind: String): SpiralPushContent {
            val post = subject.post ?: return needsUpdate
            return feed(body, SpiralPushCategory.Social, SpiralPushRoute.Post(post.lowercase(Locale.ROOT)), "$entryKind:${subject.id}")
        }

        private fun feed(body: SpiralPushBody, category: SpiralPushCategory, route: SpiralPushRoute?, entryId: String?) = SpiralPushContent(
            body = body,
            channel = SpiralPushChannel.Feed,
            category = category,
            hasActions = false,
            route = route,
            entryId = entryId,
        )

        private val needsUpdate = feed(SpiralPushBody.Fixed.NeedsUpdate, SpiralPushCategory.None, route = null, entryId = null)
    }
}
