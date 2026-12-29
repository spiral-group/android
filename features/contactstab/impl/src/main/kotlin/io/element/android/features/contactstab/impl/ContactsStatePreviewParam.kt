/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.contactstab.impl.call.ContactCallEnd
import io.element.android.features.contactstab.impl.people.ContactPerson
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.collections.immutable.toImmutableList

internal class ContactsStatePreviewParam : PreviewParameterProvider<ContactsState> {
    override val values = sequenceOf(
        aContactsState(content = aPeopleContent(found = FoundSection.Found(someFound().toImmutableList()))),
        aContactsState(content = aPeopleContent(card = ContactsCard.FindPeople)),
        aContactsState(content = aPeopleContent(card = ContactsCard.NoAccess)),
        aContactsState(content = aPeopleContent(card = ContactsCard.AddNumber)),
        aContactsState(content = aPeopleContent(found = FoundSection.Looking)),
        aContactsState(content = aPeopleContent(found = FoundSection.Nobody)),
        aContactsState(content = aPeopleContent(found = FoundSection.Failed)),
        aContactsState(content = aPeopleContent(chats = emptyList(), empty = ContactsEmpty.Nobody)),
        aContactsState(content = ContactsContent.Placeholders),
        aContactsState(content = aPeopleContent(found = FoundSection.Found(someFound().toImmutableList()), isLimitReached = true)),
    )
}

internal fun aContactsState(
    content: ContactsContent = aPeopleContent(),
    isRefreshing: Boolean = false,
    call: AsyncAction<ContactCallEnd> = AsyncAction.Uninitialized,
    eventSink: (ContactsEvent) -> Unit = {},
) = ContactsState(content = content, isRefreshing = isRefreshing, call = call, eventSink = eventSink)

internal fun aPeopleContent(
    card: ContactsCard? = null,
    found: FoundSection = FoundSection.Hidden,
    chats: List<ContactPerson> = listOf(aContactPerson("iryna.b", "Iryna Bondar"), aContactPerson("maks", "Maksym Hnatiuk")),
    assistants: List<ContactPerson> = listOf(aContactPerson("assistant-nova", "Nova", kind = ContactPerson.Kind.Assistant)),
    empty: ContactsEmpty? = null,
    isLimitReached: Boolean = false,
) = ContactsContent.People(card, found, chats.toImmutableList(), assistants.toImmutableList(), empty, isLimitReached)

internal fun someFound() = listOf(
    aContactPerson("andriy", "Andriy from the climbing club, second phone"),
    aContactPerson("olena", "Olena Koval"),
    aContactPerson("taras_from_a_long_time_ago_with_a_long_handle", null),
)

internal fun aContactPerson(
    localpart: String,
    name: String?,
    ownName: String? = name,
    kind: ContactPerson.Kind = ContactPerson.Kind.Person,
): ContactPerson {
    val userId = UserId("@$localpart:spiral.md")
    return ContactPerson(
        userId = userId,
        name = name,
        ownName = ownName,
        avatar = AvatarData(id = userId.value, name = name, size = AvatarSize.RoomListItem),
        kind = kind,
    )
}
