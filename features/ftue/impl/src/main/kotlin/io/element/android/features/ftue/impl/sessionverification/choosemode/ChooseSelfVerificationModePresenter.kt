/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.ftue.impl.sessionverification.choosemode

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf // AGENT-PLATFORM
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable // AGENT-PLATFORM
import androidx.compose.runtime.setValue // AGENT-PLATFORM
import dev.zacsweers.metro.Inject
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.coroutine.mapState
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.encryption.EncryptionService
import io.element.android.libraries.matrix.api.encryption.RecoveryState

@Inject
class ChooseSelfVerificationModePresenter(
    private val matrixClient: MatrixClient,
    private val encryptionService: EncryptionService,
) : Presenter<ChooseSelfVerificationModeState> {
    @Composable
    override fun present(): ChooseSelfVerificationModeState {
        val currentUser by matrixClient.userProfile.collectAsState()
        val hasDevicesToVerifyAgainst by encryptionService.hasDevicesToVerifyAgainst.collectAsState()
        val isRecovering by encryptionService.isRecovering.collectAsState() // AGENT-PLATFORM
        // AGENT-PLATFORM: without a network the state is unknown again; the choice the person has seen stays, also after a page over this one
        var knownCanUseRecoveryKey by rememberSaveable { mutableStateOf<Boolean?>(null) }
        val canUseRecoveryKey by produceState<AsyncData<Boolean>>(AsyncData.Uninitialized) {
            encryptionService.recoveryStateStateFlow
                .mapState { recoveryState ->
                    when (recoveryState) {
                        RecoveryState.WAITING_FOR_SYNC,
                        RecoveryState.UNKNOWN -> AsyncData.Loading()
                        RecoveryState.INCOMPLETE -> AsyncData.Success(true)
                        RecoveryState.ENABLED,
                        RecoveryState.DISABLED -> AsyncData.Success(false)
                    }
                }
                .collect {
                    it.dataOrNull()?.let { known -> knownCanUseRecoveryKey = known } // AGENT-PLATFORM
                    value = it
                }
        }
        val recoveryFailure by encryptionService.unsaidRecoveryFailure.collectAsState() // AGENT-PLATFORM
        val buttonsState by remember {
            derivedStateOf {
                val canUseAnotherDevice = hasDevicesToVerifyAgainst.dataOrNull()
                // AGENT-PLATFORM: while a recovery runs its row stays, whatever the state says meanwhile
                val canUseRecoveryKey = if (isRecovering) true else canUseRecoveryKey.dataOrNull() ?: knownCanUseRecoveryKey
                if (canUseAnotherDevice == null || canUseRecoveryKey == null) {
                    AsyncData.Loading()
                } else {
                    AsyncData.Success(
                        ChooseSelfVerificationModeState.ButtonsState(
                            canUseAnotherDevice = canUseAnotherDevice,
                            canUseRecoveryKey = canUseRecoveryKey,
                            isUsingRecoveryKey = isRecovering, // AGENT-PLATFORM
                        )
                    )
                }
            }
        }

        return ChooseSelfVerificationModeState(
            currentUser = currentUser,
            buttonsState = buttonsState,
            recoveryFailure = recoveryFailure, // AGENT-PLATFORM
            onRecoveryFailureSaid = encryptionService::recoveryFailureSaid, // AGENT-PLATFORM
        )
    }
}
