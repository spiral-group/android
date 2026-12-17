/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.ui.spiral.PeoplePresence
import io.element.android.libraries.spiralrules.presence.Presence
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart

class FakePeoplePresence : PeoplePresence {
    val online = MutableStateFlow<Set<UserId>>(emptySet())
    val observed = mutableListOf<Set<UserId>>()

    /** Who is asked for now. */
    var asked: Set<UserId> = emptySet()
        private set

    override fun observe(users: Set<UserId>): Flow<Set<UserId>> {
        observed += users
        return online.map { it.intersect(users) }
            .onStart { asked = users }
            .onCompletion { asked = emptySet() }
    }

    override fun observeRows(users: Set<UserId>): Flow<Map<UserId, Presence>> = error("Chats asks for the online only")

    override fun observePerson(user: UserId): Flow<Presence?> = error("Chats asks for the online only")
}
