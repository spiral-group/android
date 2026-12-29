/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.common.truth.Truth.assertThat
import io.element.android.features.contactstab.impl.call.ContactCallEnd
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.features.hometabs.api.SettingsTarget
import io.element.android.features.startchat.api.ConfirmingStartDmWithMatrixUser
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import io.element.android.libraries.matrix.ui.R as MatrixUiR

@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "w360dp-h640dp")
class ContactsViewTest : RobolectricTest() {
    private val events = mutableListOf<ContactsEvent>()
    private val routes = mutableListOf<HomeRoute>()
    private val called = mutableListOf<ContactCallEnd>()
    private var time = 10_000L
    private val scope = object : HomeTabScope {
        override val bottomBarPadding = PaddingValues()
        override val reselections = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        override fun open(route: HomeRoute) {
            routes += route
        }
    }
    private val iryna = aContactPerson("iryna.b", "Iryna Bondar")

    private val calls get() = events.filterIsInstance<ContactsEvent.Call>()

    private fun aState(content: ContactsContent = aPeopleContent(), call: AsyncAction<ContactCallEnd> = AsyncAction.Uninitialized) =
        aContactsState(content = content, call = call, eventSink = { events += it })

    private fun AndroidComposeUiTest<ComponentActivity>.setView(state: () -> ContactsState) = setContent {
        ContactsView(state = state(), scope = scope, contentPadding = PaddingValues(), now = { time })
        ContactsOverlay(state = state(), onCallEnd = { called += it })
    }

    private fun AndroidComposeUiTest<ComponentActivity>.row(name: String) = onNode(hasContentDescription(name, substring = true))

    private fun AndroidComposeUiTest<ComponentActivity>.string(id: Int) = activity!!.getString(id)

    /** The two buttons at the end of a row. */
    private fun AndroidComposeUiTest<ComponentActivity>.tapCall(name: String, isAudio: Boolean) =
        row(name).performTouchInput { click(Offset(width - (if (isAudio) 76 else 28) * density, centerY)) }

