/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral.contacts

import io.element.android.libraries.matrix.api.spiral.contacts.PhoneBookEntry
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupAnswer
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupFailure
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupRound
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupStart
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupStep
import io.element.android.libraries.matrix.api.spiral.contacts.SpiralPhoneLookupRules
import io.element.android.libraries.matrix.api.spiral.contacts.StoredContactMatch
import io.element.android.tests.testutils.lambda.lambdaError

/**
 * Rounds whose steps the test gives, in order; no rule of Rust's is copied here. The rules themselves run on a device
 * (`SpiralPhoneLookupVectorsTest`, `ContactMatcherOnDeviceTest`).
 */
class FakeSpiralPhoneLookupRules(
    /** Each round's steps: the first is its start's, each later one the answer to the call before it. */
    private vararg val scripts: List<PhoneLookupStep?>,
    private val isE164Result: (String) -> Boolean = { lambdaError() },
    private val failureResult: (PhoneLookupAnswer) -> PhoneLookupFailure? = { lambdaError() },
    private val refusalResult: (PhoneLookupAnswer) -> PhoneLookupFailure? = { lambdaError() },
) : SpiralPhoneLookupRules {
    val rounds = mutableListOf<FakePhoneLookupRound>()

    override fun round(start: PhoneLookupStart): PhoneLookupRound = FakePhoneLookupRound(start, scripts[rounds.size]).also { rounds += it }

    override fun isE164(number: String): Boolean = isE164Result(number)

    override fun failure(answer: PhoneLookupAnswer): PhoneLookupFailure? = failureResult(answer)

    override fun refusal(status: PhoneLookupAnswer): PhoneLookupFailure? = refusalResult(status)
}

class FakePhoneLookupRound(val start: PhoneLookupStart, steps: List<PhoneLookupStep?>) : PhoneLookupRound {
    /** What a call to the round gave it. */
    sealed interface Given {
        data object Start : Given

        data class Status(val answer: PhoneLookupAnswer) : Given

        data class Book(val entries: List<PhoneBookEntry>, val stored: List<StoredContactMatch>, val cursor: String?) : Given

        data object BookUnreadable : Given

        data class Answer(val batch: Int, val answer: PhoneLookupAnswer) : Given
    }

    private val steps = ArrayDeque(steps)

    /** Every call, in order. */
    val given = mutableListOf<Given>()

    /** The threads the calls came on. */
    val threads = mutableSetOf<String>()
    var isClosed = false
        private set

    override fun start() = next(Given.Start)

    override fun status(answer: PhoneLookupAnswer) = next(Given.Status(answer))

    override fun book(entries: List<PhoneBookEntry>, stored: List<StoredContactMatch>, cursor: String?) = next(Given.Book(entries, stored, cursor))

    override fun bookUnreadable() = next(Given.BookUnreadable)

    override fun answer(batch: Int, answer: PhoneLookupAnswer) = next(Given.Answer(batch, answer))

    override fun close() {
        isClosed = true
    }

    private fun next(call: Given): PhoneLookupStep? {
        check(!isClosed) { "a call to a closed round" }
        given += call
        threads += Thread.currentThread().name
        return steps.removeFirst()
    }
}
