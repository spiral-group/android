/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.usersearch.impl

import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.ui.spiral.isPerson
import io.element.android.libraries.matrix.ui.spiral.peopleSearch
import io.element.android.libraries.usersearch.api.PeopleDirectory
import io.element.android.libraries.usersearch.api.UserListDataSource
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** The directory's failures read as nobody found (`UserListDataSource`). */
@ContributesBinding(SessionScope::class)
class SpiralPeopleDirectory(
    private val client: MatrixClient,
    private val dataSource: UserListDataSource,
) : PeopleDirectory {
    override suspend fun findPeople(query: String, minimumSearchLength: Int): List<MatrixUser> = coroutineScope {
        val term = query.trim()
        // Not even looked up, so that it has no row
        if (!client.isPerson(term)) return@coroutineScope emptyList()
        val handle = client.peopleSearch().resolveBareHandle(term)
        val named = (handle ?: term.takeIf(MatrixPatterns::isUserId))?.let(::UserId)
        val profile = async {
            if (named == null || client.isMe(named) || !client.isPerson(named)) return@async null
            dataSource.getProfile(named) ?: MatrixUser(named).takeIf { handle == null }
        }
        val others = async { if (term.length < minimumSearchLength) emptyList() else dataSource.search(term, MAXIMUM_SEARCH_RESULTS) }
        (listOfNotNull(profile.await()) + others.await().filterNot { it.userId == named || client.isMe(it.userId) })
            .filter { client.isPerson(it.userId) }
    }

    private companion object {
        // Element's, and iOS's
        const val MAXIMUM_SEARCH_RESULTS = 10L
    }
}
