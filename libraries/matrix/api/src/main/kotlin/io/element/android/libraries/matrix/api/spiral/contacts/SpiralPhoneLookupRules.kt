/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.contacts

import kotlin.time.Instant

/**
 * Rust's rules of finding contacts by number («Already on Spiral», Brief 0088, ADR-0100), the same for iOS and Android
 * (`spiral-platform::phone_lookup`); the app adds none.
 *
 * What stays the app's: the permission, reading the phone book, normalising its numbers, the requests and the encrypted store. A
 * contact's name never goes to Rust, nor the phone book's key of it, which holds the name.
 *
 * Every type here that holds a number, a hash, a person or an answer's body says nothing of it in its `toString`.
 */
interface SpiralPhoneLookupRules {
    /** One round of matching the phone book. Close it: it holds the numbers' hashes until then. */
    fun round(start: PhoneLookupStart): PhoneLookupRound

    /** Whether [number] is E.164 as the platform takes it. It normalises nothing. */
    fun isE164(number: String): Boolean

    /** Why a request to a phone route failed, for those made outside a round; null for a success. */
    fun failure(answer: PhoneLookupAnswer): PhoneLookupFailure?

    /**
     * Why this account may not look its contacts up, by the answer to `GET /me/phone` as it came: [PhoneLookupFailure.NumberRequired],
     * [PhoneLookupFailure.Unavailable] or [PhoneLookupFailure.NotForThisAccount]. Null when it may, and when the answer says nothing of the
     * account (offline, a server's error), so that what was known stands.
     */
    fun refusal(status: PhoneLookupAnswer): PhoneLookupFailure?
}

/**
 * What a round starts with.
 *
 * @property canReadContacts the person let the app read their contacts, all or some.
 * @property reason why it is made.
 * @property nowMs the wall clock, UTC epoch milliseconds.
 * @property memory the last [ContactStoreChange.Write.memory] or [ContactStoreChange.Remember.memory]; null when there is none, or the store
 * can't be read.
 * @property lastStatus the last answer to `GET /me/phone` that the app has, from any screen, as it came; null without one.
 */
data class PhoneLookupStart(
    val canReadContacts: Boolean,
    val reason: PhoneLookupReason,
    val nowMs: Long,
    val memory: String?,
    val lastStatus: PhoneLookupAnswer?,
) {
    override fun toString(): String = "PhoneLookupStart($reason)"
}

/** Why a round is made. */
enum class PhoneLookupReason {
    /** The person opened the list, or came back to it: Rust says whether anything is asked. */
    Opened,

    /** They asked for it: the whole phone book, as far as the day allows. */
    Refreshed,

    /** The phone book changed, or the session began: no request, only the matches of contacts that are gone go from the store. */
    BookChanged,
}

/**
 * One round, a plan the app drives: [start], then each step's answer, until [PhoneLookupStep.Done]. One at a time for an account: two
 * spend the day's quota twice.
 *
 * A call the round isn't waiting for gives null and changes nothing. A round left half way changes nothing in the store.
 */
interface PhoneLookupRound : AutoCloseable {
    fun start(): PhoneLookupStep?

    /** The answer to [PhoneLookupStep.ReadStatus]. */
    fun status(answer: PhoneLookupAnswer): PhoneLookupStep?

    /**
     * The answer to [PhoneLookupStep.ReadBook]: every number of every contact, and what the store holds, every match and the cursor;
     * neither when the store can't be read. It hashes thousands of numbers: not on the main thread.
     */
    fun book(entries: List<PhoneBookEntry>, stored: List<StoredContactMatch>, cursor: String?): PhoneLookupStep?

    /** The other answer to [PhoneLookupStep.ReadBook]: the phone book couldn't be read, which isn't an empty one. */
    fun bookUnreadable(): PhoneLookupStep?

    /** The answer to the [PhoneLookupStep.Lookup] of this [batch]. */
    fun answer(batch: Int, answer: PhoneLookupAnswer): PhoneLookupStep?
}

/**
 * A number of a contact, for one round.
 *
 * @property contact the contact, as the app counts them in this round: 0, 1, 2… in the order it meets them. Never made from the
 * contact's name, number or `LOOKUP_KEY`.
 * @property number in E.164, as the app normalised it; one that isn't is not sent.
 */
data class PhoneBookEntry(val contact: Int, val number: String) {
    override fun toString(): String = "PhoneBookEntry(…)"
}

/**
 * A match the app's store holds.
 *
 * @property id the store's own random id of the match.
 * @property contact as [PhoneBookEntry.contact] counts them in this round; null when the phone book no longer has it.
 * @property number the one it was found by, in E.164.
 * @property userId who was found.
 */
data class StoredContactMatch(val id: String, val contact: Int?, val number: String, val userId: String) {
    override fun toString(): String = "StoredContactMatch(…)"
}

/** How a request ended. */
sealed interface PhoneLookupAnswer {
    /**
     * Any answer, a refusal and a proxy's page too.
     *
     * @property status the HTTP status.
     * @property body as it came. A success's is whole: a cut one can't be read.
     * @property retryAfterS the `Retry-After` header in seconds; null without one, and for a date.
     */
    data class Http(val status: Int, val body: String, val retryAfterS: Int? = null) : PhoneLookupAnswer {
        override fun toString(): String = "Http($status)"
    }

    /** Offline, a timeout, a connection lost half way. */
    data class NoAnswer(val mayHaveBeenSent: Boolean) : PhoneLookupAnswer

    /** The app could not make the request. */
    data object NotSent : PhoneLookupAnswer

