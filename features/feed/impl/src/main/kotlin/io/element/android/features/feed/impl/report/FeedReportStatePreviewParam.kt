/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.report

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.feed.api.FeedReportSubject
import io.element.android.features.feed.impl.components.PREVIEW_NOW
import io.element.android.libraries.feed.api.model.FeedReportReason
import io.element.android.libraries.feed.api.model.FeedReportReceipt
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlin.time.Duration.Companion.hours

/** W12 § 6.9's states of a report, as iOS's previews have them, and each refusal. */
class FeedReportStatePreviewParam : PreviewParameterProvider<FeedReportState> {
    override val values: Sequence<FeedReportState>
        get() = sequenceOf(
            aFeedReportState(),
            aFeedReportState(subject = FeedReportSubject.Comment("c1"), reason = FeedReportReason.Harassment),
            aFeedReportState(subject = FeedReportSubject.Author("@bob:spiral.md")),
            aFeedReportState(reason = FeedReportReason.Spam, detail = "Same link in every comment.", isSending = true),
            aFeedReportState(receipt = FeedReportReceipt("r1", PREVIEW_NOW + 24.hours, isExisting = false)),
            aFeedReportState(receipt = FeedReportReceipt("r1", PREVIEW_NOW + 24.hours, isExisting = true)),
            aFeedReportState(reason = FeedReportReason.Spam, detail = "x".repeat(950)),
            aFeedReportState(reason = FeedReportReason.Spam, dialog = FeedReportDialog.RateLimited(hours = 5)),
            aFeedReportState(reason = FeedReportReason.Spam, dialog = FeedReportDialog.Suspended),
            aFeedReportState(reason = FeedReportReason.Spam, dialog = FeedReportDialog.NotAvailable),
            aFeedReportState(reason = FeedReportReason.Spam, dialog = FeedReportDialog.Failed(SpiralStrings.screen_feed_action_failed_message)),
        )
}

internal fun aFeedReportState(
    subject: FeedReportSubject = FeedReportSubject.Post("post-1"),
    reason: FeedReportReason? = null,
    detail: String = "",
    isSending: Boolean = false,
    receipt: FeedReportReceipt? = null,
    dialog: FeedReportDialog? = null,
) = FeedReportState(
    subject = subject,
    reason = reason,
    detail = detail,
    isSending = isSending,
    receipt = receipt,
    dialog = dialog,
    eventSink = {},
)
