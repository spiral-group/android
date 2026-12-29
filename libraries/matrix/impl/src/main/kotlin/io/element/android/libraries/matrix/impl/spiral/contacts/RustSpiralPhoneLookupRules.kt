/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.contacts

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.spiral.contacts.ContactStoreChange
import io.element.android.libraries.matrix.api.spiral.contacts.NewContactMatch
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneBookEntry
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupAnswer
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupFailure
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupOutcome
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupReason
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupResult
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupRound
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupStart
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupStep
import io.element.android.libraries.matrix.api.spiral.contacts.SpiralPhoneLookupRules
import io.element.android.libraries.matrix.api.spiral.contacts.StoredContactMatch
import org.matrix.rustcomponents.sdk.SpiralContactStoreChange
import org.matrix.rustcomponents.sdk.SpiralPhoneBookEntry
import org.matrix.rustcomponents.sdk.SpiralPhoneLookupAnswer
import org.matrix.rustcomponents.sdk.SpiralPhoneLookupFailure
import org.matrix.rustcomponents.sdk.SpiralPhoneLookupOutcome
import org.matrix.rustcomponents.sdk.SpiralPhoneLookupReason
import org.matrix.rustcomponents.sdk.SpiralPhoneLookupResult
import org.matrix.rustcomponents.sdk.SpiralPhoneLookupRound
import org.matrix.rustcomponents.sdk.SpiralPhoneLookupStart
import org.matrix.rustcomponents.sdk.SpiralPhoneLookupStep
import org.matrix.rustcomponents.sdk.SpiralStoredContactMatch
import org.matrix.rustcomponents.sdk.spiralPhoneIsE164
import org.matrix.rustcomponents.sdk.spiralPhoneLookupFailure
import org.matrix.rustcomponents.sdk.spiralPhoneLookupRefusal
import kotlin.time.Instant

/**
 * Rust's phone lookup (`spiral_platform/phone_lookup.rs`, spiral.10) with the app's types, case for case, and nothing else: a case the
 * SDK adds fails this build, never a person. The device test runs the SDK's vectors through it.
 */
@ContributesBinding(AppScope::class)
class RustSpiralPhoneLookupRules : SpiralPhoneLookupRules {
    override fun round(start: PhoneLookupStart): PhoneLookupRound = RustPhoneLookupRound(SpiralPhoneLookupRound(start.toRust()))

    override fun isE164(number: String): Boolean = spiralPhoneIsE164(number)

    override fun failure(answer: PhoneLookupAnswer): PhoneLookupFailure? = spiralPhoneLookupFailure(answer.toRust())?.map()

    override fun refusal(status: PhoneLookupAnswer): PhoneLookupFailure? = spiralPhoneLookupRefusal(status.toRust())?.map()
}

private class RustPhoneLookupRound(private val round: SpiralPhoneLookupRound) : PhoneLookupRound {
    override fun start(): PhoneLookupStep? = round.start()?.map()

    override fun status(answer: PhoneLookupAnswer): PhoneLookupStep? = round.status(answer.toRust())?.map()

    override fun book(entries: List<PhoneBookEntry>, stored: List<StoredContactMatch>, cursor: String?): PhoneLookupStep? = round.book(
        entries = entries.map { SpiralPhoneBookEntry(contact = it.contact.toUInt(), number = it.number) },
        stored = stored.map { SpiralStoredContactMatch(id = it.id, contact = it.contact?.toUInt(), number = it.number, userId = it.userId) },
        cursor = cursor,
    )?.map()

    override fun bookUnreadable(): PhoneLookupStep? = round.bookUnreadable()?.map()

    override fun answer(batch: Int, answer: PhoneLookupAnswer): PhoneLookupStep? = round.answer(batch.toUInt(), answer.toRust())?.map()

    override fun close() = round.close()
}

private fun PhoneLookupStart.toRust() = SpiralPhoneLookupStart(
    canReadContacts = canReadContacts,
    reason = when (reason) {
        PhoneLookupReason.Opened -> SpiralPhoneLookupReason.OPENED
        PhoneLookupReason.Refreshed -> SpiralPhoneLookupReason.REFRESHED
        PhoneLookupReason.BookChanged -> SpiralPhoneLookupReason.BOOK_CHANGED
    },
    nowMs = nowMs,
    memory = memory,
    lastStatus = lastStatus?.toRust(),
)

