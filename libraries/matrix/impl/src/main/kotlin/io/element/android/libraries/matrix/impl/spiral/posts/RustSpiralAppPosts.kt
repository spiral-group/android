/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.posts

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppActionNotification
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPostReader
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPostSnapshot
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPostSummary
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPosts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralNotifyKind
import io.element.android.libraries.matrix.api.spiral.posts.SpiralParsedAction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPendingWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostTouches
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPreparedWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReadAction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReadEvent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReadVerdict
import io.element.android.libraries.matrix.api.spiral.posts.SpiralRedaction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralResendRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralReturnedWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralTokenBucket
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteOutcome
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteRefusedException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteSummary
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.spiralActionNotification
import org.matrix.rustcomponents.sdk.spiralActionPostId
import org.matrix.rustcomponents.sdk.spiralBuildAction
import org.matrix.rustcomponents.sdk.spiralParseAction
import org.matrix.rustcomponents.sdk.spiralPostArtifactOpens
import org.matrix.rustcomponents.sdk.spiralPostWriteBucket
import org.matrix.rustcomponents.sdk.spiralRedaction
import org.matrix.rustcomponents.sdk.spiralWriteSendBoundS
import org.matrix.rustcomponents.sdk.SpiralAppActionNotification as RustSpiralAppActionNotification
import org.matrix.rustcomponents.sdk.SpiralAppPostSnapshot as RustSpiralAppPostSnapshot
import org.matrix.rustcomponents.sdk.SpiralAppPostState as RustSpiralAppPostState
import org.matrix.rustcomponents.sdk.SpiralAppPostSummary as RustSpiralAppPostSummary
import org.matrix.rustcomponents.sdk.SpiralNotifyKind as RustSpiralNotifyKind
import org.matrix.rustcomponents.sdk.SpiralParsedAction as RustSpiralParsedAction
import org.matrix.rustcomponents.sdk.SpiralPendingWrite as RustSpiralPendingWrite
import org.matrix.rustcomponents.sdk.SpiralPostTouches as RustSpiralPostTouches
import org.matrix.rustcomponents.sdk.SpiralReadAction as RustSpiralReadAction
import org.matrix.rustcomponents.sdk.SpiralReadEvent as RustSpiralReadEvent
import org.matrix.rustcomponents.sdk.SpiralReadVerdict as RustSpiralReadVerdict
import org.matrix.rustcomponents.sdk.SpiralResendRefusal as RustSpiralResendRefusal
import org.matrix.rustcomponents.sdk.SpiralTokenBucket as RustSpiralTokenBucket
import org.matrix.rustcomponents.sdk.SpiralWriteOutcome as RustSpiralWriteOutcome
import org.matrix.rustcomponents.sdk.SpiralWriteRefusal as RustSpiralWriteRefusal

/**
 * The SDK's fold (`spiral_app_state`). Folding is CPU work: [CoroutineDispatchers.computation]. A panic in the SDK comes out as an
 * exception, and so as a failure, never as "no action". Text a post wrote (an operation, a summary) is made well formed before it
 * crosses ([wellFormed]).
 */
