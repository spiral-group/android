/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.age

/**
 * The SDK's one rule on whether the app may open where a law makes the store share people's age range
 * (`spiral-platform::age_gate`, the same for both apps): nothing is added to its answer here. None of its inputs is ever logged, so
 * what could say an age has no `toString` of its own fields.
 */
interface SpiralAgeRule {
    fun check(check: SpiralAgeCheck): SpiralAgeOutcome
}

/** Whether a law on app stores and age applies to the person, as the store says. */
enum class SpiralAgeLaw { Applies, DoesNotApply, Unknown }

/** What the store said of the person's age. It lives in memory only, and no line may hold it: [Shared] prints no bound. */
sealed interface SpiralAgeAnswer {
    /** The store wasn't asked for the age in this check. */
    object NotAsked : SpiralAgeAnswer

    /** The range's bounds in years, as the store gave them. */
    class Shared(val lowerBound: Int?, val upperBound: Int?) : SpiralAgeAnswer

    object NotShared : SpiralAgeAnswer

    object VerificationNeeded : SpiralAgeAnswer

    object Error : SpiralAgeAnswer
}

/** What the person is doing. */
enum class SpiralAgeSituation { CreateAccount, SignIn, SignedIn }

/** What the phone keeps, one for all its accounts: no age, no range. */
sealed interface SpiralAgeRecord {
    /** The store said on [checkedOn] (whole UTC days since 1970) that the person is an adult, under [revision] of the check. */
    class Adult(val checkedOn: Int, val revision: Int) : SpiralAgeRecord

    class Closed(val reason: SpiralAgeClosedReason) : SpiralAgeRecord
}

enum class SpiralAgeClosedReason { Refused, NotShared, VerificationNeeded }

/**
 * @property law with the store's answer, the same reading that the age was asked for with.
 * @property answer [SpiralAgeAnswer.NotAsked] before the store is asked.
 * @property situation where the person is when it runs.
 * @property record what the phone keeps, as the last [SpiralAgeOutcome.keep] gave it.
 * @property nowMillis the clock, since 1970.
 * @property revision this release's age-check revision.
 * @property isCheckAgain the person tapped «Check again» on the closed screen.
 */
class SpiralAgeCheck(
    val law: SpiralAgeLaw,
    val answer: SpiralAgeAnswer,
    val situation: SpiralAgeSituation,
    val record: SpiralAgeRecord?,
    val nowMillis: Long,
    val revision: Int,
    val isCheckAgain: Boolean,
)

/** What the app draws. */
enum class SpiralAgeDecision {
    Allow,

    /** Open though the age isn't known, or is due for a new check: the next launch asks again. */
    AllowForNow,

    AskToShare,
    AskToVerify,

    /** No account is created before the store answers. */
    AskToTryAgain,

    Refuse,
}

/**
 * @property decision while [requestAge] is set it holds only until the store's answer: a launch goes on with it, creating an account and
 * signing in wait for the answer instead.
 * @property keep what the phone keeps from now on, in place of what it kept; `null` for nothing.
 * @property requestAge ask the store for the age now, then check again with its answer.
 */
class SpiralAgeOutcome(
    val decision: SpiralAgeDecision,
    val keep: SpiralAgeRecord?,
    val requestAge: Boolean,
)