private fun PhoneLookupAnswer.toRust(): SpiralPhoneLookupAnswer = when (this) {
    is PhoneLookupAnswer.Http -> SpiralPhoneLookupAnswer.Http(status.toUShort(), body, retryAfterS?.toUInt())
    is PhoneLookupAnswer.NoAnswer -> SpiralPhoneLookupAnswer.NoAnswer(mayHaveBeenSent)
    PhoneLookupAnswer.NotSent -> SpiralPhoneLookupAnswer.NotSent
    PhoneLookupAnswer.NoPlatform -> SpiralPhoneLookupAnswer.NoPlatform
}

private fun SpiralPhoneLookupStep.map(): PhoneLookupStep = when (this) {
    SpiralPhoneLookupStep.ReadStatus -> PhoneLookupStep.ReadStatus
    is SpiralPhoneLookupStep.ReadBook -> PhoneLookupStep.ReadBook(region)
    is SpiralPhoneLookupStep.Lookup -> PhoneLookupStep.Lookup(batch.toInt(), hashes)
    is SpiralPhoneLookupStep.Done -> PhoneLookupStep.Done(outcome.map())
}

private fun SpiralPhoneLookupOutcome.map() = PhoneLookupOutcome(
    result = when (val result = result) {
        is SpiralPhoneLookupResult.Matched -> PhoneLookupResult.Matched(result.notAsked.toInt(), result.resetsAtMs?.toInstant())
        SpiralPhoneLookupResult.NothingToAsk -> PhoneLookupResult.NothingToAsk
        SpiralPhoneLookupResult.NoContactsPermission -> PhoneLookupResult.NoContactsPermission
        SpiralPhoneLookupResult.NumberRequired -> PhoneLookupResult.NumberRequired
        SpiralPhoneLookupResult.Unavailable -> PhoneLookupResult.Unavailable
        SpiralPhoneLookupResult.NotForThisAccount -> PhoneLookupResult.NotForThisAccount
        SpiralPhoneLookupResult.BookUnreadable -> PhoneLookupResult.BookUnreadable
        is SpiralPhoneLookupResult.Failed -> PhoneLookupResult.Failed(result.failure.map())
    },
    store = when (val store = store) {
        SpiralContactStoreChange.Leave -> ContactStoreChange.Leave
        SpiralContactStoreChange.Empty -> ContactStoreChange.Empty
        is SpiralContactStoreChange.Remember -> ContactStoreChange.Remember(store.memory)
        is SpiralContactStoreChange.Write -> ContactStoreChange.Write(
            cursor = store.cursor,
            memory = store.memory,
            keep = store.keep,
            add = store.add.map { NewContactMatch(entry = it.entry.toInt(), userId = it.userId) },
        )
    },
    checkProfiles = checkProfiles,
)

private fun SpiralPhoneLookupFailure.map(): PhoneLookupFailure = when (this) {
    SpiralPhoneLookupFailure.Unavailable -> PhoneLookupFailure.Unavailable
    SpiralPhoneLookupFailure.NumberRequired -> PhoneLookupFailure.NumberRequired
    SpiralPhoneLookupFailure.NotForThisAccount -> PhoneLookupFailure.NotForThisAccount
    is SpiralPhoneLookupFailure.QuotaReached -> PhoneLookupFailure.QuotaReached(
        // Any number the server names: Kotlin's Int holds more than a day has
        remaining = remaining?.coerceAtMost(Int.MAX_VALUE.toUInt())?.toInt(),
        resetsAt = resetsAtMs?.toInstant(),
    )
    SpiralPhoneLookupFailure.BatchTooLarge -> PhoneLookupFailure.BatchTooLarge
    SpiralPhoneLookupFailure.InvalidRequest -> PhoneLookupFailure.InvalidRequest
    SpiralPhoneLookupFailure.Unauthorized -> PhoneLookupFailure.Unauthorized
    is SpiralPhoneLookupFailure.Network -> PhoneLookupFailure.Network(mayHaveBeenSent)
    is SpiralPhoneLookupFailure.Server -> PhoneLookupFailure.Server(status?.toInt())
}

private fun Long.toInstant() = Instant.fromEpochMilliseconds(this)