@ContributesBinding(AppScope::class)
class RustSpiralAppPosts(
    dispatchers: CoroutineDispatchers,
) : SpiralAppPosts {
    private val dispatcher = dispatchers.computation

    override suspend fun newPostReader(postEventId: EventId, ownUserId: UserId): SpiralAppPostReader = withContext(dispatcher) {
        RustSpiralAppPostReader(RustSpiralAppPostState(postEventId.value, ownUserId.value), dispatcher)
    }

    override suspend fun parseAction(rawEvent: String, postEventId: EventId): Result<SpiralParsedAction?> = call {
        spiralParseAction(rawEvent, postEventId.value)?.map()
    }

    override suspend fun actionNotification(rawEvent: String, receiverId: UserId, language: String): Result<SpiralAppActionNotification?> = call {
        spiralActionNotification(rawEvent, receiverId.value, language)?.map()
    }

    override suspend fun redaction(rawEvent: String): Result<SpiralRedaction?> = call {
        spiralRedaction(rawEvent)?.let { SpiralRedaction(eventId = it.eventId, isAction = it.isAction) }
    }

    override suspend fun actionPostId(rawEvent: String): Result<String?> = call { spiralActionPostId(rawEvent) }

    override suspend fun buildAction(
        postEventId: EventId,
        opJson: String,
        seq: Long,
        summaryJson: String?,
        mentions: List<String>,
    ): Result<String> = call {
        refusing { spiralBuildAction(postEventId.value, opJson.wellFormed(), seq.toFfiSeq(min = 1), summaryJson?.wellFormed(), mentions) }
    }

    override fun artifactOpens(byteCount: Long): Boolean = byteCount >= 0 && spiralPostArtifactOpens(byteCount.toULong())

    override fun postWriteBucket(): SpiralTokenBucket = RustTokenBucket(spiralPostWriteBucket())

    override fun newPostTouches(): SpiralPostTouches = RustPostTouches(RustSpiralPostTouches())

    override fun writeSendBoundSeconds(): Double = spiralWriteSendBoundS()

    private suspend fun <T> call(block: () -> T): Result<T> = withContext(dispatcher) { runCatchingExceptions(block) }
}

/** The crate's bucket; its native memory goes with the object (the bindings' cleaner). */
private class RustTokenBucket(private val inner: RustSpiralTokenBucket) : SpiralTokenBucket {
    override fun take(atSeconds: Double): Boolean = inner.take(atSeconds)
}

/** The crate's touches; its native memory goes with the object (the bindings' cleaner). */
private class RustPostTouches(private val inner: RustSpiralPostTouches) : SpiralPostTouches {
    override fun record(atSeconds: Double) = inner.record(atSeconds)

    override fun revoke() = inner.revoke()

    override fun viewerClosed(atSeconds: Double) = inner.viewerClosed(atSeconds)

    override fun isRecent(atSeconds: Double): Boolean = inner.isRecent(atSeconds)

    override fun consumeForExpand(atSeconds: Double): Boolean = inner.consumeForExpand(atSeconds)

    override fun allowsHaptic(atSeconds: Double): Boolean = inner.allowsHaptic(atSeconds)
}

/** Writes on the way as the FFI takes them; a `seq` it can't carry is one no reader takes, so the fold's own refusal. */
private fun List<SpiralPendingWrite>.toFfi() = map { it.toFfi() }

private fun SpiralPendingWrite.toFfi() = RustSpiralPendingWrite(
    opJson = opJson.wellFormed(),
    seq = seq.toFfiSeq(min = 1),
    isResend = isResend,
    transactionId = transactionId,
    mentions = mentions,
    answers = answers,
)

/** A seq the FFI can carry; past it, none any reader takes, so the fold's own refusal. */
private fun Long.toFfiSeq(min: Long): UInt =
    takeIf { it in min..UInt.MAX_VALUE.toLong() }?.toUInt() ?: throw SpiralWriteRefusedException(SpiralWriteRefusal.SequenceExhausted)

/** The fold's refusal as the app's, so a caller tells it from an SDK failure. */
internal inline fun <T> refusing(block: () -> T): T = try {
    block()
} catch (e: RustSpiralWriteRefusal) {
    throw SpiralWriteRefusedException(e.map(), e)
}

internal fun RustSpiralWriteRefusal.map() = when (this) {
    is RustSpiralWriteRefusal.NotAnOperation -> SpiralWriteRefusal.NotAnOperation
    is RustSpiralWriteRefusal.NotOwner -> SpiralWriteRefusal.NotOwner
    is RustSpiralWriteRefusal.StateTooLarge -> SpiralWriteRefusal.StateTooLarge
    is RustSpiralWriteRefusal.TooManyActions -> SpiralWriteRefusal.TooManyActions
    is RustSpiralWriteRefusal.SequenceExhausted -> SpiralWriteRefusal.SequenceExhausted
    is RustSpiralWriteRefusal.NotASummary -> SpiralWriteRefusal.NotASummary
    is RustSpiralWriteRefusal.ActionTooLarge -> SpiralWriteRefusal.ActionTooLarge
}

