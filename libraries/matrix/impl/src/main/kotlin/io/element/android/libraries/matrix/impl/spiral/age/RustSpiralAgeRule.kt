/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.age

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeAnswer
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeCheck
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeClosedReason
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeDecision
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeLaw
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeOutcome
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeRecord
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeRule
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeSituation
import org.matrix.rustcomponents.sdk.spiralAgeCheck
import org.matrix.rustcomponents.sdk.SpiralAgeAnswer as RustSpiralAgeAnswer
import org.matrix.rustcomponents.sdk.SpiralAgeCheck as RustSpiralAgeCheck
import org.matrix.rustcomponents.sdk.SpiralAgeClosedReason as RustSpiralAgeClosedReason
import org.matrix.rustcomponents.sdk.SpiralAgeDecision as RustSpiralAgeDecision
import org.matrix.rustcomponents.sdk.SpiralAgeLaw as RustSpiralAgeLaw
import org.matrix.rustcomponents.sdk.SpiralAgeRecord as RustSpiralAgeRecord
import org.matrix.rustcomponents.sdk.SpiralAgeSituation as RustSpiralAgeSituation

/** The SDK's age rule, mapped. The generated types print their fields, so they stay in this file and are never logged. */
@ContributesBinding(AppScope::class)
class RustSpiralAgeRule : SpiralAgeRule {
    override fun check(check: SpiralAgeCheck): SpiralAgeOutcome {
        val outcome = spiralAgeCheck(
            RustSpiralAgeCheck(
                law = check.law.toFfi(),
                answer = check.answer.toFfi(),
                situation = check.situation.toFfi(),
                record = check.record?.toFfi(),
                nowMs = check.nowMillis.toULong(),
                revision = check.revision.toUInt(),
                isCheckAgain = check.isCheckAgain,
            )
        )
        return SpiralAgeOutcome(
            decision = outcome.decision.map(),
            keep = outcome.keep?.map(),
            requestAge = outcome.requestAge,
        )
    }
}

private fun SpiralAgeLaw.toFfi() = when (this) {
    SpiralAgeLaw.Applies -> RustSpiralAgeLaw.APPLIES
    SpiralAgeLaw.DoesNotApply -> RustSpiralAgeLaw.DOES_NOT_APPLY
    SpiralAgeLaw.Unknown -> RustSpiralAgeLaw.UNKNOWN
}

private fun SpiralAgeAnswer.toFfi() = when (this) {
    SpiralAgeAnswer.NotAsked -> RustSpiralAgeAnswer.NotAsked
    is SpiralAgeAnswer.Shared -> RustSpiralAgeAnswer.Shared(lowerBound, upperBound)
    SpiralAgeAnswer.NotShared -> RustSpiralAgeAnswer.NotShared
    SpiralAgeAnswer.VerificationNeeded -> RustSpiralAgeAnswer.VerificationNeeded
    SpiralAgeAnswer.Error -> RustSpiralAgeAnswer.Error
}

private fun SpiralAgeSituation.toFfi() = when (this) {
    SpiralAgeSituation.CreateAccount -> RustSpiralAgeSituation.CREATE_ACCOUNT
    SpiralAgeSituation.SignIn -> RustSpiralAgeSituation.SIGN_IN
    SpiralAgeSituation.SignedIn -> RustSpiralAgeSituation.SIGNED_IN
}

private fun SpiralAgeRecord.toFfi() = when (this) {
    is SpiralAgeRecord.Adult -> RustSpiralAgeRecord.Adult(checkedOn.toUInt(), revision.toUInt())
    is SpiralAgeRecord.Closed -> RustSpiralAgeRecord.Closed(
        when (reason) {
            SpiralAgeClosedReason.Refused -> RustSpiralAgeClosedReason.REFUSED
            SpiralAgeClosedReason.NotShared -> RustSpiralAgeClosedReason.NOT_SHARED
            SpiralAgeClosedReason.VerificationNeeded -> RustSpiralAgeClosedReason.VERIFICATION_NEEDED
        }
    )
}

private fun RustSpiralAgeRecord.map() = when (this) {
    is RustSpiralAgeRecord.Adult -> SpiralAgeRecord.Adult(checkedOn.toInt(), revision.toInt())
    is RustSpiralAgeRecord.Closed -> SpiralAgeRecord.Closed(
        when (reason) {
            RustSpiralAgeClosedReason.REFUSED -> SpiralAgeClosedReason.Refused
            RustSpiralAgeClosedReason.NOT_SHARED -> SpiralAgeClosedReason.NotShared
            RustSpiralAgeClosedReason.VERIFICATION_NEEDED -> SpiralAgeClosedReason.VerificationNeeded
        }
    )
}

private fun RustSpiralAgeDecision.map() = when (this) {
    RustSpiralAgeDecision.ALLOW -> SpiralAgeDecision.Allow
    RustSpiralAgeDecision.ALLOW_FOR_NOW -> SpiralAgeDecision.AllowForNow
    RustSpiralAgeDecision.ASK_TO_SHARE -> SpiralAgeDecision.AskToShare
    RustSpiralAgeDecision.ASK_TO_VERIFY -> SpiralAgeDecision.AskToVerify
    RustSpiralAgeDecision.ASK_TO_TRY_AGAIN -> SpiralAgeDecision.AskToTryAgain
    RustSpiralAgeDecision.REFUSE -> SpiralAgeDecision.Refuse
}
