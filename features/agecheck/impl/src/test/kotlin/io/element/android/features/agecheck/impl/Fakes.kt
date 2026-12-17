/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl

import android.app.Activity
import io.element.android.features.agecheck.api.AgeStore
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeAnswer
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeCheck
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeDecision
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeLaw
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeOutcome
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeRecord
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeRule
import kotlinx.coroutines.flow.MutableStateFlow

/** Says what the test tells it to: the rule itself is the SDK's, and its vectors run on a device (`SpiralAgeGateVectorsTest`). */
class FakeSpiralAgeRule(private val outcome: (SpiralAgeCheck) -> SpiralAgeOutcome) : SpiralAgeRule {
    val checks = mutableListOf<SpiralAgeCheck>()

    override fun check(check: SpiralAgeCheck): SpiralAgeOutcome {
        checks += check
        return outcome(check)
    }
}

class FakeAgeStore(
    private val lawResult: suspend () -> SpiralAgeLaw = { SpiralAgeLaw.Applies },
    private val ageResult: suspend () -> SpiralAgeAnswer = { SpiralAgeAnswer.Error },
) : AgeStore {
    var lawCalls = 0
    var ageCalls = 0

    override suspend fun law(): SpiralAgeLaw {
        lawCalls++
        return lawResult()
    }

    override suspend fun age(activity: Activity): SpiralAgeAnswer {
        ageCalls++
        return ageResult()
    }
}

class InMemoryAgeRecordStore(initial: SpiralAgeRecord? = null) : AgeRecordStore {
    override val record = MutableStateFlow(initial)

    override suspend fun keep(record: SpiralAgeRecord?) {
        this.record.value = record
    }
}

/** Asks for the age on the first call, and gives [afterwards] to its answer. */
fun aRuleThatAsks(
    meanwhile: SpiralAgeDecision = SpiralAgeDecision.AllowForNow,
    afterwards: (SpiralAgeCheck) -> SpiralAgeOutcome,
) = FakeSpiralAgeRule {
    if (it.answer == SpiralAgeAnswer.NotAsked) SpiralAgeOutcome(meanwhile, it.record, requestAge = true) else afterwards(it)
}
