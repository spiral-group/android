/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl.everyone

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralinvite.impl.personId
import io.element.android.features.spiralinvite.impl.personOf
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.toImmutableList
import org.junit.Test
import org.robolectric.annotation.Config

/** Everyone you invited (1.0.1): what a tap, the end of the list and a failure do. */
@Config(qualifiers = "w411dp-h800dp")
class EveryoneViewTest : RobolectricTest() {
    private val events = mutableListOf<EveryoneEvent>()
    private val opened = mutableListOf<UserId>()
    private var content: EveryoneContent by mutableStateOf(EveryoneContent.Loading)
    private var fontScale by mutableFloatStateOf(1f)

    @Test
    fun `a person is one stop with their name and the day, and a tap opens their profile`() = show(somePeople(count = 3, more = MorePeople.None)) {
        onAllNodesWithTag(EVERYONE_PERSON_TAG).onFirst().assertHeightIsAtLeast(48.dp)
        onNode(hasText("Sofia Moroz") and hasText("24 December")).performClick()
        assertThat(opened).containsExactly(personId(0))
        onNodeWithTag(EVERYONE_MORE_TAG).assertDoesNotExist()
    }

    @Test
    fun `only who is in sight or about to be is looked up, and the next page is asked for near the end`() =
        show(somePeople(count = 50, more = MorePeople.Ready)) {
            // Flung past, nobody is
            assertThat(peopleShown()).isEmpty()
            mainClock.advanceTimeBy(100)
            assertThat(peopleShown().size).isIn(8..16)
            assertThat(events).doesNotContain(EveryoneEvent.LoadMore)
            onNodeWithTag(EVERYONE_LIST_TAG).performScrollToIndex(38)
            mainClock.advanceTimeBy(100)
            waitForIdle()
            assertThat(events.count { it == EveryoneEvent.LoadMore }).isEqualTo(1)
            assertThat(peopleShown()).doesNotContain(personId(25))
        }

    @Test
    fun `while a page is read and after it failed nothing asks again by itself, and Retry does`() = show(somePeople(count = 4, more = MorePeople.Loading)) {
        assertThat(events).doesNotContain(EveryoneEvent.LoadMore)
        val rows = rows()
        val loading = onNodeWithTag(EVERYONE_MORE_TAG).getUnclippedBoundsInRoot()
        content = somePeople(count = 4, more = MorePeople.Failed)
        waitForIdle()
        assertThat(events).doesNotContain(EveryoneEvent.LoadMore)
        assertThat(rows()).isEqualTo(rows)
        assertThat(onNodeWithTag(EVERYONE_MORE_TAG).getUnclippedBoundsInRoot().top).isEqualTo(loading.top)
        onNodeWithText("Sofia Moroz").assertExists()
        onNodeWithText("Retry").performClick()
        assertThat(events.last()).isEqualTo(EveryoneEvent.LoadMore)
    }

    @Test
    fun `a list shorter than the screen asks for its next page at once`() = show(somePeople(count = 4, more = MorePeople.Ready)) {
        assertThat(events).contains(EveryoneEvent.LoadMore)
    }

    @Test
    fun `a page that brought nobody new is followed by the next one`() = show(somePeople(count = 4, more = MorePeople.Ready)) {
        assertThat(events.count { it == EveryoneEvent.LoadMore }).isEqualTo(1)
        content = somePeople(count = 4, more = MorePeople.Loading)
        waitForIdle()
        assertThat(events.count { it == EveryoneEvent.LoadMore }).isEqualTo(1)
        content = somePeople(count = 4, more = MorePeople.Ready)
        waitForIdle()
        assertThat(events.count { it == EveryoneEvent.LoadMore }).isEqualTo(2)
    }

    @Test
    fun `newcomers are seen over a list at its top, and don't move the place in a list that was scrolled`() {
        val people = somePeople(count = 40, more = MorePeople.None)
        val newcomer = people.people.first().copy(userId = personId(999), user = personOf(personId(999)))
        val withNewcomer = people.copy(people = (listOf(newcomer) + people.people).toImmutableList())
        show(people) {
            content = withNewcomer
            waitForIdle()
            onNodeWithText("Name of ${personId(999).value}").assertIsDisplayed()
        }
        show(people) {
            onNodeWithTag(EVERYONE_LIST_TAG).performScrollToIndex(20)
            val person = onNode(hasText("Sofia Moroz") and hasText("18 December"))
            val before = person.getUnclippedBoundsInRoot()
            content = withNewcomer
            waitForIdle()
            assertThat(person.getUnclippedBoundsInRoot()).isEqualTo(before)
            onNodeWithText("Name of ${personId(999).value}").assertDoesNotExist()
        }
    }

    @Test
    fun `a failed first page has its Retry, and says nothing of nobody`() = show(EveryoneContent.Failed) {
        onNodeWithText("Nobody invited yet").assertDoesNotExist()
        onNodeWithText("Retry").performClick()
        assertThat(events).containsExactly(EveryoneEvent.Retry)
    }

    @Test
    fun `everybody is gone since`() = show(somePeople(count = 0, more = MorePeople.None)) {
        onNodeWithText("Nobody invited yet").assertExists()
    }

    @Test
    fun `a row keeps its height when the name comes`() = show(somePeople(count = 2, more = MorePeople.None)) {
        listOf(1f, 2f).forEach {
            fontScale = it
            content = somePeople(count = 2, more = MorePeople.None, unread = 2)
            waitForIdle()
            val before = rows()
            content = somePeople(count = 2, more = MorePeople.None)
            waitForIdle()
            onNodeWithText("Sofia Moroz").assertExists()
            assertThat(rows()).isEqualTo(before)
        }
    }

    private fun peopleShown() = events.filterIsInstance<EveryoneEvent.PersonShown>().map { it.userId }

    private fun AndroidComposeUiTest<ComponentActivity>.rows() = onAllNodesWithTag(EVERYONE_PERSON_TAG).fetchSemanticsNodes().map { it.boundsInRoot }

    private fun show(first: EveryoneContent, check: AndroidComposeUiTest<ComponentActivity>.() -> Unit) {
        content = first
        runAndroidComposeUiTest<ComponentActivity> {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    EveryoneView(state = EveryoneState(content) { events += it }, onOpenUser = { opened += it }, onBackClick = {})
                }
            }
            waitForIdle()
            check()
        }
    }
}