internal class RustSpiralAppPostReader(
    private val inner: RustSpiralAppPostState,
    private val dispatcher: CoroutineDispatcher,
) : SpiralAppPostReader {
    override suspend fun absorb(rawEvents: List<String>): Result<Boolean> = call { inner.absorb(rawEvents) }

    override suspend fun snapshot(language: String): Result<SpiralAppPostSnapshot> = call { inner.snapshot(language).map() }

    override suspend fun writeSummary(
        summaryJson: String?,
        touched: Boolean,
        joined: List<String>,
        pending: List<SpiralPendingWrite>,
    ): Result<SpiralWriteSummary> = call {
        val writes = pending.toFfi()
        refusing { inner.writeSummary(summaryJson?.wellFormed(), touched, joined, writes) }.let {
            SpiralWriteSummary(summaryJson = it.summaryJson, mentions = it.mentions, answers = it.answers)
        }
    }

    override suspend fun prepareWrite(opJson: String, pending: List<SpiralPendingWrite>): Result<SpiralPreparedWrite> = call {
        val writes = pending.toFfi()
        refusing { inner.prepareWrite(opJson.wellFormed(), writes) }.let {
            SpiralPreparedWrite(echoStateJson = it.echoStateJson, seq = it.seq.toLong(), transactionId = it.transactionId)
        }
    }

    override suspend fun echoState(pending: List<SpiralPendingWrite>): Result<String> = call {
        val writes = pending.toFfi()
        refusing { inner.echoState(writes) }
    }

    override suspend fun settleOwnWrite(eventId: String, write: SpiralPendingWrite, pending: List<SpiralPendingWrite>): Result<SpiralWriteOutcome> =
        call {
            val written = write.toFfi()
            val writes = pending.toFfi()
            refusing { inner.settleOwnWrite(eventId, written, writes) }.map()
        }

    override suspend fun settleReturnedWrite(write: SpiralPendingWrite, pending: List<SpiralPendingWrite>): Result<SpiralReturnedWrite?> = call {
        val written = write.toFfi()
        val writes = pending.toFfi()
        refusing { inner.settleReturnedWrite(written, writes) }?.let {
            SpiralReturnedWrite(eventId = it.eventId, outcome = it.outcome.map())
        }
    }

    override suspend fun nextRead(nowSeconds: Double, event: SpiralReadEvent): Result<SpiralReadAction> = call {
        inner.nextRead(nowSeconds, event.toFfi()).map()
    }

    override suspend fun readVerdict(): Result<SpiralReadVerdict> = call {
        when (inner.readVerdict()) {
            RustSpiralReadVerdict.NOT_READ -> SpiralReadVerdict.NotRead
            RustSpiralReadVerdict.FAILED -> SpiralReadVerdict.Failed
            RustSpiralReadVerdict.READ -> SpiralReadVerdict.Read
        }
    }

    override fun close() = inner.destroy()

    private suspend fun <T> call(block: () -> T): Result<T> = withContext(dispatcher) { runCatchingExceptions(block) }
}

internal fun RustSpiralWriteOutcome.map(): SpiralWriteOutcome = when (this) {
    RustSpiralWriteOutcome.Landed -> SpiralWriteOutcome.Landed
    RustSpiralWriteOutcome.Gone -> SpiralWriteOutcome.Gone
    is RustSpiralWriteOutcome.Resend -> SpiralWriteOutcome.Resend(
        write = SpiralPendingWrite(
            opJson = write.opJson,
            seq = write.seq.toLong(),
            transactionId = write.transactionId,
            isResend = write.isResend,
            mentions = write.mentions,
            answers = write.answers,
        ),
        echoStateJson = echoStateJson,
        contentJson = contentJson,
        redactEventId = redactEventId,
    )
    is RustSpiralWriteOutcome.Refused -> SpiralWriteOutcome.Refused(reason = reason.map(), redactEventId = redactEventId)
    is RustSpiralWriteOutcome.Superseded -> SpiralWriteOutcome.Superseded(redactEventId = redactEventId)
    is RustSpiralWriteOutcome.Duplicate -> SpiralWriteOutcome.Duplicate(redactEventId = redactEventId)
}

