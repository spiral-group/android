/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import io.element.android.features.callstab.api.ContactsAnswer
import io.element.android.features.contactstab.impl.people.ContactPerson
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/**
 * Of everybody Contacts shows, whoever answers to [query], in its order.
 *
 * @param query trimmed, and not empty.
 * @param nameAnswers Rust's rule, the calls' own.
 */
internal fun ContactsContent.People.answering(query: String, nameAnswers: (String, List<String>) -> Boolean): FoundPeople {
    val onSpiral = (found as? FoundSection.Found)?.people.orEmpty()
    return FoundPeople(
        query = query,
        people = (onSpiral + chats + assistants).filter { nameAnswers(query, it.searchedNames) }.toImmutableList(),
        // The first round of the phone book may still bring somebody
        isWhole = areChatsKnown && found != FoundSection.Looking,
    )
}

/** Who was found; no call is started from here without [onEvent]. */
internal data class FoundPeople(
    val query: String,
    val people: ImmutableList<ContactPerson>,
    val isWhole: Boolean,
) {
    /** Neither the query nor a name. */
    override fun toString(): String = "FoundPeople(${people.size}, $isWhole)"
}

internal class PeopleAnswer(private val found: FoundPeople, private val onEvent: (ContactsEvent) -> Unit) : ContactsAnswer {
    override val query = found.query
    override val ids = found.people.map { it.userId.value }
    override val isWhole = found.isWhole

    override fun LazyListScope.rows(scope: HomeTabScope, isEnabled: Boolean, mayCall: () -> Boolean, mayCallByName: () -> Boolean) {
        val actions = contactRowActions(scope, onEvent, mayCall, mayCallByName)
        items(found.people, key = { it.userId.value }, contentType = { "person" }) { person ->
            ContactRowView(person, actions, isEnabled = isEnabled)
        }
    }

    override fun toString(): String = "PeopleAnswer(${ids.size})"
}

/** What a row does, on Contacts' side and in a search. */
internal fun contactRowActions(
    scope: HomeTabScope,
    onEvent: (ContactsEvent) -> Unit,
    mayCall: () -> Boolean,
    mayCallByName: () -> Boolean,
) = ContactRowActions(
    onSeen = { onEvent(ContactsEvent.Seen(it.userId)) },
    // The profile, as a link to them opens it: it has their chat
    onOpen = { scope.open(HomeRoute.Link(PermalinkData.UserLink(it.userId))) },
    onCall = { person, isAudio -> if (mayCall()) onEvent(ContactsEvent.Call(person, isAudio)) },
    onNamedCall = { person, isAudio -> if (mayCallByName()) onEvent(ContactsEvent.Call(person, isAudio)) },
)
