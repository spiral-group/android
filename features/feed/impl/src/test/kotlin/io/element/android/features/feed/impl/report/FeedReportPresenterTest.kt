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
import io.element.android.libraries.feed.api.model.FeedReportTarget
import io.element.android.libraries.feed.test.A_FEED_TIME
import io.element.android.libraries.feed.test.FakeFeedService
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class FeedReportPresenterTest {
    private val receipt = FeedReportReceipt(reportId = "r1", deadline = A_FEED_TIME, isExisting = false)

    // Sent once: there is no key on the wire, so one report on its way, and none after its receipt

    @Test
    fun `a report is sent once, however often Send is tapped, and the receipt replaces the form`() = runTest {
        val answer = CompletableDeferred<FeedResult<FeedReportReceipt>>()
        val sent = mutableListOf<Triple<FeedReportTarget, FeedReportReason, String?>>()
        val service = FakeFeedService(reportResult = { target, reason, detail ->
            sent += Triple(target, reason, detail)
            answer.await()
        })
        report(service, FeedReportSubject.Comment("c1")) {
            val form = settled()
            assertThat(form.canSend).isFalse()
            form.eventSink(FeedReportEvent.SelectReason(FeedReportReason.Spam))
            form.eventSink(FeedReportEvent.DetailChanged("  the same link everywhere  "))
            val chosen = settled()
            chosen.eventSink(FeedReportEvent.Send)
            chosen.eventSink(FeedReportEvent.Send)
            val sending = settled()
            assertThat(sending.isSending).isTrue()
            assertThat(sending.canSend).isFalse()
            sending.eventSink(FeedReportEvent.Send)
            // Nothing changes while it is on its way
            sending.eventSink(FeedReportEvent.SelectReason(FeedReportReason.Hate))
            assertThat(settled().reason).isEqualTo(FeedReportReason.Spam)
            answer.complete(FeedResult.Success(receipt))
            val done = settled()
            assertThat(done.receipt).isEqualTo(receipt)
            done.eventSink(FeedReportEvent.Send)
            settled()
            assertThat(sent).containsExactly(Triple(FeedReportTarget.Comment("c1"), FeedReportReason.Spam, "the same link everywhere"))
        }
    }

    @Test
    fun `a blank detail is sent as none, and a detail stops at the server's thousand code points`() = runTest {
        val details = mutableListOf<String?>()
        val service = FakeFeedService(reportResult = { _, _, detail ->
            details += detail
            FeedResult.Success(receipt)
        })
        report(service, FeedReportSubject.Author("@bob:spiral.md")) {
            val form = settled()
            form.eventSink(FeedReportEvent.DetailChanged("😀".repeat(1_200)))
            assertThat(settled().detail.codePointCount(0, settled().detail.length)).isEqualTo(1_000)
            form.eventSink(FeedReportEvent.DetailChanged("   "))
            form.eventSink(FeedReportEvent.SelectReason(FeedReportReason.Impersonation))
            settled().eventSink(FeedReportEvent.Send)
            settled()
            assertThat(details).containsExactly(null)
        }
    }

    // A refusal says what the server answered, and keeps the form; "not there" closes the page

    @Test
    fun `each refusal shows the server's answer and keeps the form`() = runTest {
        val cases = listOf(
            FeedError.RateLimited(retryAfter = 5_000.seconds) to FeedReportDialog.RateLimited(hours = 2),
            FeedError.RateLimited(retryAfter = null) to FeedReportDialog.RateLimited(hours = null),
            FeedError.Suspended to FeedReportDialog.Suspended,
            FeedError.NotFound to FeedReportDialog.NotAvailable,
            FeedError.Unavailable to FeedReportDialog.Failed(SpiralStrings.screen_feed_unavailable_message),
            FeedError.Transport to FeedReportDialog.Failed(SpiralStrings.screen_feed_action_failed_message),
            FeedError.Server(500) to FeedReportDialog.Failed(SpiralStrings.screen_feed_action_failed_server_message),
        )
        for ((error, dialog) in cases) {
            report(FakeFeedService(reportResult = { _, _, _ -> FeedResult.Failure(error) }), FeedReportSubject.Post("p1")) {
                settled().eventSink(FeedReportEvent.SelectReason(FeedReportReason.ChildSafety))
                settled().eventSink(FeedReportEvent.DetailChanged("why"))
                settled().eventSink(FeedReportEvent.Send)
                val refused = settled()
                assertThat(refused.dialog).isEqualTo(dialog)
                assertThat(refused.receipt).isNull()
                assertThat(refused.reason).isEqualTo(FeedReportReason.ChildSafety)
                assertThat(refused.detail).isEqualTo("why")
                assertThat(refused.canSend).isTrue()
                refused.eventSink(FeedReportEvent.DismissDialog)
                assertThat(settled().dialog).isNull()
            }
        }
    }

    // The report outlives the page's composition: a page pushed over it, a rotation

    @Test
    fun `a report on its way when the form leaves composition is still on its way when it comes back, and its answer is kept`() = runTest {
        val answer = CompletableDeferred<FeedResult<FeedReportReceipt>>()
        var calls = 0
        val service = FakeFeedService(reportResult = { _, _, _ ->
            calls++
            answer.await()
        })
        val subject = FeedReportSubject.Post("p1")
        val model = FeedReportModel(subject, service, backgroundScope)
        FeedReportPresenter(subject, model).test {
            Settling(this, this@runTest).apply {
                settled().eventSink(FeedReportEvent.SelectReason(FeedReportReason.Spam))
                settled().eventSink(FeedReportEvent.Send)
                assertThat(settled().isSending).isTrue()
            }
        }
        // Another composition of the same page: Send isn't offered again, and the answer comes to it
        FeedReportPresenter(subject, model).test {
            Settling(this, this@runTest).apply {
                val back = settled()
                assertThat(back.isSending).isTrue()
                assertThat(back.canSend).isFalse()
                answer.complete(FeedResult.Success(receipt))
                assertThat(settled().receipt).isEqualTo(receipt)
            }
        }
        assertThat(calls).isEqualTo(1)
    }

    private suspend fun TestScope.report(service: FakeFeedService, subject: FeedReportSubject, block: suspend Settling<FeedReportState>.() -> Unit) {
        FeedReportPresenter(subject, FeedReportModel(subject, service, backgroundScope)).test { Settling(this, this@report).block() }
    }
}
