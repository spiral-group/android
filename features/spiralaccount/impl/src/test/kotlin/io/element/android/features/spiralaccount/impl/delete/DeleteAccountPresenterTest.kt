/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.delete

import androidx.compose.runtime.Composable
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.features.logout.api.BeforeSignOutSteps
import io.element.android.features.spiralaccount.impl.owner.DeviceOwnerCheck
import io.element.android.features.spiralaccount.impl.owner.DeviceOwnerCheckProvider
import io.element.android.features.spiralaccount.impl.owner.OwnerCheck
import io.element.android.features.spiralaccount.test.FakePendingAccountDeletions
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.DeleteMeResponse
import io.element.android.libraries.agentplatform.api.model.SignInMethodsResponse
import io.element.android.libraries.agentplatform.api.rest.MeApi
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** Invariant 3 of A16-5: nothing deletes on one tap; the owner check, or the typed handle, comes first. */
class DeleteAccountPresenterTest {
    private var requests = 0
    private val checks = mutableListOf<Int>()
    private var deleteAnswer: suspend () -> AgentPlatformResult<DeleteMeResponse> = { AgentPlatformResult.Success(mockk(relaxed = true)) }

    @Test
    fun `Delete asks first, and Cancel deletes nothing`() = runTest {
        val presenter = createDeleteAccountPresenter { OwnerCheck.Passed }
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            awaitItem().eventSink(DeleteAccountEvent.Delete)
            val confirming = awaitItem()
            assertThat(confirming.dialog).isEqualTo(DeleteAccountDialog.Confirm)
            confirming.eventSink(DeleteAccountEvent.Dismiss)
            assertThat(awaitItem().dialog).isEqualTo(DeleteAccountDialog.None)
            advanceUntilIdle()
            assertThat(checks).isEmpty()
            assertThat(requests).isEqualTo(0)
        }
    }

    @Test
    fun `Confirm runs the owner check with its reason, and only a passed check deletes, once`() = runTest {
        val check = CompletableDeferred<OwnerCheck>()
        val presenter = createDeleteAccountPresenter { check.await() }
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            awaitItem().eventSink(DeleteAccountEvent.Delete)
            val confirming = awaitItem()
            confirming.eventSink(DeleteAccountEvent.Confirm)
            // A second tap on the dialog's button before it closed
            confirming.eventSink(DeleteAccountEvent.Confirm)
            awaitState { it.dialog == DeleteAccountDialog.None }.eventSink(DeleteAccountEvent.Delete)
            advanceUntilIdle()
            assertThat(checks).containsExactly(SpiralStrings.screen_deactivate_account_spiral_auth_reason)
            assertThat(requests).isEqualTo(0)

            check.complete(OwnerCheck.Passed)
            assertThat(awaitState { it.isDeleting }.dialog).isEqualTo(DeleteAccountDialog.None)
            advanceUntilIdle()
            assertThat(requests).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a cancelled or locked-out check deletes nothing`() = runTest {
        val presenter = createDeleteAccountPresenter { OwnerCheck.Cancelled }
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            awaitItem().eventSink(DeleteAccountEvent.Delete)
            awaitItem().eventSink(DeleteAccountEvent.Confirm)
            advanceUntilIdle()
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(checks).hasSize(1)
        assertThat(requests).isEqualTo(0)
    }

    @Test
    fun `without a screen lock the handle confirms, and a wrong one deletes nothing`() = runTest {
        val presenter = createDeleteAccountPresenter { OwnerCheck.NoDeviceCredential }
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            awaitItem().eventSink(DeleteAccountEvent.Delete)
            awaitItem().eventSink(DeleteAccountEvent.Confirm)
            val typing = awaitState { it.dialog is DeleteAccountDialog.TypeHandle }
            assertThat(typing.dialog).isEqualTo(DeleteAccountDialog.TypeHandle("@alice"))

            typing.eventSink(DeleteAccountEvent.SubmitHandle("@alic"))
            val mismatch = awaitState { it.dialog == DeleteAccountDialog.HandleMismatch }
            advanceUntilIdle()
            assertThat(requests).isEqualTo(0)

            mismatch.eventSink(DeleteAccountEvent.Dismiss)
            awaitState { it.dialog == DeleteAccountDialog.None }.eventSink(DeleteAccountEvent.Delete)
            awaitItem().eventSink(DeleteAccountEvent.Confirm)
            awaitState { it.dialog is DeleteAccountDialog.TypeHandle }.eventSink(DeleteAccountEvent.SubmitHandle(" @ALICE "))
            awaitState { it.isDeleting }
            advanceUntilIdle()
            assertThat(requests).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a failure shows the error, keeps the page, and only Delete again sends another request`() = runTest {
        deleteAnswer = { AgentPlatformResult.Failure(AgentPlatformError.Http(503)) }
        val presenter = createDeleteAccountPresenter { OwnerCheck.Passed }
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            awaitItem().eventSink(DeleteAccountEvent.Delete)
            awaitItem().eventSink(DeleteAccountEvent.Confirm)
            val failed = awaitState { it.failure != null }
            assertThat(failed.isDeleting).isFalse()
            assertThat(failed.failure).isEqualTo(DeletionFailure.Refused)
            failed.eventSink(DeleteAccountEvent.Dismiss)
            awaitState { it.failure == null }
            advanceUntilIdle()
            assertThat(requests).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun ReceiveTurbine<DeleteAccountState>.awaitState(predicate: (DeleteAccountState) -> Boolean): DeleteAccountState {
        while (true) {
            val state = awaitItem()
            if (predicate(state)) return state
        }
    }

    private fun TestScope.createDeleteAccountPresenter(check: suspend () -> OwnerCheck): DeleteAccountPresenter {
        val matrixClient = FakeMatrixClient()
        val deletion = AccountDeletion(
            client = FakeAgentPlatformClient(
                me = object : MeApi by FakeMeApi(
                    getSignInMethodsResult = { AgentPlatformResult.Success(SignInMethodsResponse(apple = false, appleAvailable = false, phrase = true)) },
                ) {
                    override suspend fun deleteMe(): AgentPlatformResult<DeleteMeResponse> {
                        requests++
                        return deleteAnswer()
                    }
                },
            ),
            matrixClient = matrixClient,
            beforeSignOut = BeforeSignOutSteps { },
            pendingDeletions = FakePendingAccountDeletions(),
            appCoroutineScope = this,
        )
        return DeleteAccountPresenter(
            deletion = deletion,
            ownerCheckProvider = object : DeviceOwnerCheckProvider {
                @Composable
                override fun rememberDeviceOwnerCheck() = DeviceOwnerCheck { reason ->
                    checks += reason
                    check()
                }
            },
            matrixClient = matrixClient,
        )
    }
}
