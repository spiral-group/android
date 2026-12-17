/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral.posts

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppActionNotification
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPostReader
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPostSnapshot
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPostSummary
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPosts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralParsedAction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPendingWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostTouches
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPreparedWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReadAction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReadEvent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReadVerdict
import io.element.android.libraries.matrix.api.spiral.posts.SpiralRedaction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReturnedWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralTokenBucket
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteOutcome
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteSummary
import io.element.android.tests.testutils.lambda.lambdaError

class FakeSpiralAppPosts(
    private val newPostReaderResult: (EventId, UserId) -> SpiralAppPostReader = { _, _ -> lambdaError() },
    private val parseActionResult: (String, EventId) -> Result<SpiralParsedAction?> = { _, _ -> lambdaError() },
    private val actionNotificationResult: (String, UserId, String) -> Result<SpiralAppActionNotification?> = { _, _, _ -> lambdaError() },
    private val redactionResult: (String) -> Result<SpiralRedaction?> = { lambdaError() },
    private val actionPostIdResult: (String) -> Result<String?> = { lambdaError() },
    private val buildActionResult: (EventId, String, Long, String?, List<String>) -> Result<String> = { _, _, _, _, _ -> lambdaError() },
    private val artifactOpensResult: (Long) -> Boolean = { lambdaError() },
    private val postWriteBucketResult: () -> SpiralTokenBucket = { SpiralTokenBucket { true } },
    private val newPostTouchesResult: () -> SpiralPostTouches = { FakeSpiralPostTouches() },
    private val writeSendBoundSecondsResult: () -> Double = { 29.0 },
) : SpiralAppPosts {
    override suspend fun newPostReader(postEventId: EventId, ownUserId: UserId): SpiralAppPostReader = newPostReaderResult(postEventId, ownUserId)

    override suspend fun parseAction(rawEvent: String, postEventId: EventId) = parseActionResult(rawEvent, postEventId)

    override suspend fun actionNotification(rawEvent: String, receiverId: UserId, language: String) =
        actionNotificationResult(rawEvent, receiverId, language)

    override suspend fun redaction(rawEvent: String) = redactionResult(rawEvent)

    override suspend fun actionPostId(rawEvent: String) = actionPostIdResult(rawEvent)

    override suspend fun buildAction(postEventId: EventId, opJson: String, seq: Long, summaryJson: String?, mentions: List<String>) =
        buildActionResult(postEventId, opJson, seq, summaryJson, mentions)

    override fun artifactOpens(byteCount: Long) = artifactOpensResult(byteCount)

    override fun postWriteBucket() = postWriteBucketResult()

    override fun newPostTouches() = newPostTouchesResult()

    override fun writeSendBoundSeconds() = writeSendBoundSecondsResult()
}

/**
 * A fake [SpiralAppPostReader]: records what it absorbs and what it is told; its answers come from the lambdas. Its schedule, unless a
 * test gives one, reads whenever it is asked and no read is in flight, and never on its own: the real rules are the SDK's, run on a
 * device by the read-schedule vectors.
 */
