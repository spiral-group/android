/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.report

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.element.android.features.feed.api.FeedReportSubject
import io.element.android.features.feed.impl.components.FeedActionFailure
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.model.FeedReportReason
import io.element.android.libraries.feed.api.model.FeedReportTarget
import kotlin.math.ceil

/**
 * A report (W12 § 6.9): a reason and an optional detail, kept across a rotation; the report itself, its receipt and a refusal are
 * [FeedReportModel]'s, so they outlive this composition. A refusal says what the server answered and keeps the form; "not there" closes
 * the page.
 */
class FeedReportPresenter(
    private val subject: FeedReportSubject,
    private val model: FeedReportModel,
) : Presenter<FeedReportState> {
    @Composable
    override fun present(): FeedReportState {
        var reason by rememberSaveable { mutableStateOf<FeedReportReason?>(null) }
        var detail by rememberSaveable { mutableStateOf("") }
        val isSending by model.isSending.collectAsState()
        val receipt by model.receipt.collectAsState()
        val dialog by model.dialog.collectAsState()

        fun handleEvent(event: FeedReportEvent) {
            val isLocked = model.isSending.value || model.receipt.value != null
            when (event) {
                is FeedReportEvent.SelectReason -> if (!isLocked) reason = event.reason
                is FeedReportEvent.DetailChanged -> if (!isLocked) detail = event.detail.takeCodePoints(DETAIL_MAX)
                FeedReportEvent.Send -> reason?.let { model.send(it, detail) }
                FeedReportEvent.DismissDialog -> model.dismissDialog()
            }
        }

        val handler by rememberUpdatedState<(FeedReportEvent) -> Unit>(::handleEvent)
        val eventSink = remember { { event: FeedReportEvent -> handler(event) } }
        return FeedReportState(
            subject = subject,
            reason = reason,
            detail = detail,
            isSending = isSending,
            receipt = receipt,
            dialog = dialog,
            eventSink = eventSink,
        )
    }

    companion object {
        /** The server's limit, in code points. */
        const val DETAIL_MAX = 1_000

        /** The counter shows from here on. */
        const val DETAIL_COUNTER_FROM = 900
    }
}

internal fun FeedReportSubject.toTarget(): FeedReportTarget = when (this) {
    is FeedReportSubject.Post -> FeedReportTarget.Post(postId)
    is FeedReportSubject.Comment -> FeedReportTarget.Comment(commentId)
    is FeedReportSubject.Author -> FeedReportTarget.Author(userId)
}

/** For the log: never the id of what was reported. */
internal val FeedReportSubject.kind: String
    get() = when (this) {
        is FeedReportSubject.Post -> "post"
        is FeedReportSubject.Comment -> "comment"
        is FeedReportSubject.Author -> "author"
    }

internal fun FeedError.toDialog(): FeedReportDialog = when (this) {
    // `Retry-After` is the seconds to the next UTC midnight; without it the words name no time
    is FeedError.RateLimited -> FeedReportDialog.RateLimited(
        retryAfter?.inWholeSeconds?.takeIf { it > 0 }?.let { ceil(it / SECONDS_PER_HOUR).toInt().coerceAtLeast(1) }
    )
    FeedError.Suspended -> FeedReportDialog.Suspended
    FeedError.NotFound -> FeedReportDialog.NotAvailable
    else -> FeedReportDialog.Failed(FeedActionFailure.Report.message(this))
}

private const val SECONDS_PER_HOUR = 3600.0

/** At most [max] code points, as the server counts. */
internal fun String.takeCodePoints(max: Int): String =
    if (codePointCount(0, length) <= max) this else substring(0, offsetByCodePoints(0, max))
