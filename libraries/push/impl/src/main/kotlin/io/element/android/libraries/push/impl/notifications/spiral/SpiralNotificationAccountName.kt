/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.push.impl.notifications.spiral

import io.element.android.libraries.designsystem.text.isolatedLtr
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.sessionstorage.api.SessionData
import io.element.android.libraries.spiralrules.push.SpiralOneLine
import java.util.Locale

/**
 * The account a notification belongs to, when more than one is signed in (1.0.5, Q11, as iOS `e12be8b18e`): the name people know it
 * by, «Olena», rather than its Matrix ID, and its ID's localpart when it has no name; the whole ID when another signed-in account
 * shows the same name, whatever its case.
 */
object SpiralNotificationAccountName {
    /** The name the account shows in the prefix: [shownName], or its whole ID when another account shows the same one. */
    fun forPrefix(userId: String, displayName: String?, otherAccountNames: Collection<String>): String {
        val name = shownName(userId, displayName)
        val key = name.caseFolded()
        return if (otherAccountNames.any { it.caseFolded() == key }) userId else name
    }

    /**
     * The name an account shows by itself: its display name on one line, without bidi isolates, trimmed, else its localpart, each
     * capped; else its whole ID.
     */
    fun shownName(userId: String, displayName: String?): String {
        val oneLine = displayName
            ?.filterNot { it in BIDI_ISOLATES }
            ?.map { if (it in NEWLINES) ' ' else it }
            ?.joinToString("")
            ?.trim()
        if (!oneLine.isNullOrEmpty()) return SpiralOneLine.capped(oneLine)
        val localpart = userId.takeIf { it.startsWith("@") }?.drop(1)?.substringBefore(':')
        return if (localpart.isNullOrEmpty()) userId else SpiralOneLine.capped(localpart)
    }

    // A name's own isolates would unbalance the one the label wraps it in, and turn the text after it.
    private val BIDI_ISOLATES = '\u2066'..'\u2069'

    // Swift's `.newlines`, which iOS turns into spaces.
    private val NEWLINES = setOf('\n', '\u000B', '\u000C', '\r', '\u0085', '\u2028', '\u2029')

    private fun String.caseFolded() = uppercase(Locale.ROOT).lowercase(Locale.ROOT)
}

/**
 * The account as a notification's prefix shows it, from what the session store saved of every signed-in account: a name isolated
 * in its own direction, an ID isolated left to right.
 */
fun List<SessionData>.spiralNotificationAccountLabel(userId: UserId): String {
    val ownName = firstOrNull { it.userId == userId.value }?.userDisplayName
    val otherNames = filter { it.userId != userId.value }.map { SpiralNotificationAccountName.shownName(it.userId, it.userDisplayName) }
    val name = SpiralNotificationAccountName.forPrefix(userId.value, ownName, otherNames)
    return if (name == userId.value) name.isolatedLtr() else "$FIRST_STRONG_ISOLATE$name$POP_DIRECTIONAL_ISOLATE"
}

private const val FIRST_STRONG_ISOLATE = '⁨'
private const val POP_DIRECTIONAL_ISOLATE = '⁩'
