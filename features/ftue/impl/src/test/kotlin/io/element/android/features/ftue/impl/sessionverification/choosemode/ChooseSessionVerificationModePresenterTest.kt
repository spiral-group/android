/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.ftue.impl.sessionverification.choosemode

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.encryption.RecoveryKeyException // AGENT-PLATFORM
import io.element.android.libraries.matrix.api.encryption.RecoveryState
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.AN_AVATAR_URL
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_USER_NAME
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.encryption.FakeEncryptionService
import io.element.android.tests.testutils.test
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ChooseSessionVerificationModePresenterTest {
    @Test
    fun `present - initial state`() = runTest {
        val presenter = createPresenter()
        presenter.test {
            awaitItem().run {
                assertThat(buttonsState.isLoading()).isTrue()
            }
        }
    }

    @Test
    fun `present - current user is exposed`() = runTest {
        val presenter = createPresenter(
            matrixClient = FakeMatrixClient(
                sessionId = A_SESSION_ID,
                userDisplayName = A_USER_NAME,
                userAvatarUrl = AN_AVATAR_URL,
            ),
        )
        presenter.test {
            assertThat(awaitItem().currentUser).isEqualTo(
                MatrixUser(
                    userId = A_SESSION_ID,
                    displayName = A_USER_NAME,
                    avatarUrl = AN_AVATAR_URL,
                )
            )
        }
    }

    @Test
    fun `present - state is relayed from EncryptionService, order 1`() = runTest {
        val encryptionService = FakeEncryptionService()
        val presenter = createPresenter(encryptionService = encryptionService)
        presenter.test {
            assertThat(awaitItem().buttonsState.isLoading()).isTrue()
            // Has device to verify against
            encryptionService.emitHasDevicesToVerifyAgainst(AsyncData.Success(false))
            // Can enter recovery key
            encryptionService.emitRecoveryState(RecoveryState.DISABLED)
            assertThat(awaitItem().buttonsState.dataOrNull()).isEqualTo(
                ChooseSelfVerificationModeState.ButtonsState(
                    canUseAnotherDevice = false,
                    canUseRecoveryKey = false,
                    isUsingRecoveryKey = false, // AGENT-PLATFORM
                )
            )
        }
    }

    @Test
    fun `present - state is relayed from EncryptionService, order 2`() = runTest {
        val encryptionService = FakeEncryptionService()
        val presenter = createPresenter(encryptionService = encryptionService)
        presenter.test {
            assertThat(awaitItem().buttonsState.isLoading()).isTrue()
            // Can enter recovery key
            encryptionService.emitRecoveryState(RecoveryState.DISABLED)
            // Has device to verify against
            encryptionService.emitHasDevicesToVerifyAgainst(AsyncData.Success(false))
            assertThat(awaitItem().buttonsState.dataOrNull()).isEqualTo(
                ChooseSelfVerificationModeState.ButtonsState(
                    canUseAnotherDevice = false,
                    canUseRecoveryKey = false,
                    isUsingRecoveryKey = false, // AGENT-PLATFORM
                )
            )
        }
    }

    @Test
    fun `present - can use another device`() = runTest {
        val encryptionService = FakeEncryptionService()
        val presenter = createPresenter(encryptionService = encryptionService)
        presenter.test {
            assertThat(awaitItem().buttonsState.isLoading()).isTrue()
            // Can enter recovery key
            encryptionService.emitRecoveryState(RecoveryState.DISABLED)
            // Has device to verify against
            encryptionService.emitHasDevicesToVerifyAgainst(AsyncData.Success(true))
            assertThat(awaitItem().buttonsState.dataOrNull()).isEqualTo(
                ChooseSelfVerificationModeState.ButtonsState(
                    canUseAnotherDevice = true,
                    canUseRecoveryKey = false,
                    isUsingRecoveryKey = false, // AGENT-PLATFORM
                )
            )
        }
    }

    @Test
    fun `present - can enter recovery key`() = runTest {
        val encryptionService = FakeEncryptionService()
        val presenter = createPresenter(encryptionService = encryptionService)
        presenter.test {
            assertThat(awaitItem().buttonsState.isLoading()).isTrue()
            // Can enter recovery key
            encryptionService.emitRecoveryState(RecoveryState.INCOMPLETE)
            // Has device to verify against
            encryptionService.emitHasDevicesToVerifyAgainst(AsyncData.Success(false))
            assertThat(awaitItem().buttonsState.dataOrNull()).isEqualTo(
                ChooseSelfVerificationModeState.ButtonsState(
                    canUseAnotherDevice = false,
                    canUseRecoveryKey = true,
                    isUsingRecoveryKey = false, // AGENT-PLATFORM
                )
            )
        }
    }

    // AGENT-PLATFORM: after Back on a slow link the page stood as if no key had been given (the staging walk, 2026-12-24)
    @Test
    fun `present - while a given key does its work its row is busy and stays, the other choices too, and it comes back when that fails`() = runTest {
        val encryptionService = FakeEncryptionService().apply {
            recoveryStateStateFlow.value = RecoveryState.INCOMPLETE
            hasDevicesToVerifyAgainst.value = AsyncData.Success(true)
            isRecovering.value = true
        }
        val busy = ChooseSelfVerificationModeState.ButtonsState(canUseAnotherDevice = true, canUseRecoveryKey = true, isUsingRecoveryKey = true)
        createPresenter(encryptionService = encryptionService).test {
            advanceUntilIdle()
            assertThat(expectMostRecentItem().buttonsState.dataOrNull()).isEqualTo(busy)
            // Whatever the state says meanwhile: the network goes, the key is taken over
            for (state in listOf(RecoveryState.WAITING_FOR_SYNC, RecoveryState.ENABLED, RecoveryState.INCOMPLETE)) {
                encryptionService.emitRecoveryState(state)
                advanceUntilIdle()
                expectNoEvents()
            }
            encryptionService.isRecovering.value = false
            assertThat(awaitItem().buttonsState.dataOrNull()).isEqualTo(busy.copy(isUsingRecoveryKey = false))
        }
    }

    // AGENT-PLATFORM: without a network the choices turned into placeholders, and a key that failed after Back said nothing (the staging walk, 2026-12-24)
    @Test
    fun `present - choices once known stay without a network, and a failure nobody was told of is said once`() = runTest {
        val encryptionService = FakeEncryptionService().apply {
            recoveryStateStateFlow.value = RecoveryState.INCOMPLETE
            hasDevicesToVerifyAgainst.value = AsyncData.Success(false)
        }
        val known = ChooseSelfVerificationModeState.ButtonsState(canUseAnotherDevice = false, canUseRecoveryKey = true, isUsingRecoveryKey = false)
        createPresenter(encryptionService = encryptionService).test {
            advanceUntilIdle()
            assertThat(expectMostRecentItem().buttonsState.dataOrNull()).isEqualTo(known)
            for (state in listOf(RecoveryState.WAITING_FOR_SYNC, RecoveryState.UNKNOWN)) {
                encryptionService.emitRecoveryState(state)
                advanceUntilIdle()
                expectNoEvents()
            }
            val failure = RecoveryKeyException.NotDone()
            encryptionService.unsaidRecoveryFailure.value = failure
            awaitItem().also {
                assertThat(it.recoveryFailure).isSameInstanceAs(failure)
                assertThat(it.buttonsState.dataOrNull()).isEqualTo(known)
            }.onRecoveryFailureSaid()
            assertThat(awaitItem().recoveryFailure).isNull()
            // What the state says once it is known again counts
            encryptionService.emitRecoveryState(RecoveryState.DISABLED)
            assertThat(awaitItem().buttonsState.dataOrNull()).isEqualTo(known.copy(canUseRecoveryKey = false))
        }
    }

    private fun createPresenter(
        matrixClient: MatrixClient = FakeMatrixClient(),
        encryptionService: FakeEncryptionService = FakeEncryptionService(),
    ) = ChooseSelfVerificationModePresenter(
        matrixClient = matrixClient,
        encryptionService = encryptionService,
    )
}
