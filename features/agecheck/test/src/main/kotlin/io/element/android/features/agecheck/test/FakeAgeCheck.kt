/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.test

import io.element.android.features.agecheck.api.AgeCheck
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeDecision
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeSituation

/** Everyone is let in, unless told otherwise. */
class FakeAgeCheck(
    private val checkAgainResult: suspend () -> Boolean = { true },
    private val checkResult: suspend (SpiralAgeSituation) -> SpiralAgeDecision = { SpiralAgeDecision.Allow },
) : AgeCheck {
    val checks = mutableListOf<SpiralAgeSituation>()

    override suspend fun check(situation: SpiralAgeSituation): SpiralAgeDecision {
        checks += situation
        return checkResult(situation)
    }

    override suspend fun checkAgain(): Boolean = checkAgainResult()
}
