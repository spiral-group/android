/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api

import io.element.android.libraries.matrix.api.MatrixClient

/**
 * The Matrix user IDs of an account's own assistants, as the platform's list had them when it was last read, on this phone and gone with the
 * account: known before anything is read, so that what hangs on it (whom a call is with) is right from the first frame.
 *
 * Whoever reads the list keeps it here. An assistant removed on another device stays in it until the next read.
 */
interface OwnAgents {
    /** Null until the list was read once, which isn't an empty one. */
    suspend fun known(): List<String>?

    /** All of them, as they were just read: they take the place of what was known. Not for a read that failed. */
    suspend fun keep(userIds: List<String>)
}

/** The [OwnAgents] of each account. */
fun interface OwnAgentsOfAccounts {
    fun of(matrixClient: MatrixClient): OwnAgents
}
