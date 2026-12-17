/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomdetails.impl.spiral

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.ui.spiral.PeoplePresence
import io.element.android.libraries.spiralrules.presence.Presence
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import java.time.Instant

/** What the server said of whom, and whom the screen asked for: its person, or a list's rows. */
class FakePeoplePresence : PeoplePresence {
    val known = MutableStateFlow<Map<UserId, Presence>>(emptyMap())
    val people = mutableListOf<UserId>()
    val rows = mutableListOf<Set<UserId>>()

    /** The rows and the people asked for now: collected, and not yet let go. */
    val rowsAskedNow = mutableListOf<Set<UserId>>()
    val peopleAskedNow = mutableListOf<UserId>()

    override fun observe(users: Set<UserId>): Flow<Set<UserId>> = known.map { all -> users.filter { all[it]?.isOnline == true }.toSet() }

    override fun observeRows(users: Set<UserId>): Flow<Map<UserId, Presence>> = known.map { all -> all.filterKeys { it in users } }
        .onStart {
            rows += users
            rowsAskedNow += users
        }
        .onCompletion { rowsAskedNow -= users }

    override fun observePerson(user: UserId): Flow<Presence?> = known.map { it[user] }
        .onStart {
            people += user
            peopleAskedNow += user
        }
        .onCompletion { peopleAskedNow -= user }
}

/** Online and active, as answered now. */
fun anOnlinePresence(isAgent: Boolean = false) = Presence(
    state = Presence.State.Online,
    lastActiveAgoMillis = 1_000,
    currentlyActive = true,
    lastSeenBucket = null,
    receivedAt = Instant.now(),
    isAgent = isAgent,
)
