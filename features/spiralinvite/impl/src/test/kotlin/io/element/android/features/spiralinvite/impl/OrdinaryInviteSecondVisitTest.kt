/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl

import app.cash.turbine.Event
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.androidutils.clipboard.FakeClipboardHelper
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spirallinks.SpiralLinks
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.test
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** Invite to Spiral with ten seats, opened a second time: nothing of the first visit is kept, so it is as it was before 1.0.1. */
class OrdinaryInviteSecondVisitTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val maria = UserId("@maria:spiral.md")
    private val platform = InvitePlatform(came = 3, isUnlimited = false).apply { inviter = maria }
    private val kept = InviteStore(platform.client, ProfilesClient())

    @Test
    fun `it is read anew, frame by frame as the first time`() = runTest {
        val states = secondVisit()
        assertThat(states.first().isLoading).isTrue()
        assertThat(states.first().invitedBy).isNull()
        assertThat(states.first().seats).containsExactlyElementsIn(List(InviteSeats.WHILE_LOADING) { InviteSeat.Loading(it) })
        assertThat(states.last().seats.filterIsInstance<InviteSeat.Joined>()).hasSize(3)
        assertThat(states.last().invitedBy).isEqualTo(personOf(maria))
    }

    @Test
    fun `a newcomer is there with their seat`() = runTest {
        val last = secondVisit {
            came = 4
            used = 4
        }.last()
        assertThat(last.link?.used).isEqualTo(4)
        assertThat(last.seats.filterIsInstance<InviteSeat.Joined>()).hasSize(4)
        assertThat(last.seats.count { it is InviteSeat.Free }).isEqualTo(5)
    }

    @Test
    fun `offline, it is the failure with Retry, and no link from before`() = runTest {
        val last = secondVisit { isLinkFailing = true }.last()
        assertThat(last.isFailed).isTrue()
        assertThat(last.showsFailure).isTrue()
        assertThat(last.link).isNull()
        assertThat(last.shareUrl).isNull()
        assertThat(last.seats).isEmpty()
        assertThat(last.outdated).isNull()
    }

    @Test
    fun `the list alone failing, the seats are taken by nobody named`() = runTest {
        val last = secondVisit { isJoinedFailing = true }.last()
        assertThat(last.isFailed).isFalse()
        assertThat(last.seats.count { it is InviteSeat.Taken }).isEqualTo(3)
        assertThat(last.outdated).isNull()
    }

    /** What the second visit shows; the same as a first one does. */
    private suspend fun TestScope.secondVisit(change: InvitePlatform.() -> Unit = {}): List<SpiralInviteState> {
        visit(kept)
        platform.change()
        val second = visit(kept)
        assertThat(second).isEqualTo(visit(InviteStore(platform.client, ProfilesClient())))
        return second
    }

    private suspend fun TestScope.visit(store: InviteStore): List<SpiralInviteState> {
        val states = mutableListOf<SpiralInviteState>()
        presenter(store).test {
            testScheduler.advanceUntilIdle()
            states += cancelAndConsumeRemainingEvents().filterIsInstance<Event.Item<SpiralInviteState>>().map { it.value.copy(eventSink = noEvents) }
        }
        return states
    }

    private val noEvents: (SpiralInviteEvent) -> Unit = {}

    private fun presenter(store: InviteStore) = SpiralInvitePresenter(
        platform = platform.client,
        store = store,
        matrixClient = ProfilesClient(),
        spiralLinks = SpiralLinks("spiral.md"),
        clipboardHelper = FakeClipboardHelper(),
        snackbarDispatcher = SnackbarDispatcher(),
    )
}
