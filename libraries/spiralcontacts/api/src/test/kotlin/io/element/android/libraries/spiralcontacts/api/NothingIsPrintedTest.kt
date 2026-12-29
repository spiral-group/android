/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.api

import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.contacts.ContactStoreChange
import io.element.android.libraries.matrix.api.spiral.contacts.NewContactMatch
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneBookEntry
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupAnswer
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupOutcome
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupReason
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupResult
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupStart
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupStep
import io.element.android.libraries.matrix.api.spiral.contacts.StoredContactMatch
import org.junit.Test

/** What reaches a log or a crash report of phone lookup's types: no number, hash, person, id or key of the phone book, whose name it holds. */
class NothingIsPrintedTest {
    private val number = "+380501234567"
    private val hash = "PD9EcajCnThpdwiiNjxGkgkJyMIqwHd5U8ac2CqT8Wk"
    private val olena = "@olena:spiral.md"
    private val lookupKey = "0r1-Olena"

    @Test
    fun `no type that holds a contact prints it`() {
        val match = ContactMatch("stored-id", lookupKey, E164(number), UserId(olena))
        val memory = "$hash $number"
        val write = ContactStoreChange.Write(cursor = hash, memory = memory, keep = listOf("stored-id"), add = listOf(NewContactMatch(0, olena)))
        val outcome = PhoneLookupOutcome(PhoneLookupResult.BookUnreadable, write, checkProfiles = listOf(olena))
        listOf(
            E164(number),
            PhoneBookNumber(lookupKey, number),
            match,
            StoredContacts(listOf(match), cursor = hash, memory = memory),
            PhoneBookEntry(0, number),
            StoredContactMatch("stored-id", 0, number, olena),
            PhoneLookupAnswer.Http(200, """{"matches":[{"hash":"$hash","user_id":"$olena"}]}"""),
            PhoneLookupStep.Lookup(1, listOf(hash)),
            PhoneLookupStep.Done(outcome),
            outcome,
            write,
            ContactStoreChange.Remember(memory),
            PhoneLookupStart(true, PhoneLookupReason.Opened, nowMs = 0, memory = memory, lastStatus = PhoneLookupAnswer.Http(200, number)),
            write.add.single(),
        ).forEach { value ->
            // In a list, as a log would have it
            val printed = listOf(value).toString()
            listOf("380", "PD9E", "olena", "Olena", "stored-id").forEach {
                assertWithMessage(value.javaClass.simpleName).that(printed).doesNotContain(it)
            }
        }
    }
}
