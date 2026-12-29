/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.people

/**
 * A typed `@name` as the MXID on [ownServerName]. Who search shows is Rust's answer (`SpiralClient.accountKind`): people only.
 */
class PeopleSearch(private val ownServerName: String) {
    /** `@name` as the MXID on our server; null when [query] isn't a bare handle. A handle nobody has shows nobody: there is no placeholder row. */
    fun resolveBareHandle(query: String): String? {
        val handle = query.trim()
        if (!handle.startsWith('@') || ':' in handle) return null
        val localpart = handle.drop(1).lowercase()
        return "@$localpart:$ownServerName".takeIf { localpartGrammar.matches(localpart) && it.length <= MAX_USER_ID_LENGTH }
    }

    private companion object {
        /** https://spec.matrix.org/latest/appendices/#user-identifiers. */
        val localpartGrammar = Regex("[a-z0-9._=/+-]+")
        const val MAX_USER_ID_LENGTH = 255
    }
}
