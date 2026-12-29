/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.drafts

import io.element.android.features.spiralpost.api.SpiralPostRawSend
import io.element.android.features.spiralpost.api.SpiralSendNotNowException
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException

/** What a raw send through the resolve sheet came to. */
internal sealed interface SpiralSent {
    data class Sent(val eventId: EventId) : SpiralSent

    /** «Not now» on the sheet, the person's own answer. */
    data object NotNow : SpiralSent

    data class Failed(val cause: Throwable) : SpiralSent
}

/**
 * [attempt] into [room], and on a refusal for a verified user's devices or identity, the person's answer on [sheet] (I6 § 2.2 step 3,
 * § 2.6 step 6, iOS `sendRaw(_:into:over:)`), one user at a time ([askPerUser]): send anyway sets that user aside and asks about the next,
 * sending again after the last; try again sends again as it is; not now ends it quietly. No sheet, a sheet that couldn't be shown, or a
 * refusal naming nobody: the refusal is the failure, which the caller tells the person. At most [MAX_ASKS] rounds of questions for one
 * send.
 */
internal suspend fun sendThroughRefusals(room: BaseRoom, sheet: SpiralSendRefusalSheet?, attempt: suspend () -> Result<EventId>): SpiralSent {
    var asks = 0
    while (true) {
        val result = attempt()
        val failure = result.exceptionOrNull() ?: return SpiralSent.Sent(result.getOrThrow())
        if (!failure.isAskableRefusal()) return SpiralSent.Failed(failure)
        if (sheet == null || asks >= MAX_ASKS) return SpiralSent.Failed(failure)
        asks++
        when (val decision = askPerUser(failure as SpiralRawSendException, room, sheet)) {
            SpiralRefusalDecision.NotNow -> return SpiralSent.NotNow
            SpiralRefusalDecision.Resolved, SpiralRefusalDecision.TryAgain -> Unit
            is SpiralRefusalDecision.Failed -> return SpiralSent.Failed(decision.cause)
        }
    }
}

internal const val MAX_ASKS = 3

/**
 * A post's content sent raw into [room] as `m.room.message`, a refusal for devices or an identity put to [sheet] (the resolve sheet):
 * «Not now» fails it with a [SpiralSendNotNowException]. A draft's send and the catalogue's go this one way.
 */
internal fun refusalRawSend(room: BaseRoom, sheet: SpiralSendRefusalSheet?) = SpiralPostRawSend { content ->
    when (val sent = sendThroughRefusals(room, sheet) { room.spiral.events.sendRaw("m.room.message", content) }) {
        is SpiralSent.Sent -> Result.success(sent.eventId)
        SpiralSent.NotNow -> Result.failure(SpiralSendNotNowException())
        is SpiralSent.Failed -> Result.failure(sent.cause)
    }
}
