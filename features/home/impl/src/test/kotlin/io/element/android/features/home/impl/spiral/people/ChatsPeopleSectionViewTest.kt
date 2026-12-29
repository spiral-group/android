/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.home.impl.spiral.people

import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.R
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.features.home.impl.search.GlobalSearchResults
import io.element.android.features.home.impl.search.GlobalSearchView
import io.element.android.features.home.impl.search.aGlobalSearchState
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EnsureNeverCalledWithTwoParams
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Test
import org.robolectric.annotation.Config

class ChatsPeopleSectionViewTest : RobolectricTest() {
    private val melnyk = SearchPerson(MatrixUser(UserId("@olena.m:spiral.md"), "Olena Melnyk"), null)
    private val koval = SearchPerson(MatrixUser(UserId("@olena.k:spiral.md"), "Olena Koval"), RoomId("!koval"))
    private val trip = aRoomListRoomSummary(id = "!trip", name = "Olena, Ihor and 3 others")

    @Test
    fun `people come under the chats, and a tap selects the person`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ChatsPeopleEvent>()
        setSearch(rooms = listOf(trip), people = aPeopleState(PeopleSection.People(persistentListOf(melnyk, koval)), events))
        // The segment, and the header over the chats
        assertThat(onAllText(R.string.screen_search_tab_chats)).isEqualTo(2)
        onNodeWithText(activity!!.getString(SpiralStrings.screen_search_people_title)).assertIsDisplayed()
        onNodeWithText(activity!!.getString(SpiralStrings.screen_search_people_new_chat)).assertIsDisplayed()
        onNodeWithText(" · " + activity!!.getString(SpiralStrings.screen_search_people_has_chat), substring = true).assertIsDisplayed()
        onNodeWithText("Olena Melnyk").performClick()
        events.assertSingle(ChatsPeopleEvent.SelectPerson(melnyk))
    }

    // «@olena.k2:… · …» in Persian: the language's separator, since a «·» beside its digits reads as a zero
    @Test
    @Config(qualifiers = "fa")
    fun `a person's handle and status join with the language's separator`() = runAndroidComposeUiTest<ComponentActivity> {
        setSearch(rooms = emptyList(), people = aPeopleState(PeopleSection.People(persistentListOf(koval))))
        val status = activity!!.getString(SpiralStrings.screen_search_people_has_chat)
        onNodeWithText("\u2069\u060C $status", substring = true).assertIsDisplayed()
    }

    @Test
    fun `people found under no chats take the place of «No results»`() = runAndroidComposeUiTest<ComponentActivity> {
        setSearch(rooms = emptyList(), people = aPeopleState(PeopleSection.People(persistentListOf(melnyk))))
        onNodeWithText("Olena Melnyk").assertIsDisplayed()
        assertThat(onAllText(CommonStrings.common_no_results)).isEqualTo(0)
    }

    @Test
    fun `with nobody found «No results» stays`() = runAndroidComposeUiTest<ComponentActivity> {
        setSearch(rooms = emptyList(), people = aPeopleState(PeopleSection.Hidden))
        onNodeWithText(activity!!.getString(CommonStrings.common_no_results)).assertIsDisplayed()
        assertThat(onAllText(SpiralStrings.screen_search_people_title)).isEqualTo(0)
    }

    @Test
    fun `a person's row says what a tap does`() = runAndroidComposeUiTest<ComponentActivity> {
        setSearch(rooms = emptyList(), people = aPeopleState(PeopleSection.People(persistentListOf(melnyk, koval))))
        val labels = onAllNodes(hasClickAction()).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsActions.OnClick)?.label }
        assertThat(labels).containsAtLeast(
            activity!!.getString(SpiralStrings.screen_search_people_new_chat),
            activity!!.getString(SpiralStrings.screen_agent_in_room_open_chat),
        )
    }

    private fun AndroidComposeUiTest<ComponentActivity>.onAllText(resId: Int) =
        onAllNodes(hasText(activity!!.getString(resId))).fetchSemanticsNodes().size

    private fun aPeopleState(section: PeopleSection, events: EventsRecorder<ChatsPeopleEvent> = EventsRecorder(expectEvents = false)) =
        ChatsPeopleState(section = section, showsChatsHeader = true, openChat = AsyncAction.Uninitialized, eventSink = events)

    private fun AndroidComposeUiTest<ComponentActivity>.setSearch(
        rooms: List<RoomListRoomSummary>,
        people: ChatsPeopleState,
    ) {
        val state = aGlobalSearchState(
            isSearchActive = true,
            queryState = TextFieldState("olena"),
            results = AsyncData.Success(GlobalSearchResults.RoomListResults(rooms.toImmutableList())),
        )
        setContent {
            GlobalSearchView(
                state = state,
                onSelectSearchResult = EnsureNeverCalledWithTwoParams(),
                people = people.copy(showsChatsHeader = rooms.isNotEmpty())
            )
        }
    }
}
