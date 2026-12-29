/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl

import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.model.JoinedResponse
import io.element.android.libraries.androidutils.clipboard.FakeClipboardHelper
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.spirallinks.SpiralLinks
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.test
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** Invite to Spiral for an account whose link has no limit (1.0.1). */
class UnlimitedInvitePresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val profiles = ProfilesClient()
    private val clipboard = FakeClipboardHelper()

    @Test
    fun `the number is everybody in the list, not the link's seats, and only the nine faces shown are looked up`() = runTest {
        val platform = InvitePlatform(came = 128, used = 131)
        presenter(platform).test {
            val state = awaitState { it.faces.size == 9 }
            assertThat(state.count).isEqualTo(InvitedCount.Known(128))
            assertThat(state.seats).containsExactlyElementsIn(listOf(InviteSeat.Invite) + List(9) { InviteSeat.Joined(personOf(personId(it))) }).inOrder()
            assertThat(profiles.profilesRead).containsExactlyElementsIn(List(9, ::personId))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `while who came is read, the circles and the way to everybody have their places, and no number is shown`() = runTest {
        presenter(InvitePlatform(came = 4)).test {
            val state = awaitState { it.link != null }
            assertThat(state.count).isEqualTo(InvitedCount.Reading(hasPeople = true))
            assertThat(state.seats).containsExactlyElementsIn(listOf(InviteSeat.Invite) + List(4) { InviteSeat.Loading(it) }).inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `nobody yet is known once the list says so`() = runTest {
        presenter(InvitePlatform(came = 0)).test {
            assertThat(awaitState { it.link != null }.count).isEqualTo(InvitedCount.Reading(hasPeople = false))
            val state = awaitState { it.count is InvitedCount.Known }
            assertThat(state.count).isEqualTo(InvitedCount.Known(0))
            assertThat(state.seats).containsExactly(InviteSeat.Invite)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a list that failed is no number and no empty seat, and Retry reads it`() = runTest {
        val platform = InvitePlatform(came = 4).apply { isJoinedFailing = true }
        presenter(platform).test {
            val failed = awaitState { it.count == InvitedCount.Failed }
            assertThat(failed.seats).containsExactly(InviteSeat.Invite)
            assertThat(failed.shareUrl).isNotNull()
            assertThat(failed.showsFailure).isFalse()
            platform.isJoinedFailing = false
            failed.eventSink(SpiralInviteEvent.Retry)
            assertThat(awaitState { it.faces.size == 4 }.count).isEqualTo(InvitedCount.Known(4))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `more came than the link says it has seats for, and it is still shared and copied`() = runTest {
        // Whatever the server puts there, `max_uses` says nothing of an unlimited link
        presenter(InvitePlatform(came = 128, maxUses = 10)).test {
            val state = awaitState { it.link != null }
            assertThat(state.shareUrl).isEqualTo("https://spiral.md/join/Qz8Hf72Kd91")
            state.eventSink(SpiralInviteEvent.CopyLink)
            assertThat(clipboard.clipboardContents).isEqualTo("https://spiral.md/join/Qz8Hf72Kd91")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `come back to, the screen has everything from its first frame, and a new person comes in without a blink`() = runTest {
        val platform = InvitePlatform(came = 4)
        val store = InviteStore(platform.client, profiles)
        presenter(platform, store).test {
            awaitState { it.faces.size == 4 }
            cancelAndIgnoreRemainingEvents()
        }
        platform.page = { response(total = 5, people = listOf(9, 0, 1, 2, 3)) }
        presenter(platform, store).test {
            val first = awaitItem()
            assertThat(first.count).isEqualTo(InvitedCount.Known(4))
            assertThat(first.faces).hasSize(4)
            var state = first
            while (state.count != InvitedCount.Known(5)) {
                assertThat(state.seats).doesNotContain(InviteSeat.Loading(0))
                state = awaitItem()
            }
            assertThat(state.faces.map { it.userId }).containsExactlyElementsIn(listOf(9, 0, 1, 2, 3).map(::personId)).inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `read again and failed, what was shown stays and says that it is from before, and Retry reads it`() = runTest {
        val platform = InvitePlatform(came = 4)
        val store = InviteStore(platform.client, profiles)
        presenter(platform, store).test {
            assertThat(awaitState { it.faces.size == 4 }.outdated).isNull()
            cancelAndIgnoreRemainingEvents()
        }
        platform.isLinkFailing = true
        platform.isJoinedFailing = true
        presenter(platform, store).test {
            val first = awaitItem()
            var state = first
            while (state.outdated == null) {
                assertShown(state)
                state = awaitItem()
            }
            assertThat(state.outdated).isEqualTo(Outdated.Failed)
            assertShown(state)
            // A Retry that fails too keeps the words' place
            state.eventSink(SpiralInviteEvent.Retry)
            assertThat(awaitState { it.outdated != Outdated.Failed }.outdated).isEqualTo(Outdated.Reading)
            assertShown(awaitState { it.outdated == Outdated.Failed })
            platform.isLinkFailing = false
            platform.isJoinedFailing = false
            state.eventSink(SpiralInviteEvent.Retry)
            assertShown(awaitState { it.outdated == null })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `one of the two reads failing is enough to say that what is shown is from before`() = runTest {
        val platform = InvitePlatform(came = 4)
        val store = InviteStore(platform.client, profiles)
        presenter(platform, store).test {
            awaitState { it.faces.size == 4 }
            cancelAndIgnoreRemainingEvents()
        }
        listOf(true to false, false to true).forEach { (isLinkFailing, isJoinedFailing) ->
            platform.isLinkFailing = isLinkFailing
            platform.isJoinedFailing = isJoinedFailing
            presenter(platform, store).test {
                assertShown(awaitState { it.outdated == Outdated.Failed })
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    @Test
    fun `the switch turned off, the ten seats are back, and nothing of the time without a limit is kept`() = runTest {
        val platform = InvitePlatform(came = 4)
        val store = InviteStore(platform.client, profiles)
        presenter(platform, store).test {
            awaitState { it.faces.size == 4 }
            cancelAndIgnoreRemainingEvents()
        }
        platform.isUnlimited = false
        presenter(platform, store).test {
            val state = awaitState { it.count == null && it.faces.size == 4 }
            assertThat(state.seats).hasSize(10)
            assertThat(state.outdated).isNull()
            cancelAndIgnoreRemainingEvents()
        }
        presenter(platform, store).test {
            assertThat(awaitItem().isLoading).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun assertShown(state: SpiralInviteState) {
        assertThat(state.isFailed || state.showsFailure || state.isLoading).isFalse()
        assertThat(state.shareUrl).isNotNull()
        assertThat(state.count).isEqualTo(InvitedCount.Known(4))
        assertThat(state.faces).hasSize(4)
    }

    @Test
    fun `a link with a limit has its ten seats and no number of people, and looks up no more than it shows`() = runTest {
        presenter(InvitePlatform(came = 4, isUnlimited = false)).test {
            val state = awaitState { it.faces.size == 4 }
            assertThat(state.count).isNull()
            assertThat(state.seats).hasSize(10)
            assertThat(state.shareUrl).isNotNull()
            assertThat(profiles.profilesRead).containsExactlyElementsIn(List(4, ::personId))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a link put back to its limit after more came is full, with everybody in their seat and no free one`() = runTest {
        presenter(InvitePlatform(came = 23, isUnlimited = false)).test {
            val state = awaitState { it.faces.size == 23 }
            assertThat(state.link).isEqualTo(InviteLink("https://spiral.md/join/Qz8Hf72Kd91", used = 23, maxUses = 23))
            assertThat(state.count).isNull()
            assertThat(state.seats).hasSize(23)
            assertThat(state.shareUrl).isNull()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `an answer without unlimited is a link of ten seats`() = runTest {
        presenter(InvitePlatform(came = 4, isUnlimited = false).apply { isWithoutNewFields = true }).test {
            val state = awaitState { it.faces.size == 4 }
            assertThat(state.link?.isUnlimited).isFalse()
            assertThat(state.count).isNull()
            assertThat(state.seats).hasSize(10)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `without a total, or with one that lags behind the list, the number is of the people read`() = runTest {
        val platform = InvitePlatform(came = 4)
        listOf(null, 2L).forEach { total ->
            platform.page = { JoinedResponse(joined = List(4, ::joinedEntry), total = total) }
            presenter(platform).test {
                val state = awaitState { it.faces.size == 4 }
                assertThat(state.count).isEqualTo(InvitedCount.Known(4))
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    private val SpiralInviteState.faces get() = seats.filterIsInstance<InviteSeat.Joined>().map { it.user }

    private suspend fun TurbineTestContext<SpiralInviteState>.awaitState(isIt: (SpiralInviteState) -> Boolean): SpiralInviteState {
        while (true) awaitItem().let { if (isIt(it)) return it }
    }

    private fun response(total: Int, people: List<Int>) =
        JoinedResponse(joined = people.map(::joinedEntry), total = total.toLong())

    private fun presenter(platform: InvitePlatform, store: InviteStore = InviteStore(platform.client, profiles)) = SpiralInvitePresenter(
        platform = platform.client,
        store = store,
        matrixClient = profiles,
        spiralLinks = SpiralLinks("spiral.md"),
        clipboardHelper = clipboard,
        snackbarDispatcher = SnackbarDispatcher(),
    )
}
