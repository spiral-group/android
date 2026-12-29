/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.usersearch.test

import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.usersearch.api.PeopleDirectory

class FakePeopleDirectory(
    private val findPeopleLambda: suspend (query: String, minimumSearchLength: Int) -> List<MatrixUser> = { _, _ -> emptyList() },
) : PeopleDirectory {
    /** Every query asked, in order. */
    val queries = mutableListOf<String>()

    override suspend fun findPeople(query: String, minimumSearchLength: Int): List<MatrixUser> {
        queries += query
        return findPeopleLambda(query, minimumSearchLength)
    }
}
