/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.cryptography.impl.AESEncryptionDecryptionService
import io.element.android.libraries.cryptography.impl.KeyStoreSecretKeyRepository
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupAnswer
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupFailure
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupReason
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupResult
import io.element.android.libraries.matrix.impl.spiral.contacts.RustSpiralPhoneLookupRules
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.libraries.sessionstorage.test.observer.FakeSessionObserver
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.E164
import io.element.android.libraries.spiralcontacts.api.MatchRefresh
import io.element.android.libraries.spiralcontacts.api.PhoneBookNumber
import io.element.android.libraries.spiralcontacts.test.FakePhoneBook
import io.element.android.libraries.spiralcontacts.test.FakePhoneLookupClient
import io.element.android.libraries.spiralcontacts.test.PHONE_QUOTA_RESETS_AT
import io.element.android.libraries.spiralcontacts.test.aLookupAnswer
import io.element.android.libraries.spiralcontacts.test.aPhoneProblem
import io.element.android.libraries.spiralcontacts.test.aPhoneStatusAnswer
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import java.security.MessageDigest
import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * The matcher whole, on a device: Rust's own rounds through the SDK, and the encrypted store with the real Keystore, against a platform
 * that counts what it is asked. The phone book and every person are made up.
 */
@RunWith(AndroidJUnit4::class)
class ContactMatcherOnDeviceTest {
    private val sessionId = SessionId("@me:spiral.md")
    private val olena = UserId("@olena:spiral.md")
    private val taras = UserId("@taras:spiral.md")
    private val zoya = UserId("@zoya:spiral.md")
    private val olenaNumber = E164("+380501234567")
    private val tarasNumber = E164("+380671234567")
    private val zoyaNumber = E164("+380931234567")
    private val resetsAt = Instant.parse(PHONE_QUOTA_RESETS_AT)

    private val client = FakePhoneLookupClient()
    private val book = FakePhoneBook()
    private val observer = FakeSessionObserver()
    private val store = aStore()
    private val gone = mutableSetOf<UserId>()
    private val clock = FakeSystemClock()

    @After
    fun tearDown() = runBlocking { store.clear(sessionId) }

    @Test
    fun aMatchKeepsTheBooksEntryTheDevicesNumberAndThePerson() = runBlocking<Unit> {
        // Two entries share Olena's number: one hash is sent, both match. Taras is not found; «12» is no number: not sent
        bookOf("a" to olenaNumber.value, "b" to olenaNumber.value, "c" to tarasNumber.value, "d" to "12")
        platform(remaining = 3000, olenaNumber to olena)
        assertThat(refresh()).isEqualTo(MatchRefresh.Ended(PhoneLookupResult.Matched(notAsked = 0, resetsAt = null)))
        assertThat(client.lookups.single()).containsExactly(hash(olenaNumber.value), hash(tarasNumber.value))
        val matches = matches()
        assertThat(matches.map { Triple(it.lookupKey, it.number, it.userId) })
            .containsExactly(Triple("a", olenaNumber, olena), Triple("b", olenaNumber, olena))
        assertThat(matches.map { it.localId }.toSet()).hasSize(2)
        // Again, the same: under the same ids, which the contact card's rows are made from
        assertThat(refresh()).isInstanceOf(MatchRefresh.Ended::class.java)
        assertThat(matches()).containsExactlyElementsIn(matches)
    }

    @Test
    fun checkedNumbersAreReplacedAndEntriesGoneFromTheBookRemoved() = runBlocking<Unit> {
        val stillOlena = ContactMatch("kept-id", "a", olenaNumber, olena)
        store.update(sessionId, store.generation(sessionId)) {
            listOf(stillOlena, ContactMatch("hidden", "c", tarasNumber, taras), ContactMatch("deleted", "gone", olenaNumber, olena))
        }
        bookOf("a" to olenaNumber.value, "c" to tarasNumber.value)
        platform(remaining = 3000, olenaNumber to olena)
        refresh()
        assertThat(matches()).containsExactly(stillOlena)
    }

