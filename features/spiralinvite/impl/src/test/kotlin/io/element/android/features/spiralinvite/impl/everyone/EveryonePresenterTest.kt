/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl.everyone

import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralinvite.impl.FIRST_JOINED
import io.element.android.features.spiralinvite.impl.InvitePlatform
import io.element.android.features.spiralinvite.impl.InviteStore
import io.element.android.features.spiralinvite.impl.ProfilesClient
import io.element.android.features.spiralinvite.impl.joinedEntry
import io.element.android.features.spiralinvite.impl.personId
import io.element.android.features.spiralinvite.impl.personOf
import io.element.android.libraries.agentplatform.api.model.JoinedResponse
import io.element.android.libraries.dateformatter.api.DateFormatterMode
import io.element.android.libraries.dateformatter.test.FakeDateFormatter
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.test
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** Everyone you invited: its pages, its failures, and whose profile is looked up (1.0.1). */
class EveryonePresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val profiles = ProfilesClient()

    @Test
    fun `the first page, newest first, with the day each joined, and nobody looked up before they are in sight`() = runTest {
        val platform = InvitePlatform(came = 128)
        presenter(platform).test {
            assertThat(awaitItem().content).isEqualTo(EveryoneContent.Loading)
            val shown = awaitPeople { it.more != MorePeople.Loading }
            assertThat(shown.people.map { it.userId }).containsExactlyElementsIn(List(50, ::personId)).inOrder()
            assertThat(shown.people.first().day).isEqualTo("${FIRST_JOINED.toEpochMilliseconds()} ${DateFormatterMode.Day} true")
            assertThat(shown.people.all { it.user == null }).isTrue()
            assertThat(shown.more).isEqualTo(MorePeople.Ready)
            assertThat(profiles.profilesRead).isEmpty()
            assertThat(platform.pagesAsked).containsExactly(null)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a person in sight is looked up once, and again only when that failed`() = runTest {
        val gone = personId(1)
        val some = ProfilesClient(withoutProfile = mutableSetOf(gone))
        presenter(InvitePlatform(came = 3), some).test {
            val state = awaitState { it.content is EveryoneContent.People }
            repeat(2) { state.eventSink(EveryoneEvent.PersonShown(personId(0))) }
            awaitState { it.person(0).user == personOf(personId(0)) }
            state.eventSink(EveryoneEvent.PersonShown(personId(0)))
            state.eventSink(EveryoneEvent.PersonShown(gone))
            // Without a profile they are there by their id, never left loading
            awaitState { it.person(1).user == MatrixUser(gone) }
            assertThat(some.profilesRead).containsExactly(personId(0), gone)
            some.allowAll()
            state.eventSink(EveryoneEvent.PersonShown(gone))
            awaitState { it.person(1).user == personOf(gone) }
            assertThat(some.profilesRead).containsExactly(personId(0), gone, gone)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the next pages come one at a time until everybody is there`() = runTest {
        val platform = InvitePlatform(came = 128)
        presenter(platform).test {
            val state = awaitReady()
            // The end stays in sight while the page is read: asked for once
            repeat(3) { state.eventSink(EveryoneEvent.LoadMore) }
            assertThat(awaitPeople().more).isEqualTo(MorePeople.Loading)
            assertThat(awaitPeople { it.more == MorePeople.Ready }.people).hasSize(100)
            state.eventSink(EveryoneEvent.LoadMore)
            val all = awaitPeople { it.more == MorePeople.None }
            assertThat(all.people.map { it.userId }).containsExactlyElementsIn(List(128, ::personId)).inOrder()
            state.eventSink(EveryoneEvent.LoadMore)
            assertThat(platform.pagesAsked).containsExactly(null, "50", "100").inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a failed page keeps the people shown and offers Retry, which reads the same page`() = runTest {
        val platform = InvitePlatform(came = 60)
        presenter(platform).test {
            val state = awaitReady()
            platform.isJoinedFailing = true
            state.eventSink(EveryoneEvent.LoadMore)
            assertThat(awaitPeople { it.more == MorePeople.Failed }.people).hasSize(50)
            platform.isJoinedFailing = false
            state.eventSink(EveryoneEvent.LoadMore)
            assertThat(awaitPeople { it.more == MorePeople.None }.people).hasSize(60)
            assertThat(platform.pagesAsked).containsExactly(null, "50", "50").inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a Retry that worked reads the names that failed with it, though their rows never left the screen`() = runTest {
        val platform = InvitePlatform(came = 60)
        val some = ProfilesClient(withoutProfile = mutableSetOf(personId(0)))
        presenter(platform, some).test {
            val state = awaitReady()
            state.eventSink(EveryoneEvent.PersonShown(personId(0)))
            awaitState { it.person(0).user == MatrixUser(personId(0)) }
            platform.isJoinedFailing = true
            state.eventSink(EveryoneEvent.LoadMore)
            awaitPeople { it.more == MorePeople.Failed }
            platform.isJoinedFailing = false
            some.allowAll()
            state.eventSink(EveryoneEvent.LoadMore)
            awaitState { it.person(0).user == personOf(personId(0)) }
            // Nobody who wasn't in sight is asked for
            assertThat(some.profilesRead).containsExactly(personId(0), personId(0))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a page whose cursor is refused keeps the people shown, and Retry starts from the first page and goes on`() = runTest {
        val platform = InvitePlatform(came = 60)
        val store = InviteStore(platform.client, profiles)
        presenter(platform, store = store).test {
            val state = awaitReady()
            platform.isRefusingCursors = true
            state.eventSink(EveryoneEvent.LoadMore)
            assertThat(awaitPeople { it.more == MorePeople.Failed }.people).hasSize(50)
            platform.isRefusingCursors = false
            // Two more came meanwhile: they are on top now, and their number is the newest answer's
            platform.page = pagesOf(listOf(98, 99) + List(60) { it })
            state.eventSink(EveryoneEvent.LoadMore)
            val again = awaitPeople { it.more == MorePeople.Ready }
            assertThat(again.people.map { it.userId }).containsExactlyElementsIn((listOf(98, 99) + List(50) { it }).map(::personId)).inOrder()
            assertThat(store.joined?.total).isEqualTo(62)
            state.eventSink(EveryoneEvent.LoadMore)
            assertThat(awaitPeople { it.more == MorePeople.None }.people).hasSize(62)
            assertThat(platform.pagesAsked).containsExactly(null, "50", null, "50").inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a failed first page says so, never an empty list, and Retry reads it`() = runTest {
        val platform = InvitePlatform(came = 3).apply { isJoinedFailing = true }
        presenter(platform).test {
            val state = awaitState { it.content == EveryoneContent.Failed }
            platform.isJoinedFailing = false
            state.eventSink(EveryoneEvent.Retry)
            assertThat(awaitItem().content).isEqualTo(EveryoneContent.Loading)
            assertThat(awaitPeople().people).hasSize(3)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the list shifted between two pages, and nobody is there twice`() = runTest {
        val platform = InvitePlatform(came = 5)
        platform.page = { cursor ->
            val indexes = if (cursor == null) listOf(0, 1, 2) else listOf(2, 3, 4)
            JoinedResponse(joined = indexes.map(::joinedEntry), nextCursor = "next".takeIf { cursor == null }, total = 5)
        }
        presenter(platform).test {
            awaitReady().eventSink(EveryoneEvent.LoadMore)
            val all = awaitPeople { it.more == MorePeople.None }
            assertThat(all.people.map { it.userId }).containsExactlyElementsIn(List(5, ::personId)).inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `opened again, everybody read before is there at once, newcomers come on top, and the pages go on to the end`() = runTest {
        val platform = InvitePlatform(came = 128)
        val store = InviteStore(platform.client, profiles)
        presenter(platform, store = store).test {
            awaitReady().eventSink(EveryoneEvent.LoadMore)
            awaitPeople { it.people.size == 100 }
            cancelAndIgnoreRemainingEvents()
        }
        platform.pagesAsked.clear()
        // Two more came meanwhile
        val all = listOf(998, 999) + List(128) { it }
        platform.page = pagesOf(all)
        presenter(platform, store = store).test {
            val first = awaitItem()
            assertThat((first.content as EveryoneContent.People).people.map { it.userId }).isEqualTo(List(100, ::personId))
            // The end in sight meanwhile asks for nothing: one read at a time
            assertThat(first.content.more).isEqualTo(MorePeople.Loading)
            first.eventSink(EveryoneEvent.LoadMore)
            val again = awaitPeople { it.more == MorePeople.Ready }
            assertThat(again.people.map { it.userId }).isEqualTo(all.take(102).map(::personId))
            // The page after the first brings nobody new, and the one after it is asked for all the same
            first.eventSink(EveryoneEvent.LoadMore)
            awaitPeople { it.more == MorePeople.Loading }
            assertThat(awaitPeople { it.more == MorePeople.Ready }.people).hasSize(102)
            first.eventSink(EveryoneEvent.LoadMore)
            assertThat(awaitPeople { it.more == MorePeople.None }.people.map { it.userId }).isEqualTo(all.map(::personId))
            assertThat(platform.pagesAsked).containsExactly(null, "50", "100").inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `opened again and not read, the list stays with its Retry, which reads the first page`() = runTest {
        // Everybody was there: a list with no next page says it too
        val platform = InvitePlatform(came = 3)
        val store = InviteStore(platform.client, profiles)
        assertThat(store.readNewest(faces = 0)).isTrue()
        platform.isJoinedFailing = true
        presenter(platform, store = store).test {
            val state = awaitItem()
            assertThat((state.content as EveryoneContent.People).more).isEqualTo(MorePeople.None)
            assertThat(awaitPeople { it.more == MorePeople.Failed }.people).hasSize(3)
            // A Retry that fails too keeps the row's place
            state.eventSink(EveryoneEvent.LoadMore)
            awaitPeople { it.more == MorePeople.Loading }
            awaitPeople { it.more == MorePeople.Failed }
            platform.isJoinedFailing = false
            platform.page = pagesOf(listOf(999, 0, 1, 2))
            state.eventSink(EveryoneEvent.LoadMore)
            assertThat(awaitPeople { it.more == MorePeople.None }.people.map { it.userId }).isEqualTo(listOf(999, 0, 1, 2).map(::personId))
            assertThat(platform.pagesAsked).containsExactly(null, null, null, null)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the page left, the reads of profiles end with it, and the next visit reads them`() = runTest {
        val platform = InvitePlatform(came = 3)
        val store = InviteStore(platform.client, profiles)
        profiles.isSilent = true
        presenter(platform, store = store).test {
            val state = awaitState { it.content is EveryoneContent.People }
            repeat(2) { state.eventSink(EveryoneEvent.PersonShown(personId(it))) }
            testScheduler.runCurrent()
            assertThat(profiles.profilesRead).containsExactly(personId(0), personId(1))
            assertThat(profiles.profilesGivenUp).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
        testScheduler.runCurrent()
        assertThat(profiles.profilesGivenUp).containsExactly(personId(0), personId(1))
        profiles.isSilent = false
        presenter(platform, store = store).test {
            awaitState { it.content is EveryoneContent.People }.eventSink(EveryoneEvent.PersonShown(personId(0)))
            awaitState { it.person(0).user == personOf(personId(0)) }
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** The server's answers when [all] came, the newest first. */
    private fun pagesOf(all: List<Int>): (String?) -> JoinedResponse = { cursor ->
        val from = cursor?.toInt() ?: 0
        JoinedResponse(
            joined = all.drop(from).take(50).map(::joinedEntry),
            nextCursor = (from + 50).takeIf { it < all.size }?.toString(),
            total = all.size.toLong(),
        )
    }

    private fun EveryoneState.person(index: Int) = (content as EveryoneContent.People).people[index]

    private suspend fun TurbineTestContext<EveryoneState>.awaitState(isIt: (EveryoneState) -> Boolean): EveryoneState {
        while (true) awaitItem().let { if (isIt(it)) return it }
    }

    /** The list as it takes the next [EveryoneEvent.LoadMore]. */
    private suspend fun TurbineTestContext<EveryoneState>.awaitReady() =
        awaitState { (it.content as? EveryoneContent.People)?.more == MorePeople.Ready }

    private suspend fun TurbineTestContext<EveryoneState>.awaitPeople(isIt: (EveryoneContent.People) -> Boolean = { true }): EveryoneContent.People =
        awaitState { state -> (state.content as? EveryoneContent.People)?.let(isIt) == true }.content as EveryoneContent.People

    private fun presenter(platform: InvitePlatform, client: ProfilesClient = profiles, store: InviteStore = InviteStore(platform.client, client)) =
        EveryonePresenter(store = store, joinedDays = JoinedDays(FakeDateFormatter(), FakeSystemClock(FIRST_JOINED.toEpochMilliseconds())))
}
