/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.impl.encryption

import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.flatMap
import io.element.android.libraries.core.extensions.mapFailure
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.encryption.BackupState
import io.element.android.libraries.matrix.api.encryption.BackupUploadState
import io.element.android.libraries.matrix.api.encryption.EnableRecoveryProgress
import io.element.android.libraries.matrix.api.encryption.EncryptionService
import io.element.android.libraries.matrix.api.encryption.IdentityResetHandle
import io.element.android.libraries.matrix.api.encryption.RecoveryKeyException // AGENT-PLATFORM
import io.element.android.libraries.matrix.api.encryption.RecoveryState
import io.element.android.libraries.matrix.api.encryption.identity.IdentityState
import io.element.android.libraries.matrix.api.sync.SyncState
import io.element.android.libraries.matrix.impl.exception.mapClientException
import io.element.android.libraries.matrix.impl.sync.RustSyncService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable // AGENT-PLATFORM
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first // AGENT-PLATFORM
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex // AGENT-PLATFORM
import kotlinx.coroutines.sync.withLock // AGENT-PLATFORM
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.matrix.rustcomponents.sdk.BackupSteadyStateListener
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.EnableRecoveryProgressListener
import org.matrix.rustcomponents.sdk.Encryption
import org.matrix.rustcomponents.sdk.SecretStorageKey
import org.matrix.rustcomponents.sdk.UserIdentity
import org.matrix.rustcomponents.sdk.VerificationState // AGENT-PLATFORM
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds // AGENT-PLATFORM
import org.matrix.rustcomponents.sdk.BackupUploadState as RustBackupUploadState
import org.matrix.rustcomponents.sdk.EnableRecoveryProgress as RustEnableRecoveryProgress
import org.matrix.rustcomponents.sdk.SteadyStateException as RustSteadyStateException

private val RECOVERED_STATE_WAIT = 1.seconds // AGENT-PLATFORM