class FakeSpiralAppPostReader(
    private val absorbResult: (List<String>) -> Result<Boolean> = { Result.success(true) },
    private val snapshotResult: (String) -> Result<SpiralAppPostSnapshot> = { Result.success(aSpiralAppPostSnapshot()) },
    private val writeSummaryResult: (String?, Boolean, List<String>, List<SpiralPendingWrite>) -> Result<SpiralWriteSummary> =
        { summary, _, _, _ -> Result.success(SpiralWriteSummary(summaryJson = summary, mentions = emptyList(), answers = emptyList())) },
    private val prepareWriteResult: (String, List<SpiralPendingWrite>) -> Result<SpiralPreparedWrite> = { _, _ -> lambdaError() },
    private val echoStateResult: (List<SpiralPendingWrite>) -> Result<String> = { lambdaError() },
    private val settleOwnWriteResult: (String, SpiralPendingWrite, List<SpiralPendingWrite>) -> Result<SpiralWriteOutcome> =
        { _, _, _ -> Result.success(SpiralWriteOutcome.Landed) },
    private val settleReturnedWriteResult: (SpiralPendingWrite, List<SpiralPendingWrite>) -> Result<SpiralReturnedWrite?> =
        { _, _ -> Result.success(null) },
    private val nextReadResult: ((Double, SpiralReadEvent) -> Result<SpiralReadAction>)? = null,
) : SpiralAppPostReader {
    val absorbed = mutableListOf<List<String>>()

    /** What the schedule was told, in order, with the time. */
    val told = mutableListOf<Pair<Double, SpiralReadEvent>>()

    /** What [settleOwnWrite] was asked, in order: the event id, the write and the others on the way. */
    val settled = mutableListOf<Triple<String, SpiralPendingWrite, List<SpiralPendingWrite>>>()

    private var isReading = false
    private var verdict = SpiralReadVerdict.NotRead
    var isClosed = false
        private set

    override suspend fun absorb(rawEvents: List<String>): Result<Boolean> {
        absorbed += rawEvents
        return absorbResult(rawEvents)
    }

    override suspend fun snapshot(language: String) = snapshotResult(language)

    /** What [writeSummary] was asked, in order: the summary, whether touched, the joined people and the writes on the way. */
    val summaries = mutableListOf<WriteSummaryCall>()

    override suspend fun writeSummary(
        summaryJson: String?,
        touched: Boolean,
        joined: List<String>,
        pending: List<SpiralPendingWrite>,
    ): Result<SpiralWriteSummary> {
        summaries += WriteSummaryCall(summaryJson, touched, joined, pending)
        return writeSummaryResult(summaryJson, touched, joined, pending)
    }

    override suspend fun prepareWrite(opJson: String, pending: List<SpiralPendingWrite>) = prepareWriteResult(opJson, pending)

    override suspend fun echoState(pending: List<SpiralPendingWrite>) = echoStateResult(pending)

    override suspend fun settleOwnWrite(eventId: String, write: SpiralPendingWrite, pending: List<SpiralPendingWrite>): Result<SpiralWriteOutcome> {
        settled += Triple(eventId, write, pending)
        return settleOwnWriteResult(eventId, write, pending)
    }

    /** What [settleReturnedWrite] was asked, in order: the write and the others on the way. */
    val returned = mutableListOf<Pair<SpiralPendingWrite, List<SpiralPendingWrite>>>()

    override suspend fun settleReturnedWrite(write: SpiralPendingWrite, pending: List<SpiralPendingWrite>): Result<SpiralReturnedWrite?> {
        returned += write to pending
        return settleReturnedWriteResult(write, pending)
    }

    override suspend fun nextRead(nowSeconds: Double, event: SpiralReadEvent): Result<SpiralReadAction> {
        told += nowSeconds to event
        when (event) {
            SpiralReadEvent.ReadSucceeded -> verdict = SpiralReadVerdict.Read
            SpiralReadEvent.ReadFailed -> if (verdict != SpiralReadVerdict.Read) verdict = SpiralReadVerdict.Failed
            else -> Unit
        }
        nextReadResult?.let { return it(nowSeconds, event) }
        return Result.success(
            when (event) {
                SpiralReadEvent.ReadSucceeded, SpiralReadEvent.ReadFailed -> {
                    isReading = false
                    SpiralReadAction.Idle
                }
                SpiralReadEvent.Hidden, SpiralReadEvent.Due -> SpiralReadAction.Idle
                else -> if (isReading) {
                    SpiralReadAction.Idle
                } else {
                    isReading = true
                    SpiralReadAction.ReadNow
                }
            }
        )
    }

    override suspend fun readVerdict(): Result<SpiralReadVerdict> = Result.success(verdict)

    override fun close() {
        isClosed = true
    }
}

fun aSpiralAppPostSnapshot(
    stateJson: String = "{}",
    knownCount: Int = 0,
    missingSeqs: List<Long> = emptyList(),
    isReady: Boolean = missingSeqs.isEmpty(),
    wantsReading: Boolean = false,
    summary: SpiralAppPostSummary? = null,
    awaitingReply: List<String> = emptyList(),
    newestTs: Long = 0,
    highestSeq: Long = knownCount.toLong(),
) = SpiralAppPostSnapshot(
    stateJson = stateJson,
    highestSeq = highestSeq,
    missingSeqs = missingSeqs,
    isReady = isReady,
    knownCount = knownCount,
    redactedCount = 0,
    isTruncated = false,
    wantsReading = wantsReading,
    isOverBudget = false,
    skipped = emptyList(),
    refused = emptyList(),
    awaitingReply = awaitingReply,
    newestTs = newestTs,
    summary = summary,
)

fun aSpiralAppPostSummary(
    line: String? = "Your move",
    countdownToMs: Long? = null,
    writer: String = "@alice:server.org",
) = SpiralAppPostSummary(
    line = line,
    countdownToMs = countdownToMs,
    notify = null,
    notifyUsers = emptyList(),
    notifyKind = null,
    writer = writer,
)

/** One [FakeSpiralAppPostReader.writeSummary] call. */
data class WriteSummaryCall(val summaryJson: String?, val touched: Boolean, val joined: List<String>, val pending: List<SpiralPendingWrite>)
