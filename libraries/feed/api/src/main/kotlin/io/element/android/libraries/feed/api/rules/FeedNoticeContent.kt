/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api.rules

import io.element.android.libraries.feed.api.model.FeedNotice
import io.element.android.libraries.feed.api.model.FeedNoticeKind
import io.element.android.libraries.feed.api.model.FeedNoticeStatement
import io.element.android.libraries.feed.api.model.FeedNoticeTargetKind
import io.element.android.libraries.feed.api.model.FeedNoticeTrigger
import io.element.android.libraries.feed.api.model.FeedReportOutcome
import kotlin.time.Instant

/**
 * What a notice says (W12 § 6.8), for the notices screen and a post's banner: to the author what was restricted and until when, what set
 * it off, whether automated means were used, the rule, the moderator's comment, the legal ground and where to appeal (DSA Art. 17(3)); to
 * the reporter the receipt and the outcome (Art. 16(4)–(6)). Never who reported. No line of the statement is dropped or merged: the screens
 * word each line, and show [summary] at once and [reasons] under "Why?". A kind newer than this build says to update.
 */
data class FeedNoticeContent(
    val title: Title,
    val summary: List<Line>,
    val reasons: List<Line>,
    /** The post the notice can open. */
    val postId: String?,
) {
    enum class Title {
        Unsupported,
        ReportReceived,
        ReportDecided,
        HeldPost,
        HeldComment,
        RemovedPost,
        RemovedComment,
        RestoredPost,
        RestoredComment,
        SensitivePost,
        SensitiveComment,
        Suspended,
        Unsuspended,
        Limited,
    }

    sealed interface Line {
        data class Until(val at: Instant) : Line

        data object TierNew : Line

        data object TierStandard : Line

        data object TriggerReport : Line

        data object TriggerReports : Line

        data object TriggerFilter : Line

        data object TriggerModerator : Line

        data object TriggerSla : Line

        /** No automated means at all. */
        data object ByModerator : Line

        data object AutomatedDetected : Line

        data object DecidedAutomatically : Line

        data object ModeratorDecided : Line

        /** The reporter's: decided by automated means. */
        data object Automated : Line

        data class Rule(val title: String, val explanation: String?) : Line

        data class ModeratorComment(val text: String) : Line

        data class LegalGround(val text: String) : Line

        /** An email address, shown as a link. */
        data class Appeal(val contact: String) : Line

        data object ReportedPost : Line

        data object ReportedComment : Line

        data object ReportedAuthor : Line

        data class Deadline(val at: Instant) : Line

        data object OutcomeActionTaken : Line

        data object OutcomeNoAction : Line

        data object OutcomeTargetDeleted : Line
    }

    companion object {
        fun of(notice: FeedNotice): FeedNoticeContent {
            val isComment = notice.commentId != null
            val statement = notice.statement
            fun authorContent(post: Title, comment: Title) = FeedNoticeContent(
                title = if (isComment) comment else post,
                summary = authorSummary(statement),
                reasons = authorReasons(statement),
                postId = notice.postId,
            )
            return when (notice.kind) {
                is FeedNoticeKind.Other -> FeedNoticeContent(Title.Unsupported, emptyList(), emptyList(), postId = null)
                FeedNoticeKind.ReportReceived -> FeedNoticeContent(
                    title = Title.ReportReceived,
                    summary = listOfNotNull(
                        when (statement.targetKind) {
                            FeedNoticeTargetKind.Post -> Line.ReportedPost
                            FeedNoticeTargetKind.Comment -> Line.ReportedComment
                            FeedNoticeTargetKind.Author -> Line.ReportedAuthor
                            is FeedNoticeTargetKind.Other, null -> null
                        },
                        statement.deadline?.let(Line::Deadline),
                    ),
                    reasons = emptyList(),
                    postId = notice.postId.takeUnless { statement.targetKind == FeedNoticeTargetKind.Author },
                )
                FeedNoticeKind.ReportDecided -> FeedNoticeContent(
                    title = Title.ReportDecided,
                    summary = listOfNotNull(
                        when (statement.outcome) {
                            FeedReportOutcome.ActionTaken -> Line.OutcomeActionTaken
                            FeedReportOutcome.NoAction -> Line.OutcomeNoAction
                            FeedReportOutcome.TargetDeleted -> Line.OutcomeTargetDeleted
                            is FeedReportOutcome.Other, null -> null
                        }
                    ),
                    reasons = listOfNotNull(Line.Automated.takeIf { statement.isAutomated }) + groundLines(statement),
                    postId = notice.postId.takeUnless { statement.targetKind == FeedNoticeTargetKind.Author },
                )
                FeedNoticeKind.Held -> authorContent(Title.HeldPost, Title.HeldComment)
                FeedNoticeKind.Removed -> authorContent(Title.RemovedPost, Title.RemovedComment)
                FeedNoticeKind.Restored -> authorContent(Title.RestoredPost, Title.RestoredComment)
                FeedNoticeKind.Sensitive -> authorContent(Title.SensitivePost, Title.SensitiveComment)
                FeedNoticeKind.Suspended -> authorContent(Title.Suspended, Title.Suspended)
                FeedNoticeKind.Unsuspended -> authorContent(Title.Unsuspended, Title.Unsuspended)
                FeedNoticeKind.Limited -> authorContent(Title.Limited, Title.Limited)
            }
        }

        private fun authorSummary(statement: FeedNoticeStatement): List<Line> = listOfNotNull(
            statement.until?.let(Line::Until),
            when (statement.tier) {
                0 -> Line.TierNew
                1 -> Line.TierStandard
                else -> null
            },
        )

        private fun authorReasons(statement: FeedNoticeStatement): List<Line> {
            val trigger = when (statement.trigger) {
                FeedNoticeTrigger.Report -> Line.TriggerReport
                FeedNoticeTrigger.Reports -> Line.TriggerReports
                FeedNoticeTrigger.Filter -> Line.TriggerFilter
                FeedNoticeTrigger.Moderator -> Line.TriggerModerator
                FeedNoticeTrigger.Sla -> Line.TriggerSla
                is FeedNoticeTrigger.Other, null -> null
            }
            // Art. 17(3)(c): whether automated means detected it, and whether they decided, as the server says each.
            val automatedMeans = when {
                !statement.isDetectedByAutomatedMeans && !statement.isAutomated -> listOf(Line.ByModerator)
                else -> listOfNotNull(
                    Line.AutomatedDetected.takeIf { statement.isDetectedByAutomatedMeans },
                    if (statement.isAutomated) Line.DecidedAutomatically else Line.ModeratorDecided,
                )
            }
            return listOfNotNull(trigger) + automatedMeans + groundLines(statement)
        }

        private fun groundLines(statement: FeedNoticeStatement): List<Line> = listOfNotNull(
            statement.ruleTitle.nonBlank()?.let { Line.Rule(it, statement.ruleExplanation.nonBlank()) },
            statement.moderatorComment.nonBlank()?.let(Line::ModeratorComment),
            statement.legalGround.nonBlank()?.let(Line::LegalGround),
            statement.appealContact.nonBlank()?.let(Line::Appeal),
        )

        private fun String?.nonBlank(): String? = this?.trim()?.ifEmpty { null }
    }
}