class RustEncryptionService(
    client: Client,
    syncService: RustSyncService,
    sessionCoroutineScope: CoroutineScope,
    private val dispatchers: CoroutineDispatchers,
) : EncryptionService {
    private val service: Encryption = client.encryption()
    private val sessionId = SessionId(client.session().userId)

    private val enableRecoveryProgressMapper = EnableRecoveryProgressMapper()
    private val backupUploadStateMapper = BackupUploadStateMapper()
    private val steadyStateExceptionMapper = SteadyStateExceptionMapper()

    private val pendingRecoveryKeyLock = Any()
    private var pendingRecoveryKey: SecretStorageKey? = null

    override val backupStateStateFlow = combine(
        service.backupStateFlow(),
        syncService.syncState,
    ) { backupState, syncState ->
        if (syncState == SyncState.Running) {
            backupState
        } else {
            BackupState.WAITING_FOR_SYNC
        }
    }.stateIn(sessionCoroutineScope, SharingStarted.Eagerly, BackupState.WAITING_FOR_SYNC)

    override val recoveryStateStateFlow = combine(
        service.recoveryStateFlow(),
        syncService.syncState,
    ) { recoveryState, syncState ->
        if (syncState == SyncState.Running) {
            recoveryState
        } else {
            RecoveryState.WAITING_FOR_SYNC
        }
    }.stateIn(sessionCoroutineScope, SharingStarted.Eagerly, RecoveryState.WAITING_FOR_SYNC)

    override val enableRecoveryProgressStateFlow: MutableStateFlow<EnableRecoveryProgress> = MutableStateFlow(EnableRecoveryProgress.Starting)

    /**
     * Check if the session is the last session every 5 seconds.
     * TODO This is a temporary workaround, when we will have a way to observe
     * the sessions, this code will have to be updated.
     */
    override val isLastDevice: StateFlow<Boolean> = flow {
        while (currentCoroutineContext().isActive) {
            val result = isLastDevice().getOrDefault(false)
            emit(result)
            delay(5_000)
        }
    }
        .stateIn(sessionCoroutineScope, SharingStarted.Eagerly, false)

    // AGENT-PLATFORM: a sign-out waits for the check below, and the server came back between two of its turns
    private val devicesCheckAsked = Channel<Unit>(Channel.CONFLATED)

    /**
     * Check if the user has any devices available to verify against every 5 seconds.
     * TODO This is a temporary workaround, when we will have a way to observe
     * the sessions, this code will have to be updated.
     */
    override val hasDevicesToVerifyAgainst: StateFlow<AsyncData<Boolean>> = flow {
        while (currentCoroutineContext().isActive) {
            val result = hasDevicesToVerifyAgainst()
            result
                .onSuccess {
                    emit(AsyncData.Success(it))
                }
                .onFailure {
                    Timber.e(it, "Failed to get hasDevicesToVerifyAgainst, retrying in 5s...")
                }
            withTimeoutOrNull(5_000) { devicesCheckAsked.receive() } // AGENT-PLATFORM: or as soon as it is asked for
        }
    }
        .stateIn(sessionCoroutineScope, SharingStarted.Eagerly, AsyncData.Uninitialized)

    // AGENT-PLATFORM
    override fun checkDevicesToVerifyAgainstNow() {
        devicesCheckAsked.trySend(Unit)
    }

    // AGENT-PLATFORM: afterRecovery
    override suspend fun enableBackups(): Result<Unit> = afterRecovery {
        runCatchingExceptions {
            service.enableBackups()
        }.mapFailure {
            it.mapRecoveryException()
        }
    }

    // AGENT-PLATFORM: afterRecovery
    override suspend fun enableRecovery(
        waitForBackupsToUpload: Boolean,
        passphrase: String?,
    ): Result<String> = afterRecovery {
        runCatchingExceptions {
            // The key arrives as the suspend return value (like resetRecoveryKey), avoiding a
            // flow/return-value race; the listener only feeds sub-progress.
            enableRecoveryProgressStateFlow.value = EnableRecoveryProgress.Starting
            val key = passphrase?.let { SecretStorageKey.newFromPassphrase(it) }.use { secretStorageKey ->
                service.enableRecovery(
                    waitForBackupsToUpload = waitForBackupsToUpload,
                    key = secretStorageKey,
                    progressListener = object : EnableRecoveryProgressListener {
                        override fun onUpdate(status: RustEnableRecoveryProgress) {
                            enableRecoveryProgressStateFlow.value = enableRecoveryProgressMapper.map(status)
                        }
                    },
                )
            }
            // Pin Done explicitly so observers get a coherent terminal value. For the passphrase
            // path the user never sees the SDK base58 key, so keep it out of this session-scoped
            // (in-memory) flow entirely; the caller still receives it as the return value and is
            // responsible for scrubbing it. The auto-generated path must retain the key here since
            // that is how it is surfaced to the user.
            enableRecoveryProgressStateFlow.value = EnableRecoveryProgress.Done(if (passphrase != null) "" else key)
            key
        }.mapFailure {
            it.mapRecoveryException()
        }
    }

    override fun generateRecoveryKey(): String {
        val key = SecretStorageKey()
        val formattedKey = key.toBase58()
        synchronized(pendingRecoveryKeyLock) {
            pendingRecoveryKey?.close()
            pendingRecoveryKey = key
        }
        return formattedKey
    }

    // AGENT-PLATFORM: afterRecovery
    override suspend fun activateRecoveryKey(): Result<Unit> = afterRecovery {
        val key = synchronized(pendingRecoveryKeyLock) { pendingRecoveryKey }
            ?: return@afterRecovery Result.failure(IllegalStateException("There is no recovery key to activate"))
        runCatchingExceptions {
            enableRecoveryProgressStateFlow.value = EnableRecoveryProgress.Starting
            service.enableRecovery(
                waitForBackupsToUpload = false,
                key = key,
                progressListener = object : EnableRecoveryProgressListener {
                    override fun onUpdate(status: RustEnableRecoveryProgress) {
                        enableRecoveryProgressStateFlow.value = enableRecoveryProgressMapper.map(status)
                    }
                },
            )
            // The user already has the key, so keep it out of this session-scoped (in-memory) flow.
            enableRecoveryProgressStateFlow.value = EnableRecoveryProgress.Done("")
            synchronized(pendingRecoveryKeyLock) {
                if (pendingRecoveryKey === key) pendingRecoveryKey = null
            }
            key.close()
        }.mapFailure {
            it.mapRecoveryException()
        }
    }

    override suspend fun doesBackupExistOnServer(): Result<Boolean> = withContext(dispatchers.io) {
        runCatchingExceptions {
            service.backupExistsOnServer()
        }
    }

    override fun waitForBackupUploadSteadyState(): Flow<BackupUploadState> {
        return callbackFlow {
            runCatchingExceptions {
                service.waitForBackupUploadSteadyState(
                    progressListener = object : BackupSteadyStateListener {
                        override fun onUpdate(status: RustBackupUploadState) {
                            trySend(backupUploadStateMapper.map(status))
                            if (status == RustBackupUploadState.Done) {
                                close()
                            }
                        }
                    }
                )
            }.onFailure {
                if (it is RustSteadyStateException) {
                    trySend(BackupUploadState.SteadyException(steadyStateExceptionMapper.map(it)))
                } else {
                    trySend(BackupUploadState.Error)
                }
                close()
            }
            awaitClose {}
        }
    }

    // AGENT-PLATFORM: afterRecovery
    override suspend fun disableRecovery(): Result<Unit> = afterRecovery {
        runCatchingExceptions {
            service.disableRecovery()
        }.mapFailure {
            it.mapRecoveryException()
        }
    }

    private suspend fun isLastDevice(): Result<Boolean> = withContext(dispatchers.io) {
        runCatchingExceptions {
            service.isLastDevice()
        }.mapFailure {
            it.mapRecoveryException()
        }
    }

    private suspend fun hasDevicesToVerifyAgainst(): Result<Boolean> = withContext(dispatchers.io) {
        runCatchingExceptions {
            service.hasDevicesToVerifyAgainst()
        }.mapFailure {
            it.mapClientException()
        }
    }

    // AGENT-PLATFORM: afterRecovery
    override suspend fun resetRecoveryKey(): Result<String> = afterRecovery {
        runCatchingExceptions {
            service.resetRecoveryKey()
        }.mapFailure {
            it.mapRecoveryException()
        }
    }

    // AGENT-PLATFORM: to its end though the screen leaves, as with a verification: cut before its last step, the backup's key, it left the
    // device verified, old messages without their keys, and the recovery key asked for again
    override suspend fun recover(recoveryKey: String): Result<Unit> {
        recoveryFailureSaid()
        val asking = currentCoroutineContext()
        return useRecoveryKey(
            onFailure = { if (!asking.isActive) unsaidRecoveryFailure.value = it as? RecoveryKeyException },
        ) {
            service.spiralRecoverAndFixBackup(recoveryKey)
        }
    }

    // AGENT-PLATFORM
    override val unsaidRecoveryFailure = MutableStateFlow<RecoveryKeyException?>(null)

    // AGENT-PLATFORM
    override fun recoveryFailureSaid() {
        unsaidRecoveryFailure.value = null
    }

    // AGENT-PLATFORM: whoever only checks a key has nothing replaced, the backup neither
    override suspend fun checkRecoveryKey(recoveryKey: String): Result<Unit> = useRecoveryKey {
        service.spiralRecover(recoveryKey)
    }

    // AGENT-PLATFORM
    override val isRecovering = MutableStateFlow(false)
    private val recoveryLock = Mutex()

    // AGENT-PLATFORM: counts the keys that verified this device, though the recovery wasn't done to its end, or were right on a verified one
    @Volatile private var keysThatOpened = 0

    // AGENT-PLATFORM: whatever replaces the key or the backup waits for a running recovery, and a recovery for it
    private suspend fun <T> afterRecovery(block: suspend () -> T): T = withContext(dispatchers.io) { recoveryLock.withLock { block() } }

    // AGENT-PLATFORM: one at a time. The recovery's new state comes a moment after its end: that is waited for too, or Chats would ask for the
    // key it has just been given. Not for long, as it may end well and leave the state as it was (a secret that wasn't imported)
    private suspend fun useRecoveryKey(
        onFailure: (Throwable) -> Unit = {},
        use: suspend () -> Unit,
    ): Result<Unit> = withContext(NonCancellable + dispatchers.io) {
        recoveryLock.withLock {
            val wasVerified = service.verificationState() == VerificationState.VERIFIED
            isRecovering.value = true
            try {
                runCatchingExceptions { use() }
                    .recoverCatching { error -> error.mapRecoveryKeyException()?.let { throw it } ?: Unit }
                    .onSuccess { withTimeoutOrNull(RECOVERED_STATE_WAIT) { recoveryStateStateFlow.first { it != RecoveryState.INCOMPLETE } } }
                    .onFailure(onFailure)
                    .also { if (service.verificationState() == VerificationState.VERIFIED && (it.isSuccess || !wasVerified)) keysThatOpened++ }
            } finally {
                isRecovering.value = false
            }
        }
    }

    override suspend fun deviceCurve25519(): String? = withContext(dispatchers.io) {
        runCatchingExceptions { service.curve25519Key() }.getOrNull()
    }

    override suspend fun deviceEd25519(): String? = withContext(dispatchers.io) {
        runCatchingExceptions { service.ed25519Key() }.getOrNull()
    }

    override suspend fun startIdentityReset(): Result<IdentityResetHandle?> {
        val keysThatOpened = keysThatOpened // AGENT-PLATFORM
        return afterRecovery {
            runCatchingExceptions {
                // AGENT-PLATFORM: a reset would lose what the key opened while it waited
                check(keysThatOpened == this.keysThatOpened) { "The recovery key confirmed this device meanwhile" }
                service.resetIdentity()
            }.flatMap { handle ->
                RustIdentityResetHandleFactory.create(sessionId, handle, dispatchers.io)
            }
        }
    }

    override suspend fun pinUserIdentity(userId: UserId): Result<Unit> = withContext(dispatchers.io) {
        runCatchingExceptions {
            getUserIdentityInternal(userId).pin()
        }
    }

    override suspend fun withdrawVerification(userId: UserId): Result<Unit> = withContext(dispatchers.io) {
        runCatchingExceptions {
            getUserIdentityInternal(userId).withdrawVerification()
        }
    }

    override suspend fun getUserIdentity(userId: UserId, fallbackToServer: Boolean): Result<IdentityState?> = withContext(dispatchers.io) {
        runCatchingExceptions {
            // AGENT-PLATFORM: no identity yet is an answer, not a failure (A12-3, the first run's identity gate)
            val identity = service.userIdentity(userId.value, fallbackToServer) ?: return@runCatchingExceptions null
            val isVerified = identity.isVerified()
            when {
                identity.hasVerificationViolation() -> IdentityState.VerificationViolation
                isVerified -> IdentityState.Verified
                !isVerified -> IdentityState.Pinned
                else -> null
            }
        }
    }

    private suspend fun getUserIdentityInternal(userId: UserId, fallbackToServer: Boolean = true): UserIdentity {
        return service.userIdentity(
            userId = userId.value,
            fallbackToServer = fallbackToServer,
        ) ?: error("User identity not found")
    }

    fun close() {
        service.close()
    }
}
