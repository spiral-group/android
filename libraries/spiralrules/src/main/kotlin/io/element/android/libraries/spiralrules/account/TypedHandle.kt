/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.account

/** The handle a person types to confirm deleting their account, on a phone without a screen lock. */
object TypedHandle {
    /** The handle as the person knows it: `@alice` for `@alice:spiral.md`. */
    fun of(userId: String): String = "@" + localpart(userId)

    /** With or without the `@`, in any case. With a server it must be the account's own. */
    fun matches(typed: String, userId: String): Boolean {
        val handle = typed.trim().lowercase()
        return when {
            handle.isEmpty() || handle.endsWith(':') -> false
            ':' in handle -> "@" + handle.removePrefix("@") == userId.lowercase()
            else -> localpart(handle) == localpart(userId).lowercase()
        }
    }

    private fun localpart(userId: String) = userId.removePrefix("@").substringBefore(':')
}
