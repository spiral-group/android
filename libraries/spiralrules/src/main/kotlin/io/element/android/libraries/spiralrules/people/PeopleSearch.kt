/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.people

/**
 * Search, suggestions and the invite picker show people only (operator, 2026-11-19): agents, bridges and Spiral's own accounts are left
 * out. Agents are added and messaged from their own screens.
 */
class PeopleSearch(private val ownServerName: String) {
    /**
     * Whether [userId] is an account of this server that isn't a person. Another server's never is: the namespaces are our own
     * registrations, and a `@telegrambot` elsewhere may be a person.
     */
    fun isServiceAccount(userId: String): Boolean {
        // Server names don't care for case, and a typed `@Agent-X:SPIRAL.MD` must not pass for a person.
        val id = userId.lowercase()
        val localpart = localpartOrNull(id) ?: return false
        if (id.substringAfter(':') != ownServerName.lowercase()) return false
        return localpart.startsWith('_') ||
            localpart in reservedLocalparts ||
            SpiralAgentId.kind(id) != null ||
            SpiralBridgeUsers.isBridgeUser(id)
    }

    /** `@name` as the MXID on our server; null when [query] isn't a bare handle. A handle nobody has shows nobody: there is no placeholder row. */
    fun resolveBareHandle(query: String): String? {
        val handle = query.trim()
        if (!handle.startsWith('@') || ':' in handle) return null
        val localpart = handle.drop(1).lowercase()
        return "@$localpart:$ownServerName".takeIf { localpartGrammar.matches(localpart) && it.length <= MAX_USER_ID_LENGTH }
    }

    private companion object {
        /** Whole localparts, as the backend's `RESERVED_SERVICE_LOCALPARTS`: `spiralfan` stays a person. */
        val reservedLocalparts = setOf("spiral")

        /** https://spec.matrix.org/latest/appendices/#user-identifiers. */
        val localpartGrammar = Regex("[a-z0-9._=/+-]+")
        const val MAX_USER_ID_LENGTH = 255
    }
}
