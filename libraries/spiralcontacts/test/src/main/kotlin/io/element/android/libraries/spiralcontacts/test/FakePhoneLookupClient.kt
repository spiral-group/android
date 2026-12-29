/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.test

import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupAnswer
import io.element.android.libraries.spiralcontacts.api.PhoneLookupClient

/** The platform's answers as they come over the wire. */
class FakePhoneLookupClient(
    var statusResult: suspend () -> PhoneLookupAnswer = { aPhoneStatusAnswer() },
    var lookupResult: suspend (List<String>) -> PhoneLookupAnswer = { aLookupAnswer() },
) : PhoneLookupClient {
    /** Every batch sent, in order. */
    val lookups = mutableListOf<List<String>>()
    var statusCalls = 0
        private set

    override var lastStatus: PhoneLookupAnswer? = null

    override suspend fun status(): PhoneLookupAnswer {
        statusCalls++
        return statusResult()
    }

    override suspend fun lookup(hashes: List<String>): PhoneLookupAnswer {
        lookups += hashes
        return lookupResult(hashes)
    }
}

const val PHONE_QUOTA_RESETS_AT = "2026-12-22T00:00:00Z"

/** `GET /me/phone`'s answer; [region] null: no number of its own. */
fun aPhoneStatusAnswer(
    isAvailable: Boolean = true,
    region: String? = "UA",
    isAllowed: Boolean = region != null,
    remainingToday: Int = 3000,
) = PhoneLookupAnswer.Http(
    status = 200,
    body = """{"available":$isAvailable,"phone":${region?.let { """{"region":"$it"}""" }},""" +
        """"lookup":{"allowed":$isAllowed,"remaining_today":$remainingToday,"resets_at":"$PHONE_QUOTA_RESETS_AT"}}""",
)

/** `POST /contacts/lookup`'s answer: who was found by which hash. */
fun aLookupAnswer(vararg found: Pair<String, String>, remainingToday: Int = 0) = PhoneLookupAnswer.Http(
    status = 200,
    body = found.joinToString(",", """{"matches":[""", """],"remaining_today":$remainingToday,"resets_at":"$PHONE_QUOTA_RESETS_AT"}""") { (hash, userId) ->
        """{"hash":"$hash","user_id":"$userId"}"""
    },
)

/** A refusal of the platform's own, by its problem type; [fields] are the rest of its body. */
fun aPhoneProblem(status: Int, type: String, fields: String = "") =
    PhoneLookupAnswer.Http(status, """{"type":"/errors/$type","status":$status$fields}""")
