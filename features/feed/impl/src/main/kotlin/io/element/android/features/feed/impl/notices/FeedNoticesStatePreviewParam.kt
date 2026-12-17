/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.notices

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.components.PREVIEW_NOW
import io.element.android.libraries.feed.api.model.FeedNotice
import io.element.android.libraries.feed.api.model.FeedNoticeKind
import io.element.android.libraries.feed.api.model.FeedNoticeStatement
import io.element.android.libraries.feed.api.model.FeedNoticeTargetKind
import io.element.android.libraries.feed.api.model.FeedNoticeTrigger
import io.element.android.libraries.feed.api.model.FeedReportOutcome
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import kotlinx.collections.immutable.toImmutableList
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** W12 § 6.8's states of the notices, every kind of statement among them. */
class FeedNoticesStatePreviewParam : PreviewParameterProvider<FeedNoticesState> {
    override val values: Sequence<FeedNoticesState>
        get() = sequenceOf(
            aFeedNoticesState(),
            aFeedNoticesState(notices = aPreviewNotices().drop(4), more = FeedMoreRow.Loading),
            aFeedNoticesState(content = FeedNoticesContent.Shown(isEmpty = true), notices = emptyList()),
            aFeedNoticesState(content = FeedNoticesContent.Failed, notices = emptyList()),
            aFeedNoticesState(content = FeedNoticesContent.Unavailable, notices = emptyList()),
            aFeedNoticesState(content = FeedNoticesContent.Loading, notices = emptyList()),
        )
}

internal fun aFeedNoticesState(
    content: FeedNoticesContent = FeedNoticesContent.Shown(isEmpty = false),
    notices: List<FeedNotice> = aPreviewNotices(),
    more: FeedMoreRow = FeedMoreRow.Exhausted,
) = FeedNoticesState(
    content = content,
    notices = notices.toImmutableList(),
    more = more,
    line = null,
    pages = FeedPages.BUILT,
    eventSink = {},
)

/** As iOS's preview: removed, limited, suspended, a held comment, sensitive, a report received and decided, a newer kind. */
internal fun aPreviewNotices(): List<FeedNotice> = listOf(
    aPreviewNotice(
        "n1",
        FeedNoticeKind.Removed,
        postId = "post-1",
        isRead = false,
        statement = aStatement(
            trigger = FeedNoticeTrigger.Reports,
            isDetected = true,
            ruleTitle = "Harassment",
            ruleExplanation = "Don't target a person with abuse.",
            moderatorComment = "Repeated insults towards another member.",
            legalGround = "Terms of service § 4.2",
            appealContact = "appeals@spiral.md",
        ),
    ),
    aPreviewNotice("n2", FeedNoticeKind.Limited, isRead = false, statement = aStatement(tier = 0, trigger = FeedNoticeTrigger.Moderator)),
    aPreviewNotice(
        "n3",
        FeedNoticeKind.Suspended,
        statement = aStatement(until = PREVIEW_NOW + 5.days, trigger = FeedNoticeTrigger.Filter, isAutomated = true)
    ),
    aPreviewNotice("n4", FeedNoticeKind.Held, postId = "post-1", commentId = "c1", statement = aStatement(trigger = FeedNoticeTrigger.Report)),
    aPreviewNotice("n5", FeedNoticeKind.Sensitive, postId = "post-1", statement = aStatement(trigger = FeedNoticeTrigger.Sla)),
    aPreviewNotice(
        "n6",
        FeedNoticeKind.ReportReceived,
        postId = "post-2",
        statement = aStatement(targetKind = FeedNoticeTargetKind.Post, deadline = PREVIEW_NOW + 1.days),
    ),
    aPreviewNotice(
        "n7",
        FeedNoticeKind.ReportDecided,
        statement = aStatement(targetKind = FeedNoticeTargetKind.Author, outcome = FeedReportOutcome.NoAction, ruleTitle = "Impersonation"),
    ),
    aPreviewNotice("n8", FeedNoticeKind.Other("appeal_decided"), statement = aStatement()),
)

private fun aPreviewNotice(
    id: String,
    kind: FeedNoticeKind,
    statement: FeedNoticeStatement,
    postId: String? = null,
    commentId: String? = null,
    isRead: Boolean = true,
) = FeedNotice(
    id = id,
    kind = kind,
    createdAt = PREVIEW_NOW - 1.hours,
    isRead = isRead,
    postId = postId,
    commentId = commentId,
    reportId = null,
    statement = statement,
)

private fun aStatement(
    until: Instant? = null,
    tier: Int? = null,
    trigger: FeedNoticeTrigger? = null,
    isAutomated: Boolean = false,
    isDetected: Boolean = false,
    ruleTitle: String? = null,
    ruleExplanation: String? = null,
    moderatorComment: String? = null,
    legalGround: String? = null,
    appealContact: String? = null,
    targetKind: FeedNoticeTargetKind? = null,
    deadline: Instant? = null,
    outcome: FeedReportOutcome? = null,
) = FeedNoticeStatement(
    restriction = null,
    until = until,
    tier = tier,
    trigger = trigger,
    isAutomated = isAutomated,
    isDetectedByAutomatedMeans = isDetected,
    rule = ruleTitle?.lowercase(),
    ruleTitle = ruleTitle,
    ruleExplanation = ruleExplanation,
    moderatorComment = moderatorComment,
    legalGround = legalGround,
    appealContact = appealContact,
    targetKind = targetKind,
    deadline = deadline,
    outcome = outcome,
)