    /** The account's server has no platform. */
    data object NoPlatform : PhoneLookupAnswer
}

/** What the app does next. */
sealed interface PhoneLookupStep {
    /** `GET /me/phone`, then [PhoneLookupRound.status]. */
    data object ReadStatus : PhoneLookupStep

    /**
     * Read the phone book and normalise its numbers, then [PhoneLookupRound.book].
     *
     * @property region ISO 3166 alpha-2 for a number written without a country code: the one of the person's own number, never the phone's.
     * Null lets only international forms through.
     */
    data class ReadBook(val region: String?) : PhoneLookupStep {
        override fun toString(): String = "ReadBook"
    }

    /** `POST /contacts/lookup` with these [hashes], once, then [PhoneLookupRound.answer] with the same [batch]. They are kept nowhere else. */
    data class Lookup(val batch: Int, val hashes: List<String>) : PhoneLookupStep {
        override fun toString(): String = "Lookup($batch, ${hashes.size} hashes)"
    }

    data class Done(val outcome: PhoneLookupOutcome) : PhoneLookupStep
}

/**
 * How a round ended.
 *
 * @property result what the person is told.
 * @property store what the app does with its store, whatever [result] is; not after a sign-out that came while the round ran.
 * @property checkProfiles whose profiles to read now, each person once; the matches of whoever doesn't stay go from the store.
 */
data class PhoneLookupOutcome(val result: PhoneLookupResult, val store: ContactStoreChange, val checkProfiles: List<String>) {
    override fun toString(): String = "Outcome($result, $store, ${checkProfiles.size} profiles)"
}

/** What a round came to. */
sealed interface PhoneLookupResult {
    /**
     * The phone book was matched as far as the day allowed.
     *
     * @property notAsked the numbers of the phone book that no round has asked about yet, for want of quota; 0 once each had its turn.
     * @property resetsAt when the day's quota starts again; only with numbers left.
     */
    data class Matched(val notAsked: Int, val resetsAt: Instant?) : PhoneLookupResult

    /**
     * Nothing was asked: the phone book was matched less than a day ago and has no new number, the day's quota is spent, or the last round
     * failed a moment ago. What the list says of the last round stays; the store may change all the same.
     */
    data object NothingToAsk : PhoneLookupResult

    /** The app may not read the phone book. Nothing was read or sent. */
    data object NoContactsPermission : PhoneLookupResult

    /** The account has no number of its own, or may not look up now: offer «Add your number». */
    data object NumberRequired : PhoneLookupResult

    /** Phone numbers are off on this server: hide the feature. The matches stay for when it is back. */
    data object Unavailable : PhoneLookupResult

    /** A service account or an agent. */
    data object NotForThisAccount : PhoneLookupResult

    /** The phone book could not be read. */
    data object BookUnreadable : PhoneLookupResult

    /** A request failed. What was checked before it stands, and nothing is tried again. */
    data class Failed(val failure: PhoneLookupFailure) : PhoneLookupResult
}

/** What the app does with its store. */
sealed interface ContactStoreChange {
    data object Leave : ContactStoreChange

    /** It is emptied, the cursor and the memory too. */
    data object Empty : ContactStoreChange

    /** The matches and the cursor stay, and [memory] replaces the old one: the round failed before it had the phone book. */
    data class Remember(val memory: String) : ContactStoreChange {
        override fun toString(): String = "Remember"
    }

    /**
     * It holds these and nothing else.
     *
     * @property cursor where the next round goes on, for [PhoneLookupRound.book]: the hash of a contact's number, so it is kept in the
     * encrypted store with the matches and goes with them. Null before any batch was answered.
     * @property memory for the next round's [PhoneLookupStart.memory]. Opaque, and kept as [cursor] is.
     * @property keep the [StoredContactMatch.id]s that stay as they are. One the store no longer holds stays removed.
     * @property add the matches to add, each under a new random id.
     */
    data class Write(val cursor: String?, val memory: String, val keep: List<String>, val add: List<NewContactMatch>) : ContactStoreChange {
        override fun toString(): String = "Write(${keep.size} kept, ${add.size} added)"
    }
}

/**
 * A match to add.
 *
 * @property entry the place in the entries given to [PhoneLookupRound.book], from 0: the contact and the number are that entry's.
 * @property userId who was found.
 */
data class NewContactMatch(val entry: Int, val userId: String) {
    override fun toString(): String = "NewContactMatch(…)"
}

/** Why a request to a phone route failed, by what the app or the person does next. */
sealed interface PhoneLookupFailure {
    /** Phone numbers are off on this server, or it has no platform. */
    data object Unavailable : PhoneLookupFailure

    /** The account has no number of its own, or is held. */
    data object NumberRequired : PhoneLookupFailure

    /** A service account or an agent. */
    data object NotForThisAccount : PhoneLookupFailure

    /** More than what is left of the day; nothing was counted. */
    data class QuotaReached(val remaining: Int?, val resetsAt: Instant?) : PhoneLookupFailure

    data object BatchTooLarge : PhoneLookupFailure

    /** The server could not read the request, or the app could not make it. */
    data object InvalidRequest : PhoneLookupFailure

    /** The token was refused, also after a refresh. */
    data object Unauthorized : PhoneLookupFailure

    /** No answer. [mayHaveBeenSent]: a lookup may have been counted. */
    data class Network(val mayHaveBeenSent: Boolean) : PhoneLookupFailure

    /** Any other answer; without a [status], a success that could not be read. */
    data class Server(val status: Int?) : PhoneLookupFailure
}
