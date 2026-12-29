/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl

import androidx.compose.runtime.Immutable
import io.element.android.features.contactstab.impl.call.ContactCallEnd
import io.element.android.features.contactstab.impl.people.ContactPerson
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.collections.immutable.ImmutableList

data class ContactsState(
    val content: ContactsContent,
    /** The person pulled the list down, and what they asked for is on its way. */
    val isRefreshing: Boolean,
    val call: AsyncAction<ContactCallEnd>,
    val eventSink: (ContactsEvent) -> Unit,
)

@Immutable
sealed interface ContactsContent {
    /** The first frames: nothing is known, and it won't be long. */
    data object Waiting : ContactsContent

    data object Placeholders : ContactsContent

    /**
     * @property card what the person can do to see their contacts here.
     * @property found «Already on Spiral».
     * @property chats who one has a direct chat with.
     * @property assistants one's own.
     * @property empty nobody to show but one's assistants.
     * @property isLimitReached the day's lookups ended before the phone book did: the rest is checked tomorrow. No error.
     * @property areChatsKnown the chats were read: somebody who isn't among them has none.
     */
    data class People(
        val card: ContactsCard?,
        val found: FoundSection,
        val chats: ImmutableList<ContactPerson>,
        val assistants: ImmutableList<ContactPerson>,
        val empty: ContactsEmpty?,
        val isLimitReached: Boolean = false,
        val areChatsKnown: Boolean = true,
    ) : ContactsContent {
        override fun toString(): String = "People($card, $found, chats=${chats.size}, assistants=${assistants.size}, $empty)"
    }
}

enum class ContactsCard {
    /** «See who you know here»: the account has no number, and only somebody with one may look others up. */
    AddNumber,

    /** «Find people you know»: Spiral's own words before the system's window. */
    FindPeople,

    /** «No access to your contacts». */
    NoAccess,
}

/** «Already on Spiral». */
@Immutable
sealed interface FoundSection {
    /** Nothing to say: the feature isn't there, a card says what to do first, or part of the book waits for tomorrow. */
    data object Hidden : FoundSection

    /** The first round is on its way. */
    data object Looking : FoundSection

    data class Found(val people: ImmutableList<ContactPerson>) : FoundSection {
        override fun toString(): String = "Found(${people.size})"
    }

    /** The whole phone book was asked about, and nobody of it is here. */
    data object Nobody : FoundSection

    /** The round failed and there is nobody from before: that isn't «nobody». */
    data object Failed : FoundSection
}

enum class ContactsEmpty {
    /** Everything was read, and there is nobody. */
    Nobody,

    /** The chats aren't read yet: only what will be here is said. */
    NotKnown,
}

sealed interface ContactsEvent {
    /** «Continue» on Spiral's own words. */
    data object AskPermission : ContactsEvent

    data object Refresh : ContactsEvent

    /** The row of [userId] is in sight. */
    data class Seen(val userId: UserId) : ContactsEvent {
        override fun toString(): String = "Seen"
    }

    data class Call(val person: ContactPerson, val isAudio: Boolean) : ContactsEvent
    data object ResetCall : ContactsEvent

    /** Yes to the sheet that asks before a new chat. */
    data object MakeChat : ContactsEvent

    /** The app isn't on the screen any more. */
    data object Stopped : ContactsEvent

    /** The person went to another side or tab, or to a screen over Home: nobody is called after it. */
    data object Left : ContactsEvent
}
