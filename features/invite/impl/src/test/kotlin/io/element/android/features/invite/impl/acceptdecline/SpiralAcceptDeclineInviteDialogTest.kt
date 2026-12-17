/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.invite.impl.acceptdecline

import com.google.common.truth.Truth.assertThat
import io.element.android.features.invite.api.InviteData
import io.element.android.features.invite.api.acceptdecline.AcceptDeclineInviteEvent
import io.element.android.features.invite.impl.AcceptInvite
import io.element.android.features.invite.impl.DeclineInvite
import io.element.android.features.invite.impl.fake.FakeDeclineInvite
import io.element.android.libraries.agents.test.FakeAssistantInviteGuard
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class SpiralAcceptDeclineInviteDialogTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val invite = InviteData(roomId = A_ROOM_ID, roomName = "Room", isDm = true)

    @Test
    fun `present - a dismissed question and a dismissed error are gone`() = runTest {
        createPresenter(decline = { Result.failure(DeclineInvite.Exception.DeclineInviteFailed) }).test {
            awaitItem().eventSink(AcceptDeclineInviteEvent.DeclineInvite(invite, blockUser = false, shouldConfirm = true))
            val asking = awaitItem()
            assertThat(asking.declineAction.isConfirming()).isTrue()
            asking.eventSink(AcceptDeclineInviteEvent.DismissDialog)
            val quiet = awaitItem()
            assertThat(quiet.declineAction).isEqualTo(AsyncAction.Uninitialized)
            quiet.eventSink(AcceptDeclineInviteEvent.DeclineInvite(invite, blockUser = false, shouldConfirm = false))
            assertThat(awaitItem().declineAction.isLoading()).isTrue()
            val failed = awaitItem()
            assertThat(failed.declineAction.isFailure()).isTrue()
            failed.eventSink(AcceptDeclineInviteEvent.DismissDialog)
            assertThat(awaitItem().declineAction).isEqualTo(AsyncAction.Uninitialized)
        }
    }

    @Test
    fun `present - an invite that is being accepted is accepted`() = runTest {
        val accepted = CompletableDeferred<Result<RoomId>>()
        createPresenter(accept = { accepted.await() }).test {
            awaitItem().eventSink(AcceptDeclineInviteEvent.AcceptInvite(invite))
            val accepting = awaitItem()
            assertThat(accepting.acceptAction.isLoading()).isTrue()
            accepting.eventSink(AcceptDeclineInviteEvent.DismissDialog)
            expectNoEvents()
            accepted.complete(Result.success(A_ROOM_ID))
            assertThat(awaitItem().acceptAction).isEqualTo(AsyncAction.Success(A_ROOM_ID))
        }
    }

    private fun createPresenter(
        accept: suspend () -> Result<RoomId> = { Result.success(A_ROOM_ID) },
        decline: () -> Result<RoomId> = { Result.success(A_ROOM_ID) },
    ) = AcceptDeclineInvitePresenter(
        acceptInvite = object : AcceptInvite {
            override suspend fun invoke(roomId: RoomId): Result<RoomId> = accept()
        },
        declineInvite = FakeDeclineInvite { _, _, _, _ -> decline() },
        assistantInviteGuard = FakeAssistantInviteGuard(),
    )
}
