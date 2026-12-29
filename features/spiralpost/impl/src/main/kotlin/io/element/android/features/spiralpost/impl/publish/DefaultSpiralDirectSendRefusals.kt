/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.publish

import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.spiralpost.api.SpiralDirectSendRefusals
import io.element.android.features.spiralpost.api.SpiralSendNotNowException
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.features.spiralpost.impl.drafts.MAX_ASKS
import io.element.android.features.spiralpost.impl.drafts.SpiralRefusalDecision
import io.element.android.features.spiralpost.impl.drafts.askPerUser
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.SpiralDirectSendException
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException

/** [SpiralDirectSendRefusals]: the refusal asked about as a raw send's is ([askPerUser]), at most [MAX_ASKS] rounds for one send. */
@ContributesBinding(SessionScope::class)
class DefaultSpiralDirectSendRefusals : SpiralDirectSendRefusals {
    override suspend fun send(room: BaseRoom, sheet: SpiralSendRefusalSheet, attempt: suspend () -> Result<Unit>): Result<Unit> {
        var asks = 0
        while (true) {
            val result = attempt()
            val refusal = result.exceptionOrNull()?.asAskable() ?: return result
            if (asks >= MAX_ASKS) return result
            asks++
            when (val decision = askPerUser(refusal, room, sheet)) {
                SpiralRefusalDecision.NotNow -> return Result.failure(SpiralSendNotNowException())
                SpiralRefusalDecision.Resolved, SpiralRefusalDecision.TryAgain -> Unit
                // A sheet nobody saw, or nobody to name: the refusal is the send's failure; a user who couldn't be set aside, that failure
                is SpiralRefusalDecision.Failed -> return if (decision.cause === refusal) result else Result.failure(decision.cause)
            }
        }
    }
}

/** A direct send's refusal the sheet asks about, as the raw send's it already asks about; null for any other failure. */
private fun Throwable.asAskable(): SpiralRawSendException? = when (this) {
    is SpiralDirectSendException.InsecureDevices -> SpiralRawSendException.InsecureDevices(devices, this)
    is SpiralDirectSendException.IdentityViolations -> SpiralRawSendException.IdentityViolations(userIds, this)
    else -> null
}
