/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.usersearch.impl

import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.ui.spiral.isPerson
import io.element.android.libraries.matrix.ui.spiral.peopleSearch
import io.element.android.libraries.usersearch.api.UserRepository
import io.element.android.libraries.usersearch.api.UserSearchResult
import io.element.android.libraries.usersearch.api.UserSearchResultState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** Element's search, which finds only people, and finds `@name` on our own server (W10 § 5.6). */
@ContributesBinding(SessionScope::class, replaces = [MatrixUserRepository::class])
class SpiralUserRepository(
    private val client: MatrixClient,
    private val matrixUserRepository: MatrixUserRepository,
    private val peopleDirectory: SpiralPeopleDirectory,
) : UserRepository {
    override fun search(query: String): Flow<UserSearchResultState> {
        val handle = client.peopleSearch().resolveBareHandle(query)
        return when {
            handle != null -> searchHandle(query.trim())
            // Not even looked up, so that it has no row
            !client.isPerson(query.trim()) -> flowOf(UserSearchResultState(results = emptyList(), isSearching = false))
            else -> matrixUserRepository.search(query).map { it.copy(results = it.results.filter(::isPerson)) }
        }
    }

    /** Unlike a full id, a handle that nobody has shows nobody: it is one at every letter typed. */
    private fun searchHandle(query: String): Flow<UserSearchResultState> = flow {
        emit(UserSearchResultState(results = emptyList(), isSearching = true))
        delay(DEBOUNCE_MILLIS)
        val results = peopleDirectory.findPeople(query, minimumSearchLength = MINIMUM_SEARCH_LENGTH)
        emit(UserSearchResultState(results = results.map { UserSearchResult(it) }, isSearching = false))
    }

    private fun isPerson(result: UserSearchResult) = client.isPerson(result.matrixUser.userId)

    private companion object {
        // Element's
        const val DEBOUNCE_MILLIS = 250L
        const val MINIMUM_SEARCH_LENGTH = 3
    }
}
