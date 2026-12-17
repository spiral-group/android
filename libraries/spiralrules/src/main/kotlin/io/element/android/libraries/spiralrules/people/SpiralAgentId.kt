/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.people

/** An agent's MXID says it is one: the platform's application service owns these two namespaces on our server. */
object SpiralAgentId {
    /** [localpartPrefix] is the platform's application service namespace (ADR-0082). */
    enum class Kind(val localpartPrefix: String) {
        Assistant("assistant-"),
        Agent("agent-"),
    }

    /** Which of the two [userId] is, on whatever server; null for anyone else. */
    fun kind(userId: String): Kind? = localpartOrNull(userId)?.let { localpart ->
        Kind.entries.firstOrNull { localpart.startsWith(it.localpartPrefix) }
    }

    /** Whether [userId] is an agent of the server [ownUserId] lives on. Another server's is a stranger. */
    fun isLocalAgent(userId: String, ownUserId: String): Boolean = serverOrNull(ownUserId)?.let { isAgentOf(userId, it) } == true

    /** Whether [userId] is one of [serverName]'s agents: the server compared exactly, the prefix case-sensitively (ADR-0082's namespaces). */
    fun isAgentOf(userId: String, serverName: String): Boolean = kind(userId) != null && serverOrNull(userId) == serverName
}

/** What stands between the `@` and the first `:`; null when [userId] has no such shape. */
internal fun localpartOrNull(userId: String): String? = userId
    .takeIf { it.startsWith('@') && ':' in it }
    ?.drop(1)
    ?.substringBefore(':')

private fun serverOrNull(userId: String): String? = userId
    .takeIf { it.startsWith('@') }
    ?.substringAfter(':', missingDelimiterValue = "")
    ?.takeIf { it.isNotEmpty() }
