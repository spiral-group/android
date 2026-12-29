/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.Lifecycle
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.call.test.FakeElementCallEntryPoint
import io.element.android.features.callstab.api.ContactsAnswer
import io.element.android.features.contactstab.impl.call.ContactCalls
import io.element.android.features.contactstab.impl.lookup.ContactsLookup
import io.element.android.features.contactstab.impl.lookup.FakeContactsWords
import io.element.android.features.contactstab.impl.lookup.LookupProgress
import io.element.android.features.contactstab.impl.people.ContactLists
import io.element.android.features.contactstab.impl.people.ContactPerson
import io.element.android.features.contactstab.impl.people.ContactsPeople
import io.element.android.features.startchat.test.FakeStartDMAction
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.roomlist.RoomList
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupFailure
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupResult
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.libraries.permissions.test.InMemoryPermissionsStore
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.E164
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumberState
import io.element.android.libraries.spiralcontacts.api.PhoneBook
import io.element.android.libraries.spiralcontacts.api.PhoneBookNames
import io.element.android.libraries.spiralcontacts.api.said
import io.element.android.libraries.spiralcontacts.test.FakeContactMatchStore
import io.element.android.libraries.spiralcontacts.test.FakeContactMatcher
import io.element.android.libraries.spiralcontacts.test.FakeOwnPhoneNumber
import io.element.android.libraries.spiralcontacts.test.FakePhoneBook
import io.element.android.libraries.spiralcontacts.test.FakePhoneBookChanges
import io.element.android.libraries.spiralcontacts.test.aKnownNumber
import io.element.android.libraries.spiralcontacts.test.noNumber
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.testCoroutineDispatchers
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class ContactsPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    /** The system: its window answers what the test says when the person taps. */
    private class SystemPermission(var isGranted: Boolean = false, var wasRefused: Boolean = false) : ContactsPermission, ContactsPermissionProvider {
        var asked = 0
        var answer: SystemPermission.() -> Unit = {}
        private var onAnswer: (ContactsPermission) -> Unit = {}

        override fun canRead() = isGranted

        override fun wasRefusedOnce() = wasRefused

        override fun ask() {
            asked++
            answer()
            onAnswer(this)
        }

        @Composable
        override fun rememberContactsPermission(onAnswer: (ContactsPermission) -> Unit): ContactsPermission {
            this.onAnswer = onAnswer
            return this
        }
    }

    private val rooms = FakeDynamicRoomList()
    private val matcher = FakeContactMatcher()
    private val agents = FakeAgentsStore()
    private val lifecycleOwner = FakeLifecycleOwner(Lifecycle.State.RESUMED)
    private val permissionsStore = InMemoryPermissionsStore()

    private fun TestScope.createContactsPresenter(
        system: SystemPermission,
        own: FakeOwnPhoneNumber = FakeOwnPhoneNumber(aKnownNumber()),
        store: FakeContactMatchStore = FakeContactMatchStore(),
        words: FakeContactsWords = FakeContactsWords(accepted = system.isGranted),
    ): ContactsPresenter {
        val client = FakeMatrixClient(sessionId = A_SESSION_ID, roomListService = FakeRoomListService(allRooms = rooms))
        val book = object : PhoneBook by FakePhoneBook() {
            override fun canRead() = system.isGranted
        }
        return ContactsPresenter(
            people = ContactsPeople(client, store, PhoneBookNames { Result.success(emptyMap()) }, agents, testCoroutineDispatchers(), backgroundScope),
            lookup = ContactsLookup(client, matcher, own, book, FakePhoneBookChanges(), store, words, FakeSystemClock(), backgroundScope),
            calls = ContactCalls(client, FakeStartDMAction(), backgroundScope),
            ownNumber = own,
            agentsStore = agents,
            permissionProvider = system,
            permissionsStore = permissionsStore,
            words = words,
            sessionCoroutineScope = backgroundScope,
        )
    }

    private fun aChat() = aRoomSummary(aRoomInfo(isDm = true, heroes = listOf(MatrixUser(UserId("@olena:spiral.md"), "Olena"))))

    private suspend fun TurbineTestContext<ContactsState>.awaitPeople(isIt: (ContactsContent.People) -> Boolean = { true }): ContactsState {
        while (true) awaitItem().let { state -> if ((state.content as? ContactsContent.People)?.let(isIt) == true) return state }
    }

    private suspend fun TurbineTestContext<ContactsState>.awaitCard(card: ContactsCard?) = awaitPeople { it.card == card }

    @Test
    fun `with a number, Spiral's words come first, the system's window on the tap, and the round when it is allowed`() = runTest {
        rooms.summaries.value = listOf(aChat())
        val system = SystemPermission().apply { answer = { isGranted = true } }
        createContactsPresenter(system).testWithLifecycleOwner(lifecycleOwner) {
            val state = awaitCard(ContactsCard.FindPeople)
            assertThat(system.asked).isEqualTo(0)
            assertThat(matcher.rounds).isEmpty()
            state.eventSink(ContactsEvent.AskPermission)
            assertThat((awaitPeople { it.found == FoundSection.Nobody }.content as ContactsContent.People).card).isNull()
            assertThat(system.asked).isEqualTo(1)
            assertThat(matcher.rounds).hasSize(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `another account of the phone is told what is sent too, before its first round, and the system asks nothing`() = runTest {
        rooms.summaries.value = listOf(aChat())
        val system = SystemPermission(isGranted = true)
        createContactsPresenter(system, words = FakeContactsWords(accepted = false)).testWithLifecycleOwner(lifecycleOwner) {
            val state = awaitCard(ContactsCard.FindPeople)
            testScheduler.runCurrent()
            assertThat(matcher.rounds).isEmpty()
            state.eventSink(ContactsEvent.AskPermission)
            assertThat((awaitPeople { it.found == FoundSection.Nobody }.content as ContactsContent.People).card).isNull()
            assertThat(system.asked).isEqualTo(0)
            assertThat(matcher.rounds).hasSize(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `another account of a phone that refused is told too, and then led to Settings`() = runTest {
        rooms.summaries.value = listOf(aChat())
        val system = SystemPermission(wasRefused = true)
        createContactsPresenter(system).testWithLifecycleOwner(lifecycleOwner) {
            awaitCard(ContactsCard.FindPeople).eventSink(ContactsEvent.AskPermission)
            awaitCard(ContactsCard.NoAccess)
            assertThat(system.asked).isEqualTo(0)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a look that throws says it failed, and doesn't stand there loading`() = runTest {
        rooms.summaries.value = listOf(aChat())
        matcher.refreshResult = { error("the FFI") }
        createContactsPresenter(SystemPermission(isGranted = true)).testWithLifecycleOwner(lifecycleOwner) {
            awaitPeople { it.found == FoundSection.Failed }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a no leads to Settings, and what is allowed there is seen on the way back`() = runTest {
        rooms.summaries.value = listOf(aChat())
        val system = SystemPermission().apply { answer = { wasRefused = true } }
        createContactsPresenter(system).testWithLifecycleOwner(lifecycleOwner) {
            awaitCard(ContactsCard.FindPeople).eventSink(ContactsEvent.AskPermission)
            awaitCard(ContactsCard.NoAccess)
            assertThat(matcher.rounds).isEmpty()
            lifecycleOwner.givenState(Lifecycle.State.CREATED)
            system.isGranted = true
            system.wasRefused = false
            lifecycleOwner.givenState(Lifecycle.State.RESUMED)
            awaitPeople { it.found == FoundSection.Nobody }
            assertThat(matcher.rounds).hasSize(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a window closed without an answer may be opened again, and a system that never shows it leads to Settings`() = runTest {
        rooms.summaries.value = listOf(aChat())
        val system = SystemPermission()
        createContactsPresenter(system).testWithLifecycleOwner(lifecycleOwner) {
            val state = awaitCard(ContactsCard.FindPeople)
            state.eventSink(ContactsEvent.AskPermission)
            testScheduler.runCurrent()
            assertThat(system.asked).isEqualTo(1)
            state.eventSink(ContactsEvent.AskPermission)
            awaitCard(ContactsCard.NoAccess)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a permission taken away after it was given leads to Settings, not to a window that doesn't open`() = runTest {
        rooms.summaries.value = listOf(aChat())
        val system = SystemPermission(isGranted = true)
        val store = FakeContactMatchStore(mapOf(A_SESSION_ID to listOf(ContactMatch("id", "key", E164("+380501234567"), UserId("@taras:spiral.md")))))
        val presenter = createContactsPresenter(system, store = store)
        presenter.testWithLifecycleOwner(lifecycleOwner) {
            awaitPeople { it.found is FoundSection.Found }
            lifecycleOwner.givenState(Lifecycle.State.CREATED)
            system.isGranted = false
            lifecycleOwner.givenState(Lifecycle.State.RESUMED)
            val content = awaitCard(ContactsCard.NoAccess).content as ContactsContent.People
            assertThat(content.found).isEqualTo(FoundSection.Hidden)
            // The store is emptied by Rust's rule of a round without the permission
            testScheduler.runCurrent()
            assertThat(matcher.rounds).hasSize(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a server that doesn't know the feature shows the rest, without a card or an error`() = runTest {
        rooms.summaries.value = listOf(aChat())
        val own = FakeOwnPhoneNumber(OwnPhoneNumberState.Unknown, refreshResult = { false })
        createContactsPresenter(SystemPermission(), own).testWithLifecycleOwner(lifecycleOwner) {
            val content = awaitPeople().content as ContactsContent.People
            assertThat(content.card).isNull()
            assertThat(content.found).isEqualTo(FoundSection.Hidden)
            assertThat(content.chats).hasSize(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the list waits for the first answer about the number, but not for ever`() = runTest {
        rooms.summaries.value = listOf(aChat())
        val answer = CompletableDeferred<Unit>()
        val own = FakeOwnPhoneNumber(OwnPhoneNumberState.Unknown, refreshResult = {
            answer.await()
            state.value = aKnownNumber()
            true
        })
        createContactsPresenter(SystemPermission(), own).testWithLifecycleOwner(lifecycleOwner) {
            assertThat(awaitItem().content).isEqualTo(ContactsContent.Waiting)
            while (awaitItem().content != ContactsContent.Placeholders) Unit
            assertThat(testScheduler.currentTime).isEqualTo(placeholderDelay.inWholeMilliseconds)
            awaitCard(null)
            assertThat(testScheduler.currentTime).isEqualTo(firstAnswerWait.inWholeMilliseconds)
            answer.complete(Unit)
            awaitCard(ContactsCard.FindPeople)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `pulling down makes a round and reads the assistants again, and the sign of it goes when it ended`() = runTest {
        rooms.summaries.value = listOf(aChat())
        createContactsPresenter(SystemPermission(isGranted = true)).testWithLifecycleOwner(lifecycleOwner) {
            val state = awaitPeople { it.found == FoundSection.Nobody }
            val before = agents.refreshed.size
            state.eventSink(ContactsEvent.Refresh)
            while (!awaitItem().isRefreshing) Unit
            while (awaitItem().isRefreshing) Unit
            assertThat(matcher.rounds).hasSize(2)
            assertThat(agents.refreshed.drop(before)).containsExactly(AgentsResource.Spaces)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun lists(found: List<ContactPerson>? = emptyList(), chats: List<ContactPerson> = listOf(
        aContactPerson("iryna", "Iryna")
    ), areChatsKnown: Boolean = true) =
        ContactLists(found?.toImmutableList(), chats.toImmutableList(), persistentListOf(), areChatsKnown)

    private fun content(
        result: PhoneLookupResult? = null,
        lists: ContactLists = lists(),
        own: OwnPhoneNumberState = aKnownNumber(),
        access: ContactsAccess = ContactsAccess.Allowed,
        isRunning: Boolean = false,
    ) = lists.toContent(own, access, LookupProgress(looks = 1, isRunning = isRunning, said = result?.said))

    @Test
    fun `«nobody» is said only after a round that asked about the whole book`() {
        val all = PhoneLookupResult.Matched(notAsked = 0, resetsAt = null)
        val part = PhoneLookupResult.Matched(notAsked = 12, resetsAt = null)
        val offline = PhoneLookupResult.Failed(PhoneLookupFailure.Network(mayHaveBeenSent = false))
        val overTheDay = PhoneLookupResult.Failed(PhoneLookupFailure.QuotaReached(null, null))
        val cases = listOf(
            null to FoundSection.Looking,
            all to FoundSection.Nobody,
            part to FoundSection.Hidden,
            overTheDay to FoundSection.Hidden,
            offline to FoundSection.Failed,
            PhoneLookupResult.Failed(PhoneLookupFailure.Server(500)) to FoundSection.Failed,
            PhoneLookupResult.BookUnreadable to FoundSection.Failed,
            PhoneLookupResult.NothingToAsk to FoundSection.Hidden,
        )
        cases.forEach { (result, expected) -> assertWithMessage("$result").that(content(result).found).isEqualTo(expected) }
        // A later round doesn't take back what the last one said
        cases.drop(1).forEach { (result, expected) ->
            assertWithMessage("$result, and another round").that(content(result, isRunning = true).found).isEqualTo(expected)
        }
        assertThat(content(null, isRunning = true).found).isEqualTo(FoundSection.Looking)
    }

    @Test
    fun `a day's limit is told beside whoever was found, and only while the contacts may be looked up`() {
        val part = PhoneLookupResult.Matched(notAsked = 12, resetsAt = null)
        val people = lists(found = listOf(aContactPerson("olena", "Olena")))
        assertThat(content(part, people).isLimitReached).isTrue()
        assertThat(content(part).isLimitReached).isTrue()
        assertThat(content(PhoneLookupResult.Failed(PhoneLookupFailure.QuotaReached(0, null))).isLimitReached).isTrue()
        assertThat(content(PhoneLookupResult.Matched(notAsked = 0, resetsAt = null)).isLimitReached).isFalse()
        assertThat(content(part, access = ContactsAccess.Refused).isLimitReached).isFalse()
        assertThat(content(part, own = noNumber()).isLimitReached).isFalse()
    }

    @Test
    fun `the last result stays whatever the next round came to`() {
        val people = listOf(aContactPerson("olena", "Olena"))
        val offline = PhoneLookupResult.Failed(PhoneLookupFailure.Network(mayHaveBeenSent = false))
        assertThat(content(offline, lists(found = people)).found).isEqualTo(FoundSection.Found(people.toImmutableList()))
        assertThat(content(null, lists(found = people), isRunning = true).found).isEqualTo(FoundSection.Found(people.toImmutableList()))
    }

    @Test
    fun `the number comes before the permission, and its card goes with a number, also one that may not look up now`() {
        val access = ContactsAccess.entries
        access.forEach { assertThat(content(own = noNumber(), access = it).card).isEqualTo(ContactsCard.AddNumber) }
        access.forEach { assertThat(content(own = aKnownNumber().copy(mayLookUp = false), access = it).card).isNull() }
        access.forEach { assertThat(content(own = OwnPhoneNumberState.Unavailable, access = it).card).isNull() }
        access.forEach { assertThat(content(own = OwnPhoneNumberState.Unknown, access = it).card).isNull() }
        assertThat(access.map { content(access = it).card }).containsExactly(null, ContactsCard.FindPeople, ContactsCard.NoAccess).inOrder()
    }

    @Test
    fun `an account whose number went shows nobody found, though the store still has them`() {
        val lists = lists(found = listOf(aContactPerson("olena", "Olena")))
        assertThat(content(lists = lists, own = noNumber()).found).isEqualTo(FoundSection.Hidden)
        assertThat(content(lists = lists, own = OwnPhoneNumberState.Unavailable).found).isEqualTo(FoundSection.Hidden)
    }

    @Test
    fun `an empty list says so only when the chats were read, and not beside a card or a failure`() {
        val none = lists(chats = emptyList())
        val all = PhoneLookupResult.Matched(notAsked = 0, resetsAt = null)
        assertThat(content(all, none).empty).isEqualTo(ContactsEmpty.Nobody)
        assertThat(content(all, none).found).isEqualTo(FoundSection.Hidden)
        assertThat(content(all, lists(chats = emptyList(), areChatsKnown = false)).empty).isEqualTo(ContactsEmpty.NotKnown)
        assertThat(content(all, none, access = ContactsAccess.NotAsked).empty).isNull()
        assertThat(content(PhoneLookupResult.BookUnreadable, none).empty).isNull()
        assertThat(content(null, none).empty).isNull()
        assertThat(content(PhoneLookupResult.Matched(notAsked = 12, resetsAt = null), none).empty).isEqualTo(ContactsEmpty.NotKnown)
        assertThat(content(PhoneLookupResult.NothingToAsk, none).empty).isEqualTo(ContactsEmpty.NotKnown)
        assertThat(content(all).empty).isNull()
    }

    @Test
    fun `on the next visit the list is there from the first frame`() = runTest {
        rooms.summaries.value = listOf(aChat())
        val presenter = createContactsPresenter(SystemPermission(isGranted = true))
        presenter.testWithLifecycleOwner(lifecycleOwner) {
            awaitPeople { it.found == FoundSection.Nobody }
            cancelAndIgnoreRemainingEvents()
        }
        // Nobody has looked for a while
        testScheduler.advanceTimeBy(60_000)
        testScheduler.runCurrent()
        presenter.testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED)) {
            assertThat((awaitItem().content as ContactsContent.People).found).isEqualTo(FoundSection.Nobody)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `without a network and without chats the wait is over once, not at every visit`() = runTest {
        val presenter = createContactsPresenter(SystemPermission(), FakeOwnPhoneNumber(OwnPhoneNumberState.Unknown, refreshResult = { false }))
        presenter.testWithLifecycleOwner(lifecycleOwner) {
            awaitPeople { it.empty == ContactsEmpty.NotKnown }
            assertThat(testScheduler.currentTime).isEqualTo(firstAnswerWait.inWholeMilliseconds)
            cancelAndIgnoreRemainingEvents()
        }
        presenter.testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED)) {
            assertThat((awaitItem().content as ContactsContent.People).empty).isEqualTo(ContactsEmpty.NotKnown)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `no room read yet is no empty list`() = runTest {
        createContactsPresenter(SystemPermission(isGranted = true)).testWithLifecycleOwner(lifecycleOwner) {
            assertThat(awaitItem().content).isEqualTo(ContactsContent.Waiting)
            rooms.loadingState.value = RoomList.LoadingState.Loaded(0)
            assertThat((awaitPeople { it.empty != null }.content as ContactsContent.People).empty).isEqualTo(ContactsEmpty.Nobody)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `whoever answers a search is told with what they answer, by Rust's rule, and nobody without letters`() = runTest {
        rooms.summaries.value = listOf(aChat())
        rooms.loadingState.value = RoomList.LoadingState.Loaded(1)
        val client = FakeMatrixClient(spiral = FakeSpiralClient(nameAnswersResult = { query, names -> query == "ole" && "@olena" in names }))
        val part = SpiralContactsPart(client, createContactsPresenter(SystemPermission()), FakeElementCallEntryPoint(), testCoroutineDispatchers())
        var query by mutableStateOf("")
        val answer = object : Presenter<ContactsAnswer?> {
            @Composable
            override fun present(): ContactsAnswer? = part.present().rememberAnswer(query)
        }
        answer.testWithLifecycleOwner(lifecycleOwner) {
            suspend fun await(isIt: (ContactsAnswer?) -> Boolean): ContactsAnswer? {
                while (true) awaitItem().let { if (isIt(it)) return it }
            }
            assertThat(awaitItem()).isNull()
            fun type(letters: String) {
                query = letters
                Snapshot.sendApplyNotifications()
            }
            type("ole")
            assertThat(await { it?.ids?.isNotEmpty() == true }?.ids).containsExactly("@olena:spiral.md")
            type("zzz")
            assertThat(await { it?.query == "zzz" }?.ids).isEmpty()
            type("")
            await { it == null }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a search goes over the phone book off the main thread`() = runTest {
        rooms.summaries.value = listOf(aChat())
        rooms.loadingState.value = RoomList.LoadingState.Loaded(1)
        // Runs only when it is told to: what is asked before that was asked on the main thread
        val waiting = ArrayDeque<Runnable>()
        val computation = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                waiting += block
            }
        }
        var asked = 0
        val client = FakeMatrixClient(spiral = FakeSpiralClient(nameAnswersResult = { _, _ -> true.also { asked++ } }))
        val dispatchers = testCoroutineDispatchers().copy(computation = computation)
        val part = SpiralContactsPart(client, createContactsPresenter(SystemPermission()), FakeElementCallEntryPoint(), dispatchers)
        val answer = object : Presenter<ContactsAnswer?> {
            @Composable
            override fun present(): ContactsAnswer? = part.present().rememberAnswer("ole")
        }
        answer.testWithLifecycleOwner(lifecycleOwner) {
            assertThat(awaitItem()).isNull()
            advanceTimeBy(5.seconds)
            assertThat(asked).isEqualTo(0)
            do {
                while (waiting.isNotEmpty()) waiting.removeFirst().run()
            } while (awaitItem()?.ids.isNullOrEmpty())
            assertThat(asked).isGreaterThan(0)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