    // «Every number of a large phone book has its turn»: 4500 numbers, 3000 a day
    @Test
    fun aBookAboveTheDaysQuotaIsFinishedTheNextDay() = runBlocking<Unit> {
        val numbers = (0 until 4500).map { "+3805012${it.toString().padStart(5, '0')}" }
        bookOf(*numbers.mapIndexed { at, number -> "k$at" to number }.toTypedArray())
        val people = numbers.withIndex().filter { it.index % 90 == 0 }.map { (at, number) -> E164(number) to UserId("@p$at:spiral.md") }
        platform(remaining = 3000, *people.toTypedArray())
        assertLeftOver(1500, refresh())
        assertThat(client.lookups.map { it.size }).containsExactly(1000, 1000, 1000)
        val firstDay = client.lookups.flatten().toSet()
        assertThat(firstDay).hasSize(3000)
        val foundFirst = matches()
        // The next day, after a restart: the cursor is in the encrypted file, and nowhere else
        client.lookups.clear()
        platform(remaining = 3000, *people.toTypedArray())
        clock.epochMillisResult += 1.days.inWholeMilliseconds
        // Each number has had its turn by now, though not all of them went out this day
        assertThat(refresh(store = aStore())).isEqualTo(MatchRefresh.Ended(PhoneLookupResult.Matched(notAsked = 0, resetsAt = null)))
        val asked = client.lookups.flatten()
        // The 1500 left over go first, then the day's rest goes round
        assertThat(asked.take(1500).toSet().intersect(firstDay)).isEmpty()
        assertThat(firstDay + asked).hasSize(4500)
        val found = matches()
        assertThat(found.map { it.userId }.toSet()).containsExactlyElementsIn(people.map { it.second })
        // What the first day found is still there, under its own ids
        assertThat(found).containsAtLeastElementsIn(foundFirst)
    }

    @Test
    fun aRoundCutByNoNetworkKeepsWhatWasCheckedAndTheNextGoesOnFromThere() = runBlocking<Unit> {
        val numbers = (0 until 1500).map { "+3805012${it.toString().padStart(5, '0')}" }
        bookOf(*numbers.mapIndexed { at, number -> "k$at" to number }.toTypedArray())
        val people = numbers.withIndex().filter { it.index % 50 == 0 }.map { (at, number) -> E164(number) to UserId("@p$at:spiral.md") }
        platform(remaining = 3000, *people.toTypedArray())
        val answers = client.lookupResult
        client.lookupResult = { if (client.lookups.size == 1) answers(it) else PhoneLookupAnswer.NoAnswer(mayHaveBeenSent = true) }
        val cut = MatchRefresh.Ended(PhoneLookupResult.Failed(PhoneLookupFailure.Network(mayHaveBeenSent = true)))
        assertThat(refresh()).isEqualTo(cut)
        // Nothing is tried again
        assertThat(client.lookups.map { it.size }).containsExactly(1000, 500).inOrder()
        val firstBatch = client.lookups.first().toSet()
        assertThat(matches().map { hash(it.number.value) }.toSet()).containsExactlyElementsIn(people.map { hash(it.first.value) }.filter { it in firstBatch })
        // Offline from the start: nothing is changed
        val before = store.stored(sessionId).getOrThrow()
        client.statusResult = { PhoneLookupAnswer.NoAnswer(mayHaveBeenSent = false) }
        assertThat(refresh()).isEqualTo(MatchRefresh.Ended(PhoneLookupResult.Failed(PhoneLookupFailure.Network(mayHaveBeenSent = false))))
        // Nothing reached the server: only what Rust remembers of it may change
        assertThat(store.stored(sessionId).getOrThrow().copy(memory = null)).isEqualTo(before.copy(memory = null))
        // The network is back: the numbers that weren't answered go first
        client.lookups.clear()
        platform(remaining = 500, *people.toTypedArray())
        refresh()
        assertThat(client.lookups.single().toSet().intersect(firstBatch)).isEmpty()
        assertThat(matches().map { it.userId }.toSet()).containsExactlyElementsIn(people.map { it.second })
    }

    @Test
    fun aSignOutInTheMiddleLeavesNothing() = runBlocking<Unit> {
        bookOf(*(0 until 1500).map { "k$it" to "+3805012${it.toString().padStart(5, '0')}" }.toTypedArray())
        store.update(sessionId, store.generation(sessionId)) { listOf(ContactMatch("id", "k0", olenaNumber, olena)) }
        client.lookupResult = { hashes ->
            observer.onSessionDeleted(sessionId.value)
            aLookupAnswer(hashes.first() to olena.value, remainingToday = 2000)
        }
        assertThat(refresh()).isEqualTo(MatchRefresh.NotStored)
        // The second batch isn't sent
        assertThat(client.lookups).hasSize(1)
        assertThat(store.stored(sessionId).getOrThrow().isEmpty).isTrue()
    }

