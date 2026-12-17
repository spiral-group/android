/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api.model

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlin.time.Instant

/** What a report is about. */
@Immutable
sealed interface FeedReportTarget {
    data class Post(val id: String) : FeedReportTarget

    data class Comment(val id: String) : FeedReportTarget

    /** A person: their name, bio or conduct. */
    data class Author(val userId: String) : FeedReportTarget
}

/** The rule a report says is broken, as the server names it. */
enum class FeedReportReason(val wireValue: String) {
    ChildSafety("child_safety"),
    ThreatToLife("threat_to_life"),
    PrivateInformation("private_information"),
    Illegal("illegal"),
    RegulatedGoods("regulated_goods"),
    SexualContent("sexual_content"),
    Harassment("harassment"),
    Hate("hate"),
    Violence("violence"),
    Impersonation("impersonation"),
    Spam("spam"),
    Malware("malware"),
    Other("other");

    /** A severe report holds a post or a comment at once; a person is never held by reports. */
    val isSevere: Boolean get() = this == ChildSafety || this == ThreatToLife || this == PrivateInformation
}

@Immutable
data class FeedReportReceipt(
    val reportId: String,
    /** A moderator decides by then. */
    val deadline: Instant,
    /** The person had reported it already, and that report is still open: this is its receipt. */
    val isExisting: Boolean,
)

/** A statement of reasons about the person's content or account, or the receipt and decision of a report they filed. */
@Immutable
data class FeedNotice(
    val id: String,
    val kind: FeedNoticeKind,
    val createdAt: Instant,
    val isRead: Boolean,
    /** The post it is about, or the post a comment is under. */
    val postId: String?,
    val commentId: String?,
    /** The person's own report. */
    val reportId: String?,
    val statement: FeedNoticeStatement,
)

/** A notice's kind, and a statement's restriction: the same strings. */
@Immutable
sealed interface FeedNoticeKind {
    data object Held : FeedNoticeKind

    data object Removed : FeedNoticeKind

    data object Restored : FeedNoticeKind

    data object Sensitive : FeedNoticeKind

    data object Suspended : FeedNoticeKind

    data object Unsuspended : FeedNoticeKind

    data object Limited : FeedNoticeKind

    data object ReportReceived : FeedNoticeKind

    data object ReportDecided : FeedNoticeKind

    /** A kind newer than this build: "Update Spiral". */
    data class Other(val wireValue: String) : FeedNoticeKind

    companion object {
        fun from(wireValue: String): FeedNoticeKind = when (wireValue) {
            "held" -> Held
            "removed" -> Removed
            "restored" -> Restored
            "sensitive" -> Sensitive
            "suspended" -> Suspended
            "unsuspended" -> Unsuspended
            "limited" -> Limited
            "report_received" -> ReportReceived
            "report_decided" -> ReportDecided
            else -> Other(wireValue)
        }
    }
}

/**
 * The statement: for the author the six elements of DSA Art. 17(3), for the reporter the receipt and the outcome (Art. 16(4)–(6)).
 * It never names who reported. Every field but [isAutomated] may be absent.
 */
@Immutable
data class FeedNoticeStatement(
    val restriction: FeedNoticeKind?,
    /** A suspension's end. */
    val until: Instant?,
    /** A limiting's new feed tier. */
    val tier: Int?,
    val trigger: FeedNoticeTrigger?,
    /** Decided by automated means. */
    val isAutomated: Boolean,
    /** Automated means detected it, whoever then decided. Absent on the wire is `false`. */
    val isDetectedByAutomatedMeans: Boolean,
    val rule: String?,
    val ruleTitle: String?,
    val ruleExplanation: String?,
    /** The moderator's own words. */
    val moderatorComment: String?,
    val legalGround: String?,
    /** An email address. */
    val appealContact: String?,
    /** What the person reported. */
    val targetKind: FeedNoticeTargetKind?,
    val deadline: Instant?,
    /** What came of the person's report. */
    val outcome: FeedReportOutcome?,
)

@Immutable
sealed interface FeedNoticeTrigger {
    data object Report : FeedNoticeTrigger

    data object Reports : FeedNoticeTrigger

    data object Filter : FeedNoticeTrigger

    data object Moderator : FeedNoticeTrigger

    /** A report stayed open 24 h. */
    data object Sla : FeedNoticeTrigger

    data class Other(val wireValue: String) : FeedNoticeTrigger

    companion object {
        fun from(wireValue: String): FeedNoticeTrigger = when (wireValue) {
            "report" -> Report
            "reports" -> Reports
            "filter" -> Filter
            "moderator" -> Moderator
            "sla" -> Sla
            else -> Other(wireValue)
        }
    }
}

@Immutable
sealed interface FeedNoticeTargetKind {
    data object Post : FeedNoticeTargetKind

    data object Comment : FeedNoticeTargetKind

    data object Author : FeedNoticeTargetKind

    data class Other(val wireValue: String) : FeedNoticeTargetKind

    companion object {
        fun from(wireValue: String): FeedNoticeTargetKind = when (wireValue) {
            "post" -> Post
            "comment" -> Comment
            "author" -> Author
            else -> Other(wireValue)
        }
    }
}

@Immutable
sealed interface FeedReportOutcome {
    data object ActionTaken : FeedReportOutcome

    data object NoAction : FeedReportOutcome

    data object TargetDeleted : FeedReportOutcome

    data class Other(val wireValue: String) : FeedReportOutcome

    companion object {
        fun from(wireValue: String): FeedReportOutcome = when (wireValue) {
            "action_taken" -> ActionTaken
            "no_action" -> NoAction
            "target_deleted" -> TargetDeleted
            else -> Other(wireValue)
        }
    }
}

/** Newest first. */
@Immutable
data class FeedNoticePage(
    val items: ImmutableList<FeedNotice>,
    val nextCursor: String?,
    /** Unread notices in all: the badge. */
    val unread: Int,
)
