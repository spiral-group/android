/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.test

import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupReason
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupResult
import io.element.android.libraries.spiralcontacts.api.ContactMatcher
import io.element.android.libraries.spiralcontacts.api.MatchRefresh

class FakeContactMatcher(
    var refreshResult: suspend (PhoneLookupReason) -> MatchRefresh = { MatchRefresh.Ended(PhoneLookupResult.Matched(notAsked = 0, resetsAt = null)) },
) : ContactMatcher {
    /** Why each round was made, in order. */
    val rounds = mutableListOf<PhoneLookupReason>()

    override suspend fun refresh(reason: PhoneLookupReason): MatchRefresh {
        rounds += reason
        return refreshResult(reason)
    }
}
