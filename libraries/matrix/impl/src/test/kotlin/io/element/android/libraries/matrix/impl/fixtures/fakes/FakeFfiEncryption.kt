/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.impl.fixtures.fakes

import io.element.android.tests.testutils.lambda.lambdaError // AGENT-PLATFORM
import io.element.android.tests.testutils.simulateLongTask
import org.matrix.rustcomponents.sdk.BackupState
import org.matrix.rustcomponents.sdk.BackupStateListener
import org.matrix.rustcomponents.sdk.EnableRecoveryProgressListener // AGENT-PLATFORM
import org.matrix.rustcomponents.sdk.Encryption
import org.matrix.rustcomponents.sdk.IdentityResetHandle // AGENT-PLATFORM
import org.matrix.rustcomponents.sdk.NoHandle
import org.matrix.rustcomponents.sdk.RecoveryState
import org.matrix.rustcomponents.sdk.RecoveryStateListener
import org.matrix.rustcomponents.sdk.SecretStorageKey // AGENT-PLATFORM
import org.matrix.rustcomponents.sdk.SecretsBundleWithUserId // AGENT-PLATFORM
import org.matrix.rustcomponents.sdk.TaskHandle
import org.matrix.rustcomponents.sdk.UserIdentity // AGENT-PLATFORM
import org.matrix.rustcomponents.sdk.VerificationState
import org.matrix.rustcomponents.sdk.VerificationStateListener

class FakeFfiEncryption(
    private val userIdentityResult: (String) -> UserIdentity? = { lambdaError() }, // AGENT-PLATFORM: for RustEncryptionServiceTest
    private val closeResult: () -> Unit = {}, // AGENT-PLATFORM: for RustMatrixAuthenticationServiceTest
    private val waitForE2eeInitializationTasksResult: () -> Unit = {}, // AGENT-PLATFORM
    private val importSecretsBundleResult: (SecretsBundleWithUserId) -> Unit = { lambdaError() }, // AGENT-PLATFORM
    private val hasDevicesToVerifyAgainstResult: () -> Boolean = { true }, // AGENT-PLATFORM
    private val spiralRecoverAndFixBackupResult: suspend (String) -> Unit = { lambdaError() }, // AGENT-PLATFORM
    private val spiralRecoverResult: suspend (String) -> Unit = { lambdaError() }, // AGENT-PLATFORM
    private val recoveryStateResult: RecoveryState = RecoveryState.ENABLED, // AGENT-PLATFORM
    private val verificationStateResult: () -> VerificationState = { VerificationState.UNKNOWN }, // AGENT-PLATFORM
    private val replacesKeysResult: (String) -> Unit = { lambdaError() }, // AGENT-PLATFORM: the calls that replace the key, the backup or the identity
) : Encryption(NoHandle) {
    override fun close() = closeResult() // AGENT-PLATFORM

    override suspend fun spiralRecoverAndFixBackup(recoveryKey: String) = spiralRecoverAndFixBackupResult(recoveryKey) // AGENT-PLATFORM

    override suspend fun spiralRecover(recoveryKey: String) = spiralRecoverResult(recoveryKey) // AGENT-PLATFORM

    override suspend fun userIdentity(userId: String, fallbackToServer: Boolean): UserIdentity? = userIdentityResult(userId) // AGENT-PLATFORM

    override fun verificationStateListener(listener: VerificationStateListener): TaskHandle {
        return FakeFfiTaskHandle()
    }

    var recoveryStateListener: RecoveryStateListener? = null // AGENT-PLATFORM

    override fun recoveryStateListener(listener: RecoveryStateListener): TaskHandle {
        recoveryStateListener = listener // AGENT-PLATFORM
        return FakeFfiTaskHandle()
    }

    override suspend fun waitForE2eeInitializationTasks() = simulateLongTask { waitForE2eeInitializationTasksResult() } // AGENT-PLATFORM

    override suspend fun importSecretsBundle(secretsBundle: SecretsBundleWithUserId) = importSecretsBundleResult(secretsBundle) // AGENT-PLATFORM

    override fun verificationState(): VerificationState = verificationStateResult() // AGENT-PLATFORM

    // AGENT-PLATFORM
    override suspend fun enableBackups() = replacesKeysResult("enableBackups")

    override suspend fun enableRecovery(waitForBackupsToUpload: Boolean, key: SecretStorageKey?, progressListener: EnableRecoveryProgressListener): String {
        replacesKeysResult("enableRecovery")
        return "a key"
    }

    override suspend fun disableRecovery() = replacesKeysResult("disableRecovery")

    override suspend fun resetRecoveryKey(): String {
        replacesKeysResult("resetRecoveryKey")
        return "a key"
    }

    override suspend fun resetIdentity(): IdentityResetHandle? {
        replacesKeysResult("resetIdentity")
        return null
    }

    override suspend fun isLastDevice(): Boolean {
        return false
    }

    override suspend fun hasDevicesToVerifyAgainst(): Boolean = hasDevicesToVerifyAgainstResult() // AGENT-PLATFORM

    override fun backupState(): BackupState {
        return BackupState.ENABLED
    }

    override fun recoveryState(): RecoveryState {
        return recoveryStateResult // AGENT-PLATFORM
    }

    override fun backupStateListener(listener: BackupStateListener): TaskHandle {
        return FakeFfiTaskHandle()
    }
}