private fun RustSpiralResendRefusal.map() = when (this) {
    RustSpiralResendRefusal.ALREADY_RESENT -> SpiralResendRefusal.AlreadyResent
    RustSpiralResendRefusal.WOULD_OVERWRITE -> SpiralResendRefusal.WouldOverwrite
    RustSpiralResendRefusal.NOT_OWNER -> SpiralResendRefusal.NotOwner
    RustSpiralResendRefusal.TOO_MANY_ACTIONS -> SpiralResendRefusal.TooManyActions
    RustSpiralResendRefusal.STATE_TOO_LARGE -> SpiralResendRefusal.StateTooLarge
    RustSpiralResendRefusal.SEQUENCE_EXHAUSTED -> SpiralResendRefusal.SequenceExhausted
    RustSpiralResendRefusal.ACTION_TOO_LARGE -> SpiralResendRefusal.ActionTooLarge
}

private fun SpiralReadEvent.toFfi() = when (this) {
    SpiralReadEvent.Shown -> RustSpiralReadEvent.SHOWN
    SpiralReadEvent.Hidden -> RustSpiralReadEvent.HIDDEN
    SpiralReadEvent.RefreshRequested -> RustSpiralReadEvent.REFRESH_REQUESTED
    SpiralReadEvent.LiveAbsorbed -> RustSpiralReadEvent.LIVE_ABSORBED
    SpiralReadEvent.PersonAsked -> RustSpiralReadEvent.PERSON_ASKED
    SpiralReadEvent.ReadSucceeded -> RustSpiralReadEvent.READ_SUCCEEDED
    SpiralReadEvent.ReadFailed -> RustSpiralReadEvent.READ_FAILED
    SpiralReadEvent.Due -> RustSpiralReadEvent.DUE
}

private fun RustSpiralReadAction.map(): SpiralReadAction = when (this) {
    RustSpiralReadAction.ReadNow -> SpiralReadAction.ReadNow
    RustSpiralReadAction.Idle -> SpiralReadAction.Idle
    is RustSpiralReadAction.WakeAt -> SpiralReadAction.WakeAt(atS)
}

internal fun RustSpiralAppPostSnapshot.map() = SpiralAppPostSnapshot(
    stateJson = stateJson,
    highestSeq = highestSeq.toLong(),
    missingSeqs = missingSeqs.map { it.toLong() },
    isReady = isReady,
    knownCount = knownCount.toInt(),
    redactedCount = redactedCount.toInt(),
    isTruncated = isTruncated,
    wantsReading = wantsReading,
    isOverBudget = isOverBudget,
    skipped = skipped,
    refused = refused,
    awaitingReply = awaitingReply,
    newestTs = newestTs.toLong(),
    summary = summary?.map(),
)

private fun RustSpiralAppPostSummary.map() = SpiralAppPostSummary(
    line = line,
    countdownToMs = countdownToMs,
    notify = notify,
    notifyUsers = notifyUsers,
    notifyKind = notifyKind,
    writer = writer,
)

internal fun RustSpiralParsedAction.map() = SpiralParsedAction(
    eventId = eventId,
    sender = sender,
    originServerTs = originServerTs.toLong(),
    seq = seq.toLong(),
    opJson = opJson,
    hasState = hasState,
    mentions = mentions,
    transactionId = transactionId,
)

internal fun RustSpiralAppActionNotification.map() = SpiralAppActionNotification(
    kind = when (kind) {
        RustSpiralNotifyKind.TURN -> SpiralNotifyKind.Turn
        RustSpiralNotifyKind.CHALLENGE -> SpiralNotifyKind.Challenge
        RustSpiralNotifyKind.RECORD -> SpiralNotifyKind.Record
        RustSpiralNotifyKind.RESULT -> SpiralNotifyKind.Result
        RustSpiralNotifyKind.MENTION -> SpiralNotifyKind.Mention
    },
    line = line,
    postEventId = postEventId,
)