    @Test
    fun aRefusalOfTheAccountEmptiesTheStoreAndPhoneNumbersOffLeaveIt() = runBlocking<Unit> {
        val match = ContactMatch("id", "a", olenaNumber, olena)
        bookOf("a" to olenaNumber.value)
        suspend fun refreshed(status: PhoneLookupAnswer, lookup: PhoneLookupAnswer = PhoneLookupAnswer.NotSent): Pair<MatchRefresh, List<ContactMatch>> {
            store.update(sessionId, store.generation(sessionId)) { listOf(match) }
            client.statusResult = { status }
            client.lookupResult = { lookup }
            return refresh() to matches()
        }
        val required = aPhoneProblem(403, "phone-number-required")
        assertThat(refreshed(required)).isEqualTo(MatchRefresh.Ended(PhoneLookupResult.NumberRequired) to emptyList<ContactMatch>())
        assertThat(refreshed(aPhoneStatusAnswer(region = null))).isEqualTo(MatchRefresh.Ended(PhoneLookupResult.NumberRequired) to emptyList<ContactMatch>())
        assertThat(refreshed(aPhoneStatusAnswer(), required)).isEqualTo(MatchRefresh.Ended(PhoneLookupResult.NumberRequired) to emptyList<ContactMatch>())
        assertThat(refreshed(aPhoneProblem(403, "phone-not-for-this-account")))
            .isEqualTo(MatchRefresh.Ended(PhoneLookupResult.NotForThisAccount) to emptyList<ContactMatch>())
        // It may be a pause: the matches stay for when it is back
        assertThat(refreshed(aPhoneProblem(503, "phone-link-unavailable"))).isEqualTo(MatchRefresh.Ended(PhoneLookupResult.Unavailable) to listOf(match))
        assertThat(refreshed(aPhoneStatusAnswer(isAvailable = false))).isEqualTo(MatchRefresh.Ended(PhoneLookupResult.Unavailable) to listOf(match))
        // The permission taken away: nothing is read or sent
        val asked = client.statusCalls
        book.canRead = false
        assertThat(refreshed(aPhoneStatusAnswer())).isEqualTo(MatchRefresh.Ended(PhoneLookupResult.NoContactsPermission) to emptyList<ContactMatch>())
        assertThat(client.statusCalls).isEqualTo(asked)
    }

