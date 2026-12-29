/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.people

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.features.home.impl.search.GlobalSearchResults
import io.element.android.features.home.impl.search.GlobalSearchState
import io.element.android.features.home.impl.search.aGlobalSearchState
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** Chats' search as it is drawn with people: Element's search state and ours. */
internal data class ChatsPeopleSearchPreview(val search: GlobalSearchState, val people: ChatsPeopleState)

internal class ChatsPeopleSearchPreviewParam : PreviewParameterProvider<ChatsPeopleSearchPreview> {
    private val koval = MatrixUser(UserId("@olena.k:spiral.md"), "Olena Koval")
    private val melnyk = MatrixUser(UserId("@olena.m:spiral.md"), "Olena Melnyk")
    private val shevchuk = MatrixUser(UserId("@shevchuk:spiral.md"), "Olena Shevchuk")
    private val kovalChat = aRoomListRoomSummary(
        id = "!koval:spiral.md",
        name = "Olena Koval",
        isDirect = true,
        heroes = listOf(AvatarData(koval.userId.value, koval.displayName, size = AvatarSize.RoomListItem)),
    )
    private val trip = aRoomListRoomSummary(id = "!trip:spiral.md", name = "Olena, Ihor and 3 others")

    override val values: Sequence<ChatsPeopleSearchPreview>
        get() = sequenceOf(
            // Chats and people
            aState(
                query = "olena",
                rooms = listOf(kovalChat, trip),
                section = PeopleSection.People(persistentListOf(SearchPerson(melnyk, null), SearchPerson(shevchuk, null))),
            ),
            // People only: one has a chat the room filter didn't find by the handle
            aState(
                query = "@olena",
                rooms = emptyList(),
                section = PeopleSection.People(persistentListOf(SearchPerson(koval, RoomId("!elsewhere:spiral.md")), SearchPerson(melnyk, null))),
            ),
            // The first answer is late
            aState(query = "olen", rooms = listOf(trip), section = PeopleSection.Loading),
            // Long names, and a person without one
            aState(
                query = "oleksandra",
                rooms = listOf(trip.copy(name = "Oleksandra Kostiantynivna Zaporozhets-Shevchenko and the whole family")),
                section = PeopleSection.People(
                    persistentListOf(
                        SearchPerson(
                            MatrixUser(UserId("@oleksandra.kostiantynivna.zaporozhets:spiral.md"), "Oleksandra Kostiantynivna Zaporozhets-Shevchenko"),
                            RoomId("!long:spiral.md"),
                        ),
                        SearchPerson(MatrixUser(UserId("@oleksandra.with.a.very.long.handle.indeed:spiral.md")), null),
                    )
                ),
            ),
        )

    private fun aState(query: String, rooms: List<RoomListRoomSummary>, section: PeopleSection) = ChatsPeopleSearchPreview(
        search = aGlobalSearchState(
            isSearchActive = true,
            queryState = TextFieldState(query),
            results = AsyncData.Success(GlobalSearchResults.RoomListResults(rooms.toImmutableList())),
        ),
        people = ChatsPeopleState(
            section = section,
            showsChatsHeader = rooms.isNotEmpty(),
            openChat = AsyncAction.Uninitialized,
            eventSink = {},
        ),
    )
}
