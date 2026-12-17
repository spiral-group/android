/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.report

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import io.element.android.features.feed.api.FeedReportSubject
import io.element.android.libraries.feed.api.model.FeedReportReason
import io.element.android.libraries.feed.api.model.FeedReportReceipt

/** A report (W12 § 6.9): a reason, an optional detail, and the server's receipt in place. */
@Immutable
data class FeedReportState(
    val subject: FeedReportSubject,
    val reason: FeedReportReason?,
    val detail: String,
    /** The one report on its way: the form can't be left or changed. */
    val isSending: Boolean,
    val receipt: FeedReportReceipt?,
    val dialog: FeedReportDialog?,
    val eventSink: (FeedReportEvent) -> Unit,
) {
    val canSend: Boolean get() = reason != null && !isSending && receipt == null
}

/** Why a report was refused, in words of what the server answered; the form stays as it was, but for "not there". */
@Immutable
sealed interface FeedReportDialog {
    /** Over the day's ten reports; [hours] to the next UTC day when the server said, else `null`. */
    data class RateLimited(val hours: Int?) : FeedReportDialog

    data object Suspended : FeedReportDialog

    /** What was reported is gone: OK closes the page. */
    data object NotAvailable : FeedReportDialog

    data class Failed(@StringRes val message: Int) : FeedReportDialog
}

sealed interface FeedReportEvent {
    data class SelectReason(val reason: FeedReportReason) : FeedReportEvent

    data class DetailChanged(val detail: String) : FeedReportEvent

    data object Send : FeedReportEvent

    data object DismissDialog : FeedReportEvent
}
