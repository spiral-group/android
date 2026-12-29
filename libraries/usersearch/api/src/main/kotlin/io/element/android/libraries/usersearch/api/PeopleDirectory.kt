/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.usersearch.api

import io.element.android.libraries.matrix.api.user.MatrixUser

/**
 * The people the user directory finds, by Spiral's rules (W10 § 5.6): people only, never yourself, `@name` on our own server, a
 * service account's full id not even looked up. Start chat's handle search and Chats' «People in Spiral» (1.0.5) both ask it; each
 * adds its own debounce.
 */
interface PeopleDirectory {
    /**
     * Who [query] finds, at once. A full id keeps its row without a profile; a handle that nobody has shows nobody, as it is one at
     * every letter typed. Below [minimumSearchLength] characters only the id or handle typed is looked up.
     */
    suspend fun findPeople(query: String, minimumSearchLength: Int = 0): List<MatrixUser>
}
