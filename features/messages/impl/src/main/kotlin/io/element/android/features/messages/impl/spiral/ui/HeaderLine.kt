/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.runtime.Immutable
import io.element.android.features.messages.impl.typing.TypingNotificationState
import io.element.android.libraries.spiralrules.presence.PresenceText

/** What the header's second line says (W3 § 14). */
@Immutable
internal sealed interface HeaderLine {
    /** Nothing yet: its place is kept, so nothing moves when it comes. */
    data object Empty : HeaderLine

    data class Members(val count: Long) : HeaderLine

    /** A direct chat's other person: online, or when they were last seen. */
    data class PresenceLine(val text: PresenceText) : HeaderLine

    /** The other person of a DM is typing: "typing…". */
    data object TypingInDm : HeaderLine

    /** Who is typing: one, two, or two and how many more. */
    data class Typing(val names: List<String>) : HeaderLine

    /** Sync isn't live: «Connecting…» in grey, in place of everything else (operator, 2026-12-12). */
    data object Connecting : HeaderLine

    companion object {
        /**
         * «Connecting…» replaces everything while sync isn't live ([isConnecting]). Typing replaces the line, and shows only with Share
         * presence on; a group shows its people from one on, never "0", and nothing while its members are read ([memberCount] null). A DM
         * says its other person's [presence], and nothing while it isn't known.
         */
        fun of(
            isDm: Boolean,
            memberCount: Long?,
            typing: TypingNotificationState,
            presence: PresenceText? = null,
            isConnecting: Boolean,
        ): HeaderLine {
            val typingNames = typing.typingMembers.map { it.disambiguatedDisplayName }
            return when {
                isConnecting -> Connecting
                typing.renderTypingNotifications && typingNames.isNotEmpty() ->
                    if (isDm && typingNames.size == 1) TypingInDm else Typing(typingNames)
                isDm -> presence?.let(::PresenceLine) ?: Empty
                memberCount != null && memberCount >= 1 -> Members(memberCount)
                else -> Empty
            }
        }
    }
}
