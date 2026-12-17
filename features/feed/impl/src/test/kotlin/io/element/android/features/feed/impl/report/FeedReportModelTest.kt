/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.report

import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.api.FeedReportSubject
import io.element.android.features.feed.impl.latest.Settling
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.model.FeedReportReason
import io.element.android.libraries.feed.api.model.FeedReportReceipt
import io.element.android.libraries.feed.test.A_FEED_TIME
import io.element.android.libraries.feed.test.FakeFeedService
import io.element.android.tests.testutils.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The report is the page's model's: what it answers while no form is composed is there when the form comes back. */
class FeedReportModelTest {
    private val subject = FeedReportSubject.Post("p1")
    private val receipt = FeedReportReceipt(reportId = "r1", deadline = A_FEED_TIME, isExisting = false)

    @Test
    fun `a receipt that comes while no form is composed shows when it comes back`() = runTest {
        val answer = CompletableDeferred<FeedResult<FeedReportReceipt>>()
        val model = FeedReportModel(subject, FakeFeedService(reportResult = { _, _, _ -> answer.await() }), backgroundScope)
        model.send(FeedReportReason.Spam, detail = "")
        testScheduler.runCurrent()
        // Nothing composes the form now: a page is over it
        answer.complete(FeedResult.Success(receipt))
        testScheduler.advanceUntilIdle()
        testScheduler.runCurrent()
        FeedReportPresenter(subject, model).test {
            Settling(this, this@runTest).apply {
                val back = settled()
                assertThat(back.receipt).isEqualTo(receipt)
                assertThat(back.isSending).isFalse()
            }
        }
    }

    @Test
    fun `Send after a refusal sends again, and once`() = runTest {
        val answers = ArrayDeque(listOf<FeedResult<FeedReportReceipt>>(FeedResult.Failure(FeedError.Transport), FeedResult.Success(receipt)))
        var calls = 0
        val model = FeedReportModel(
            subject,
            FakeFeedService(reportResult = { _, _, _ ->
                calls++
                answers.removeFirst()
            }),
            backgroundScope,
        )
        model.send(FeedReportReason.Spam, detail = "")
        testScheduler.advanceUntilIdle()
        testScheduler.runCurrent()
        assertThat(model.dialog.value).isNotNull()
        model.dismissDialog()
        model.send(FeedReportReason.Spam, detail = "")
        model.send(FeedReportReason.Spam, detail = "")
        testScheduler.advanceUntilIdle()
        testScheduler.runCurrent()
        assertThat(model.receipt.value).isEqualTo(receipt)
        assertThat(calls).isEqualTo(2)
    }
}
