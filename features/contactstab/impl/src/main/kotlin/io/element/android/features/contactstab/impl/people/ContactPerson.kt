/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl.people

import androidx.compose.runtime.Immutable
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.collections.immutable.ImmutableList

/**
 * A row of Contacts.
 *
 * @property userId who they are on Spiral.
 * @property name the phone book's for its people, else the person's own; null without one, and their ID shows.
 * @property ownName what they call themselves, for the search, when [name] is the book's.
 * @property avatar their picture on Spiral, not the phone book's.
 * @property kind an assistant or another agent of one's own says so under the name, where people have their handle.
 */
@Immutable
data class ContactPerson(
    val userId: UserId,
    val name: String?,
    val ownName: String?,
    val avatar: AvatarData,
    val kind: Kind = Kind.Person,
) {
    enum class Kind { Person, Assistant, Agent }

    val handle: String = "@" + userId.value.removePrefix("@").substringBefore(':')

    /** What a search finds them by: as the phone book calls them, as they call themselves, and their handle. */
    val searchedNames: List<String> get() = listOfNotNull(name, ownName, handle)

    override fun toString(): String = "ContactPerson(…)"
}

/**
 * Everyone Contacts can show; each person once, in the first of the three that has them.
 *
 * @property found the phone book's people on Spiral; null while the store hasn't answered or can't be read.
 * @property chats who one has a direct chat with.
 * @property assistants one's own; empty also while they aren't read.
 * @property areChatsKnown the chats were read, so that none is none.
 */
@Immutable
data class ContactLists(
    val found: ImmutableList<ContactPerson>?,
    val chats: ImmutableList<ContactPerson>,
    val assistants: ImmutableList<ContactPerson>,
    val areChatsKnown: Boolean,
) {
    override fun toString(): String = "ContactLists(found=${found?.size}, chats=${chats.size}, assistants=${assistants.size}, $areChatsKnown)"
}
