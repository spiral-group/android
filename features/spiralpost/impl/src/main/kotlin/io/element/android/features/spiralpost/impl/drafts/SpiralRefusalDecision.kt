/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.drafts

import io.element.android.features.spiralpost.api.SpiralRefusalAnswer
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException

/** What the person decided about a raw send encryption refused for verified users' devices or identities. */
internal sealed interface SpiralRefusalDecision {
    /** Every user named was set aside, one by one: send again. */
    data object Resolved : SpiralRefusalDecision

    /** Send again as it is, with what was set aside so far. */
    data object TryAgain : SpiralRefusalDecision

    /** The person's «not now»: nothing more is set aside, nothing is sent. */
    data object NotNow : SpiralRefusalDecision

    /** A user couldn't be set aside, or the person decided nothing: no one to name, or the sheet couldn't be shown. */
    data class Failed(val cause: Throwable) : SpiralRefusalDecision
}

/** Whether [this] is a refusal the resolve sheet answers. */
internal fun Throwable?.isAskableRefusal(): Boolean =
    this is SpiralRawSendException.InsecureDevices || this is SpiralRawSendException.IdentityViolations

/**
 * Asks about [refusal] one user at a time, as iOS's `RawSendResolution` does: the sheet names that user, «send anyway» sets aside that
 * user's devices or identity only, and the next one is asked; the send goes again once the last one agreed. «Not now» at any of them sets
 * nothing more aside, so one tap never resolves a user the sheet didn't name. A refusal naming nobody, or a sheet that couldn't be shown,
 * is [SpiralRefusalDecision.Failed] with [refusal]: the person decided nothing.
 */
internal suspend fun askPerUser(refusal: SpiralRawSendException, room: BaseRoom, sheet: SpiralSendRefusalSheet): SpiralRefusalDecision {
    val parts = refusal.perUser()
    // Nobody to name: the person decided nothing, so the send failed (agreed with iOS 2026-12-10)
    if (parts.isEmpty()) return SpiralRefusalDecision.Failed(refusal)
    // One asker at a time on the room's sheet: another's «finished» never drops this one's question
    return sheet.alone {
        try {
            for (part in parts) {
                when (sheet.ask(part, room)) {
                    SpiralRefusalAnswer.NotNow -> return@alone SpiralRefusalDecision.NotNow
                    // The person never saw the question: a failure they are told about, not their «not now»
                    SpiralRefusalAnswer.NotShown -> return@alone SpiralRefusalDecision.Failed(refusal)
                    SpiralRefusalAnswer.TryAgain -> return@alone SpiralRefusalDecision.TryAgain
                    SpiralRefusalAnswer.SendAnyway -> resolve(part, room).onFailure { return@alone SpiralRefusalDecision.Failed(it) }
                }
            }
            SpiralRefusalDecision.Resolved
        } finally {
            // The sheet stayed up from one user to the next: it goes now
            sheet.finished()
        }
    }
}

/** One refusal per user it names, in its order: the sheet names one user at a time. */
internal fun SpiralRawSendException.perUser(): List<SpiralRawSendException> = when (this) {
    is SpiralRawSendException.InsecureDevices -> devices.map { (user, ids) -> SpiralRawSendException.InsecureDevices(mapOf(user to ids), this) }
    is SpiralRawSendException.IdentityViolations -> userIds.map { SpiralRawSendException.IdentityViolations(listOf(it), this) }
    is SpiralRawSendException.CrossVerificationRequired, is SpiralRawSendException.MaybeSent, is SpiralRawSendException.Other -> emptyList()
}

/** Sets aside what [part] names: its user's devices, or its user's verification. */
internal suspend fun resolve(part: SpiralRawSendException, room: BaseRoom): Result<Unit> = when (part) {
    is SpiralRawSendException.InsecureDevices -> room.spiral.events.ignoreDeviceTrust(part.devices)
    is SpiralRawSendException.IdentityViolations -> room.spiral.events.withdrawVerification(part.userIds)
    is SpiralRawSendException.CrossVerificationRequired, is SpiralRawSendException.MaybeSent, is SpiralRawSendException.Other -> Result.failure(part)
}
