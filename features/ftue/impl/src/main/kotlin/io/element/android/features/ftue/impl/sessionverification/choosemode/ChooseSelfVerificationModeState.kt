/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.ftue.impl.sessionverification.choosemode

import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.encryption.RecoveryKeyException // AGENT-PLATFORM
import io.element.android.libraries.matrix.api.user.MatrixUser

data class ChooseSelfVerificationModeState(
    val currentUser: MatrixUser,
    val buttonsState: AsyncData<ButtonsState>,
    val recoveryFailure: RecoveryKeyException?, // AGENT-PLATFORM: of the key given before Back, not said yet
    val onRecoveryFailureSaid: () -> Unit, // AGENT-PLATFORM
) {
    data class ButtonsState(
        val canUseAnotherDevice: Boolean,
        val canUseRecoveryKey: Boolean,
        val isUsingRecoveryKey: Boolean, // AGENT-PLATFORM: the key was given, and the recovery still runs after Back
    ) {
        val hasConfirmationOptions = canUseAnotherDevice || canUseRecoveryKey
    }
}