    @Test
    fun aQuotaRefusalIsFollowedOnceByWhatIsLeft() = runBlocking<Unit> {
        bookOf(*(0 until 900).map { "k$it" to "+3805012${it.toString().padStart(5, '0')}" }.toTypedArray())
        client.lookupResult = {
            // 300, and then fewer still: the second refusal ends the round
            aPhoneProblem(429, "lookup-quota-reached", ""","remaining":${300 / client.lookups.size},"resets_at":"$PHONE_QUOTA_RESETS_AT"""")
        }
        assertLeftOver(900, refresh())
        assertThat(client.lookups.map { it.size }).containsExactly(900, 300).inOrder()
    }

    @Test
    fun whoeversProfileIsGoneGoesAfterTheRound() = runBlocking<Unit> {
        bookOf("a" to olenaNumber.value, "c" to tarasNumber.value, "z" to zoyaNumber.value)
        platform(remaining = 3000, olenaNumber to olena, tarasNumber to taras, zoyaNumber to zoya)
        gone += taras
        refresh()
        assertThat(matches().map { it.userId }).containsExactly(olena, zoya)
        assertThat(store.stored(sessionId).getOrThrow().cursor).isNotNull()
    }

    /** Opened again within the day: only a new contact is asked about, by the memory in the encrypted file. */
    @Test
    fun anOpeningSoonAfterAsksOnlyForWhoIsNewAndForNothingWithoutOne() = runBlocking<Unit> {
        bookOf("a" to olenaNumber.value)
        platform(remaining = 3000, olenaNumber to olena, tarasNumber to taras)
        refresh(reason = PhoneLookupReason.Opened)
        val asked = client.statusCalls to client.lookups.size
        assertThat(asked).isEqualTo(1 to 1)
        assertThat(refresh(store = aStore(), reason = PhoneLookupReason.Opened)).isEqualTo(MatchRefresh.Ended(PhoneLookupResult.NothingToAsk))
        assertThat(client.statusCalls to client.lookups.size).isEqualTo(asked)
        bookOf("a" to olenaNumber.value, "c" to tarasNumber.value)
        refresh(store = aStore(), reason = PhoneLookupReason.Opened)
        assertThat(client.lookups.last()).containsExactly(hash(tarasNumber.value))
        assertThat(matches().map { it.userId }).containsExactly(olena, taras)
    }

    @Test
    fun aContactDeletedInThePhoneLosesTheirMatchWithoutARequest() = runBlocking<Unit> {
        bookOf("a" to olenaNumber.value, "c" to tarasNumber.value)
        platform(remaining = 3000, olenaNumber to olena, tarasNumber to taras)
        refresh()
        val asked = client.statusCalls to client.lookups.size
        // A phone book that couldn't be read takes nobody
        book.numbersResult = { Result.failure(IllegalStateException("cut short")) }
        assertThat(refresh(reason = PhoneLookupReason.BookChanged)).isEqualTo(MatchRefresh.Ended(PhoneLookupResult.BookUnreadable))
        assertThat(matches()).hasSize(2)
        bookOf("a" to olenaNumber.value)
        assertThat(refresh(reason = PhoneLookupReason.BookChanged)).isEqualTo(MatchRefresh.Ended(PhoneLookupResult.NothingToAsk))
        assertThat(matches().map { it.userId }).containsExactly(olena)
        assertThat(client.statusCalls to client.lookups.size).isEqualTo(asked)
        // The permission is gone: nothing is left, the marks of the phone book neither
        book.canRead = false
        refresh(reason = PhoneLookupReason.BookChanged)
        assertThat(aStore().stored(sessionId).getOrThrow().isEmpty).isTrue()
        assertThat(client.statusCalls to client.lookups.size).isEqualTo(asked)
    }

    /**
     * The day ended with [numbers] never asked about. Rust counts them by marks of three bytes, made with a secret of this phone's own: among
     * thousands a pair now and then shares one, and is counted once.
     */
    private fun assertLeftOver(numbers: Int, refresh: MatchRefresh) {
        val matched = (refresh as MatchRefresh.Ended).result as PhoneLookupResult.Matched
        assertThat(matched.notAsked).isAtMost(numbers)
        assertThat(matched.notAsked).isAtLeast(numbers - 10)
        assertThat(matched.resetsAt).isEqualTo(resetsAt)
    }

    /** One round and the profile check after it. */
    private suspend fun refresh(store: KeyStoreContactMatchStore = this.store, reason: PhoneLookupReason = PhoneLookupReason.Refreshed): MatchRefresh {
        val session = Job()
        val matcher = DefaultContactMatcher(
            matrixClient = FakeMatrixClient(sessionId = sessionId, spiral = FakeSpiralClient(contactMatchStaysResult = { it !in gone })),
            rules = RustSpiralPhoneLookupRules(),
            client = client,
            phoneBook = book,
            normalizer = AndroidPhoneNumberNormalizer(),
            store = store,
            clock = clock,
            dispatchers = CoroutineDispatchers.Default,
            sessionCoroutineScope = CoroutineScope(session),
        )
        return matcher.refresh(reason).also {
            session.complete()
            session.join()
        }
    }

    private suspend fun matches() = aStore().all(sessionId).getOrThrow()

    private fun bookOf(vararg entries: Pair<String, String>) {
        book.numbersResult = { Result.success(entries.map { (key, number) -> PhoneBookNumber(key, number) }) }
    }

    /** A platform with [remaining] hashes left of the day and these people. */
    private fun platform(remaining: Int, vararg people: Pair<E164, UserId>) {
        val byHash = people.associate { (number, user) -> hash(number.value) to user.value }
        var left = remaining
        client.statusResult = { aPhoneStatusAnswer(remainingToday = left) }
        client.lookupResult = { hashes ->
            left -= hashes.size
            aLookupAnswer(*hashes.mapNotNull { hash -> byHash[hash]?.let { hash to it } }.toTypedArray(), remainingToday = left)
        }
    }

    /** The platform's side of the hash (API.md «The hash»). */
    private fun hash(number: String): String = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        .encode(MessageDigest.getInstance("SHA-256").digest("spiral-phone-hash:v1:$number".encodeToByteArray()))

    private fun aStore() = KeyStoreContactMatchStore(
        context = InstrumentationRegistry.getInstrumentation().targetContext,
        secretKeyRepository = KeyStoreSecretKeyRepository(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }),
        encryption = AESEncryptionDecryptionService(),
        dispatchers = CoroutineDispatchers.Default,
        sessionObserver = observer,
    )
}
