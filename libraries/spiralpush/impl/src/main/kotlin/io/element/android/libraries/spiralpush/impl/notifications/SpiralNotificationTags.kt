/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiralpush.api.SpiralTarget
import io.element.android.libraries.spiralrules.push.SpiralPushBody
import io.element.android.libraries.spiralrules.push.SpiralPushContent
import io.element.android.libraries.spiralrules.push.SpiralPushPayload
import io.element.android.libraries.spiralrules.push.SpiralPushRoute
import java.util.Locale

/** Where a direct notification sits in the shade: its tag and its group. */
data class SpiralNotificationTag(val tag: String, val group: String?)

/**
 * The tags and groups of the platform's direct notifications (W1 § 6, A13 § 7.2). One id for all of them, the tag makes each
 * unique; none is the bare MXID nor in upstream's group, so upstream's count for its summary never sees them.
 */
object SpiralNotificationTags {
    /** Upstream uses 888 and 889. */
    const val NOTIFICATION_ID = 900

    fun of(sessionId: SessionId, subject: SpiralPushPayload.Subject, content: SpiralPushContent = SpiralPushContent.of(subject)): SpiralNotificationTag {
        val base = base(sessionId)
        return when (val route = content.route) {
            is SpiralPushRoute.Approval -> SpiralNotificationTag(approval(sessionId, route.id), group = null)
            is SpiralPushRoute.Verification -> SpiralNotificationTag("${base}verification|${route.id.key()}", group = null)
            SpiralPushRoute.Notices -> SpiralNotificationTag("${base}feed_notice|${subject.id}", feedGroup(sessionId))
            is SpiralPushRoute.Post -> SpiralNotificationTag("${base}feed|${engagement(subject, route, content)}", feedGroup(sessionId))
            // One "update the app" in the shade, whatever newer kinds come
            null -> SpiralNotificationTag("${base}update", feedGroup(sessionId))
        }
    }

    /** A like's tag is the post's and the day's, so a day's later push updates the count in place. */
    private fun engagement(subject: SpiralPushPayload.Subject, route: SpiralPushRoute.Post, content: SpiralPushContent): String = when (content.body) {
        SpiralPushBody.Fixed.FeedLike -> listOfNotNull("like", route.id, subject.group).joinToString(":")
        SpiralPushBody.Fixed.FeedReply -> "reply:${subject.id}"
        else -> "comment:${subject.id}"
    }

    /** An approval's own notification, the one with Approve and Reject. */
    fun approval(sessionId: SessionId, approvalId: String) = "${base(sessionId)}approval|${approvalId.key()}"

    /** What W5's result notice of an approval decided from the notification sits on; it replaces itself. */
    fun approvalResult(sessionId: SessionId, approvalId: String) = "${base(sessionId)}approval-result|${approvalId.key()}"

    fun feedGroup(sessionId: SessionId) = "${sessionId.value}|spiral.feed"

    fun feedSummary(sessionId: SessionId) = "${base(sessionId)}feed|summary"

    /** Every direct notification of the account starts so. */
    fun base(sessionId: SessionId) = "spiral|${sessionId.value}|"

    /** What clearing [target] takes, by tag: a post's are found by their extra instead, see [SpiralNotificationTags.POST_EXTRA]. */
    fun clearedBy(sessionId: SessionId, target: SpiralTarget): Clear = when (target) {
        is SpiralTarget.Approval -> Clear.Tags(setOf(approval(sessionId, target.id), approvalResult(sessionId, target.id)))
        is SpiralTarget.Verification -> Clear.Tags(setOf("${base(sessionId)}verification|${target.id.key()}"))
        SpiralTarget.Notices -> Clear.Prefix("${base(sessionId)}feed_notice|")
        SpiralTarget.Activity -> Clear.Prefix("${base(sessionId)}feed|")
        is SpiralTarget.Post -> Clear.Post(target.id.key())
    }

    sealed interface Clear {
        data class Tags(val tags: Set<String>) : Clear
        data class Prefix(val prefix: String) : Clear
        data class Post(val postId: String) : Clear
    }

    /** Ids are compared as the app's own ids are: `ApprovalId`, `VerificationId` and a post's route are lowercased. */
    private fun String.key() = lowercase(Locale.ROOT)

    /** The extra a like, comment or reply carries: a comment's tag holds the comment's id, not the post's. */
    const val POST_EXTRA = "spiral_post"
}
