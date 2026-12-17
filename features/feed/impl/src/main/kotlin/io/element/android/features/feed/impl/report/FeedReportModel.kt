/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.report

import io.element.android.features.feed.api.FeedReportSubject
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.model.FeedReportReason
import io.element.android.libraries.feed.api.model.FeedReportReceipt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One report page's report (W12 § 6.9), held by its node: a page pushed over the report, or a rotation, doesn't lose the answer or offer
 * Send again while one is on its way. It is sent once: there is no key on the wire, so a second Send, or one after the receipt, sends
 * nothing. Nothing logs who or what was reported.
 */
class FeedReportModel(
    private val subject: FeedReportSubject,
    private val service: FeedService,
    /** The page's: a report on its way keeps the page, so it outlives nothing it needs. */
    private val scope: CoroutineScope,
) {
    private val inFlight = AtomicBoolean(false)

    private val _isSending = MutableStateFlow(false)
    val isSending: StateFlow<Boolean> = _isSending

    private val _receipt = MutableStateFlow<FeedReportReceipt?>(null)
    val receipt: StateFlow<FeedReportReceipt?> = _receipt

    private val _dialog = MutableStateFlow<FeedReportDialog?>(null)
    val dialog: StateFlow<FeedReportDialog?> = _dialog

    fun send(reason: FeedReportReason, detail: String) {
        if (_receipt.value != null || !inFlight.compareAndSet(false, true)) return
        _isSending.value = true
        scope.launch {
            try {
                when (val result = service.report(subject.toTarget(), reason, detail.trim().ifEmpty { null })) {
                    is FeedResult.Success -> {
                        Timber.i("Feed report sent: ${subject.kind}, ${reason.wireValue}, ${result.value.reportId}, existing=${result.value.isExisting}")
                        _receipt.value = result.value
                    }
                    is FeedResult.Failure -> _dialog.value = result.error.toDialog()
                }
            } finally {
                _isSending.value = false
                inFlight.set(false)
            }
        }
    }

    fun dismissDialog() {
        _dialog.value = null
    }
}
