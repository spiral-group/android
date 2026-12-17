/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.spiral

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiralrules.presence.Presence
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** Who of the people and agents on the screen is online, and when they were last seen (Brief 0072, W10 § 7.5). */
interface PeoplePresence {
    /**
     * Who of [users] is online, as long as it is collected. What is known already is emitted at once, so that asking for other users
     * takes no dot away. Who isn't in the answer isn't known to be online, which says nothing more of them. Asked as list rows are.
     */
    fun observe(users: Set<UserId>): Flow<Set<UserId>>

    /**
     * What the server says of [users], the rows of a list on the screen, as long as it is collected: asked as list rows are (every
     * 30 s). Who isn't in the map isn't known: a failed read is never "offline".
     */
    fun observeRows(users: Set<UserId>): Flow<Map<UserId, Presence>>

    /** The one person a screen is about (a direct chat, a profile), asked sooner than a row (every 10 s); `null` while not known. */
    fun observePerson(user: UserId): Flow<Presence?>
}

/**
 * The presence of the one person a screen is about, [user]; `null` without one, or while not known. Given the screen's [lifecycle], they
 * are asked only while it is started: with another screen over it or the app in the background nothing is asked, and what was known stays,
 * so the line doesn't blink on return. The owner's paused agent is marked so ([isAgentPaused]): the server's answer doesn't say it, and
 * only the owner is told. An agent whose pause can't be told yet ([isAgentPaused] `null`) is not known: it isn't shown «online» for a
 * moment before «Paused».
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
fun PeoplePresence.collectPerson(user: UserId?, isAgentPaused: Boolean?, lifecycle: Lifecycle? = null): Presence? {
    val answers = remember(this, user, lifecycle) {
        when {
            user == null -> flowOf(null)
            lifecycle == null -> observePerson(user)
            else -> lifecycle.currentStateFlow
                .map { it.isAtLeast(Lifecycle.State.STARTED) }
                .distinctUntilChanged()
                .flatMapLatest { isStarted -> if (isStarted) observePerson(user) else emptyFlow() }
        }
    }
    val presence by answers.collectAsState(initial = null)
    return presence?.let {
        when {
            !it.isAgent -> it
            isAgentPaused == null -> null
            isAgentPaused -> it.copy(isAgentPaused = true)
            else -> it
        }
    }
}