    @Test
    fun `the buttons of a row call its person, audio and video, assistants too, and a second tap is the same one`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val state = aState()
            setView { state }
            tapCall("Iryna", isAudio = true)
            tapCall("Iryna", isAudio = true)
            time += SECOND_TAP_MILLIS
            tapCall("Nova", isAudio = false)
            waitForIdle()
            assertThat(calls.map { it.person.name to it.isAudio }).containsExactly("Iryna Bondar" to true, "Nova" to false).inOrder()
            assertThat(routes).isEmpty()
        }

    @Test
    fun `a tap on the row opens the profile`() = runAndroidComposeUiTest<ComponentActivity> {
        val state = aState()
        setView { state }
        row("Iryna").performTouchInput { click(Offset(100 * density, centerY)) }
        assertThat(routes).containsExactly(HomeRoute.Link(PermalinkData.UserLink(iryna.userId)))
        assertThat(calls).isEmpty()
    }

    @Test
    fun `a tap as somebody takes the place under the finger calls nobody`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aState(aPeopleContent(found = FoundSection.Looking)))
        setView { state }
        waitForIdle()
        time += 5_000
        state = aState(aPeopleContent(found = FoundSection.Found(persistentListOf(aContactPerson("olena", "Olena Koval")))))
        waitForIdle()
        tapCall("Olena", isAudio = true)
        tapCall("Iryna", isAudio = true)
        assertThat(calls).isEmpty()
        time += MOVED_ROWS_MILLIS
        tapCall("Iryna", isAudio = true)
        assertThat(calls.map { it.person }).containsExactly(iryna)
    }

    @Test
    fun `a screen reader hears one element for a row, with the calls among its actions`() = runAndroidComposeUiTest<ComponentActivity> {
        val state = aState()
        setView { state }
        val config = row("Iryna").fetchSemanticsNode().config
        assertThat(config[SemanticsProperties.ContentDescription].single()).isEqualTo("Iryna Bondar, @iryna.b")
        assertThat(config[SemanticsActions.CustomActions].map { it.label }).containsExactly("Voice call", "Video call").inOrder()
        assertThat(config[SemanticsActions.OnClick].label).isEqualTo("View profile")
        config[SemanticsActions.CustomActions].last().action()
        assertThat(calls.map { it.person.name to it.isAudio }).containsExactly("Iryna Bondar" to false)
        assertThat(row("Nova").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()).isEqualTo("Nova, Assistant")
    }

    @Test
    fun `each card has its words and its way`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aState(aPeopleContent(card = ContactsCard.FindPeople)))
        setView { state }
        onNodeWithText(string(SpiralStrings.screen_contacts_find_message)).assertIsDisplayed()
        onNodeWithText(string(CommonStrings.action_continue)).performClick()
        assertThat(events).contains(ContactsEvent.AskPermission)
        state = aState(aPeopleContent(card = ContactsCard.AddNumber))
        onNodeWithText(string(SpiralStrings.screen_phone_number_add)).performClick()
        assertThat(routes).containsExactly(HomeRoute.Settings(SettingsTarget.PhoneNumber))
        state = aState(aPeopleContent(found = FoundSection.Nobody))
        onNodeWithText(string(SpiralStrings.screen_invite_people_title)).performClick()
        assertThat(routes.last()).isEqualTo(HomeRoute.Settings(SettingsTarget.InviteToSpiral))
        state = aState(aPeopleContent(found = FoundSection.Failed))
        onNodeWithText(string(SpiralStrings.screen_contacts_check_failed_title)).assertIsDisplayed()
        onNodeWithText(string(SpiralStrings.screen_contacts_check_failed_message)).assertIsDisplayed()
        onNodeWithText(string(CommonStrings.action_retry)).performClick()
        assertThat(events).contains(ContactsEvent.Refresh)
    }

    @Test
    fun `the ask for the contacts says what is sent and what Spiral adds, and the rest is in the app behind its (i)`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val state = aState(aPeopleContent(card = ContactsCard.FindPeople))
            setView { state }
            val buttons = string(SpiralStrings.screen_contacts_find_buttons_android)
            val privacy = string(SpiralStrings.screen_contacts_find_privacy)
            // The sentence about the buttons in the Contacts app is Android's own; it follows what is sent
            val message = onNodeWithText(string(SpiralStrings.screen_contacts_find_message)).getBoundsInRoot()
            assertThat(onNodeWithText(buttons).assertIsDisplayed().getBoundsInRoot().top).isAtLeast(message.bottom)
            onNodeWithText(privacy).assertDoesNotExist()
            onNodeWithContentDescription(string(CommonStrings.action_learn_more))
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
                .performClick()
            onNodeWithText(privacy).assertIsDisplayed()
            // Said on the card, so not again behind the (i)
            onAllNodesWithText(buttons).assertCountEquals(1)
            assertThat(events).doesNotContain(ContactsEvent.AskPermission)
            assertThat(routes).isEmpty()
        }

    @Test
    fun `a day's limit is said over the people, and only then`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aState(aPeopleContent()))
        setView { state }
        onNodeWithText(string(SpiralStrings.screen_contacts_limit_reached)).assertDoesNotExist()
        state = aState(aPeopleContent(isLimitReached = true))
        onNodeWithText(string(SpiralStrings.screen_contacts_limit_reached)).assertIsDisplayed()
    }

    @Test
    fun `a search goes over the book's names, their own names and handles, of everybody, by Rust's rule`() {
        val found = aContactPerson("ok", "Neighbour", ownName = "Olena Koval")
        val asked = mutableListOf<Pair<String, List<String>>>()
        val people = aPeopleContent(found = FoundSection.Found(persistentListOf(found)))
        val answer = people.answering("koval") { query, names ->
            asked += query to names
            "Olena Koval" in names || "Nova" in names
        }
        assertThat(asked).containsExactly(
            "koval" to listOf("Neighbour", "Olena Koval", "@ok"),
            "koval" to listOf("Iryna Bondar", "Iryna Bondar", "@iryna.b"),
            "koval" to listOf("Maksym Hnatiuk", "Maksym Hnatiuk", "@maks"),
            "koval" to listOf("Nova", "Nova", "@assistant-nova"),
        ).inOrder()
        // The found first, one's assistants last, as on the side
        assertThat(answer.people.map { it.name }).containsExactly("Neighbour", "Nova").inOrder()
        assertThat(answer.query).isEqualTo("koval")
        val words = "$answer ${PeopleAnswer(answer) {}}"
        listOf("koval", "Neighbour", "Nova", "@").forEach { assertThat(words).doesNotContain(it) }
    }

    @Test
    fun `nobody is nobody only once the chats are read and the phone book's first round is over`() {
        fun isWhole(content: ContactsContent.People) = content.answering("zzz") { _, _ -> false }.isWhole
        assertThat(isWhole(aPeopleContent())).isTrue()
        assertThat(isWhole(aPeopleContent(found = FoundSection.Failed))).isTrue()
        assertThat(isWhole(aPeopleContent().copy(areChatsKnown = false))).isFalse()
        assertThat(isWhole(aPeopleContent(found = FoundSection.Looking))).isFalse()
    }

    @Test
    fun `whoever was found opens and calls as on the side, when the list lets a tap call`() = runAndroidComposeUiTest<ComponentActivity> {
        val answer = PeopleAnswer(FoundPeople("iry", persistentListOf(iryna), isWhole = true)) { events += it }
        assertThat(answer.ids).containsExactly(iryna.userId.value)
        var mayCall = false
        var isEnabled by mutableStateOf(true)
        setContent { LazyColumn { with(answer) { rows(scope, isEnabled, mayCall = { mayCall }, mayCallByName = { true }) } } }
        tapCall("Iryna", isAudio = true)
        assertThat(calls).isEmpty()
        mayCall = true
        tapCall("Iryna", isAudio = true)
        row("Iryna").fetchSemanticsNode().config[SemanticsActions.CustomActions].last().action()
        assertThat(calls.map { it.isAudio }).containsExactly(true, false).inOrder()
        row("Iryna").performTouchInput { click(Offset(100 * density, centerY)) }
        assertThat(routes).containsExactly(HomeRoute.Link(PermalinkData.UserLink(iryna.userId)))
        assertThat(events).contains(ContactsEvent.Seen(iryna.userId))
        // Calls are being chosen beside them
        isEnabled = false
        waitForIdle()
        tapCall("Iryna", isAudio = true)
        assertThat(calls).hasSize(2)
        // Nor are they opened: the ticks would be lost
        row("Iryna").assertIsNotEnabled().performTouchInput { click(Offset(100 * density, centerY)) }
        assertThat(routes).hasSize(1)
        assertThat(row("Iryna").fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty()).isEmpty()
    }

    @Test
    fun `the question before a new chat says that no call starts yet`() = runAndroidComposeUiTest<ComponentActivity> {
        val asked = ConfirmingStartDmWithMatrixUser(MatrixUser(iryna.userId, "Olena Koval"), isUserIdentityUnknown = true)
        setContent { AskBeforeNewChat(asked = asked, onYes = {}, onDismiss = {}) }
        val description = string(MatrixUiR.string.screen_bottom_sheet_create_dm_unknown_user_content)
        onNodeWithText("$description\n\n${string(SpiralStrings.screen_contacts_call_after_invite)}").assertIsDisplayed()
    }

    @Test
    fun `«Starting chat…» can be cancelled, and then nobody is called`() = runAndroidComposeUiTest<ComponentActivity> {
        val state = aState(call = AsyncAction.Loading)
        setView { state }
        onNodeWithText(string(CommonStrings.common_starting_chat)).assertIsDisplayed()
        assertThat(events).doesNotContain(ContactsEvent.Left)
        onNodeWithText(string(CommonStrings.action_cancel)).performClick()
        waitForIdle()
        assertThat(events).contains(ContactsEvent.Left)
    }

    /** With real text, as lines have no real height without it. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the first rows come in where the placeholders stood`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aState(ContactsContent.Placeholders))
        setView { state }
        val placeholder = onAllNodesWithTag(TestTags.spiralContactsPlaceholder.value, useUnmergedTree = true)[0].getBoundsInRoot()
        state = aState()
        waitForIdle()
        val first = row("Iryna").getBoundsInRoot()
        assertThat(first.top.value).isWithin(1f).of(placeholder.top.value)
        assertThat(first.height.value).isWithin(1f).of(placeholder.height.value)
    }

    @Test
    fun `people that come over the list are seen while it is at its top, and move nothing further down`() = runAndroidComposeUiTest<ComponentActivity> {
        val chats = List(60) { aContactPerson("person$it", "Person $it.") }
        var state by mutableStateOf(aState(aPeopleContent(chats = chats)))
        setView { state }
        waitForIdle()
        val found = List(5) { aContactPerson("found$it", "Found $it.") }.toImmutableList()
        state = aState(aPeopleContent(chats = chats, found = FoundSection.Found(found)))
        waitForIdle()
        row("Found 0.").assertIsDisplayed()
        state = aState(aPeopleContent(chats = chats))
        waitForIdle()
        onNodeWithTag(TestTags.spiralContactsList.value).performScrollToIndex(40)
        row("Person 40.").assertIsDisplayed()
        state = aState(aPeopleContent(chats = chats, found = FoundSection.Found(found)))
        waitForIdle()
        row("Person 40.").assertIsDisplayed()
    }

    @Test
    fun `only rows in sight ask for their picture`() = runAndroidComposeUiTest<ComponentActivity> {
        val chats = List(300) { aContactPerson("person$it", "Person $it.") }
        val state = aState(aPeopleContent(chats = chats))
        setView { state }
        waitForIdle()
        assertThat(events.filterIsInstance<ContactsEvent.Seen>().size).isIn(5..20)
    }

    @Test
    fun `a chat that is ready starts the call once`() = runAndroidComposeUiTest<ComponentActivity> {
        val call = ContactCallEnd.Call(A_ROOM_ID, isAudio = true)
        val state = aState(call = AsyncAction.Success(call))
        setView { state }
        waitForIdle()
        assertThat(called).containsExactly(call)
        assertThat(events).contains(ContactsEvent.ResetCall)
    }

    @Test
    fun `before a new chat the person is asked, as «Message» on the profile does`() = runAndroidComposeUiTest<ComponentActivity> {
        val olena = MatrixUser(iryna.userId, "Olena Koval")
        val state = aState(call = ConfirmingStartDmWithMatrixUser(olena, isUserIdentityUnknown = false))
        setView { state }
        waitForIdle()
        assertThat(called).isEmpty()
        onNodeWithText(string(MatrixUiR.string.screen_bottom_sheet_create_dm_confirmation_button_title)).performClick()
        waitForIdle()
        assertThat(events).contains(ContactsEvent.MakeChat)
    }

    @Test
    fun `an app that goes to the background says so, though nothing leaves the screen`() = runAndroidComposeUiTest<ComponentActivity> {
        val owner = FakeLifecycleOwner(Lifecycle.State.RESUMED)
        val state = aState()
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                ContactsOverlay(state = state, onCallEnd = {})
            }
        }
        waitForIdle()
        runOnUiThread { owner.givenState(Lifecycle.State.STARTED) }
        waitForIdle()
        assertThat(events).doesNotContain(ContactsEvent.Stopped)
        runOnUiThread { owner.givenState(Lifecycle.State.CREATED) }
        waitForIdle()
        assertThat(events).contains(ContactsEvent.Stopped)
        assertThat(events).doesNotContain(ContactsEvent.Left)
    }

    @Test
    fun `leaving the side is told, so that nobody is called after it`() = runAndroidComposeUiTest<ComponentActivity> {
        var isShown by mutableStateOf(true)
        val state = aState()
        setContent {
            if (isShown) ContactsOverlay(state = state, onCallEnd = {})
        }
        waitForIdle()
        assertThat(events).doesNotContain(ContactsEvent.Left)
        isShown = false
        waitForIdle()
        assertThat(events).contains(ContactsEvent.Left)
    }
}
