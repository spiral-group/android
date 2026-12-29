/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.InviteResponse
import io.element.android.libraries.agentplatform.api.model.InvitedByResponse
import io.element.android.libraries.agentplatform.api.model.JoinedEntry
import io.element.android.libraries.agentplatform.api.model.JoinedResponse
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import io.element.android.libraries.androidutils.clipboard.FakeClipboardHelper
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.spirallinks.SpiralLinks
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.test
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import kotlin.time.Instant

/** A16-6 commit 1: the chain, the link that is shared, and a failure that shares nothing. */
class SpiralInvitePresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val maria = UserId("@maria:spiral.md")
    private val alice = UserId("@alice:spiral.md")
    private val goodInvite = InviteResponse(maxUses = 10, token = "Qz8Hf72Kd91", url = "https://spiral.md/join/Qz8Hf72Kd91", used = 2)

    @Test
    fun `the link, who invited, and who came by name`() = runTest {
        val clipboard = FakeClipboardHelper()
        createSpiralInvitePresenter(invite = { AgentPlatformResult.Success(goodInvite) }, clipboard = clipboard).test {
            assertThat(awaitItem().seats).hasSize(InviteSeats.WHILE_LOADING)
            var state = awaitItem()
            while (state.isLoading || state.seats.none { it is InviteSeat.Joined }) state = awaitItem()
            assertThat(state.link).isEqualTo(InviteLink(goodInvite.url, used = 2, maxUses = 10))
            assertThat(state.invitedBy).isEqualTo(MatrixUser(maria, "Maria"))
            assertThat(state.seats.first()).isEqualTo(InviteSeat.Joined(MatrixUser(alice, "Alice")))
            assertThat(state.shareUrl).isEqualTo(goodInvite.url)
            state.eventSink(SpiralInviteEvent.CopyLink)
            assertThat(clipboard.clipboardContents).isEqualTo(goodInvite.url)
            assertThat(clipboard.isSensitive).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a link this build wouldn't make is a failed read, nothing shared or copied, who invited still shown, and Retry reads again`() = runTest {
        var reads = 0
        val clipboard = FakeClipboardHelper()
        createSpiralInvitePresenter(invite = {
            reads++
            AgentPlatformResult.Success(goodInvite.copy(url = "https://evil.example/join/Qz8Hf72Kd91"))
        }, clipboard = clipboard).test {
            var state = awaitItem()
            while (!state.isFailed) state = awaitItem()
            assertThat(state.link).isNull()
            assertThat(state.shareUrl).isNull()
            assertThat(state.showsFailure).isTrue()
            assertThat(state.seats).isEmpty()
            assertThat(state.invitedBy?.userId).isEqualTo(maria)
            state.eventSink(SpiralInviteEvent.CopyLink)
            assertThat(clipboard.clipboardContents).isNull()
            state.eventSink(SpiralInviteEvent.Retry)
            while (reads < 2) awaitItem()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a failed request is a failed read`() = runTest {
        createSpiralInvitePresenter(invite = { AgentPlatformResult.Failure(AgentPlatformError.Network("offline", mayHaveBeenSent = false)) }).test {
            var state = awaitItem()
            while (!state.isFailed) state = awaitItem()
            assertThat(state.shareUrl).isNull()
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun createSpiralInvitePresenter(
        invite: () -> AgentPlatformResult<InviteResponse>,
        clipboard: FakeClipboardHelper = FakeClipboardHelper(),
    ) = run {
        val client = FakeMatrixClient().apply {
            givenGetProfileResult(maria, Result.success(MatrixUser(maria, "Maria")))
            givenGetProfileResult(alice, Result.success(MatrixUser(alice, "Alice")))
        }
        val me = FakeMeApi(
            getMyInviteResult = invite,
            getInvitedByResult = { AgentPlatformResult.Success(InvitedByResponse(welcomeOwed = false, inviterUserId = maria.value)) },
            listJoinedResult = { _, _ -> AgentPlatformResult.Success(JoinedResponse(listOf(JoinedEntry(Instant.fromEpochSeconds(0), alice.value)))) },
        )
        val platform = FakeAgentPlatformClient(me = me)
        SpiralInvitePresenter(
            platform = platform,
            store = InviteStore(platform, client),
            matrixClient = client,
            spiralLinks = SpiralLinks("spiral.md"),
            clipboardHelper = clipboard,
            snackbarDispatcher = SnackbarDispatcher(),
        )
    }
}
