/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.delete

import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.logout.api.BeforeSignOutSteps
import io.element.android.features.logout.api.around
import io.element.android.features.spiralaccount.api.PendingAccountDeletions
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.spiral.AccountEnd
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/** Why the account stays, in words that are true of it (W10 § 8.9). */
enum class DeletionFailure {
    /** Nothing left the phone. */
    Offline,

    /** Refused, or no answer after the request went out, and the account's credentials still work. */
    Refused,
}

/**
 * Deletes the account (W10 § 8.9, A16-A17-A20 § 6.6), server first: the steps before a sign-out, `DELETE /me` (the platform has MAS
 * deactivate and erase the Matrix account first, and deletes nothing when it can't), then the session goes.
 *
 * The session ends only when the server confirmed (any 2xx, whatever its body says, decision 96), or when this deletion has already
 * killed the account's credentials: then it ends as the server's sign-out does, and the page that says why tells it is a deletion
 * ([PendingAccountDeletions], written before the request, so a process death in the middle is told the same). Any other outcome keeps the
 * working session, and the person sees why. Session-wide, so that a recreated page finds the deletion that is running.
 */
@SingleIn(SessionScope::class)
@Inject
class AccountDeletion(
    private val client: AgentPlatformClient,
    private val matrixClient: MatrixClient,
    private val beforeSignOut: BeforeSignOutSteps,
    private val pendingDeletions: PendingAccountDeletions,
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
) {
    @Immutable
    sealed interface Progress {
        data object Idle : Progress

        data object Running : Progress

        /** The account stays; shown until the person closes it, and only they start again. */
        data class Failed(val failure: DeletionFailure) : Progress
    }

    private val mutableProgress = MutableStateFlow<Progress>(Progress.Idle)
    val progress: StateFlow<Progress> = mutableProgress.asStateFlow()

    /** Sends the request once per call that returns true; false while one is away. */
    fun start(): Boolean {
        val previous = mutableProgress.value
        if (previous == Progress.Running || !mutableProgress.compareAndSet(previous, Progress.Running)) return false
        appCoroutineScope.launch {
            runCatchingExceptions { delete() }
                .onSuccess { Timber.i("The account's deletion ended its session: $it") }
                .onFailure { failure ->
                    Timber.w("The account wasn't deleted, the session stays: ${failure.message}")
                    mutableProgress.value = Progress.Failed(failure.toDeletionFailure())
                }
        }
        return true
    }

    /** The person closed the failure. */
    fun dismissFailure() {
        if (mutableProgress.value is Progress.Failed) mutableProgress.value = Progress.Idle
    }

    // Once the person confirmed, it runs to its end whatever happens to the screen
    private suspend fun delete(): AccountEnd = withContext(NonCancellable) {
        val userId = matrixClient.sessionId.value
        var mark: String? = null
        try {
            var end: AccountEnd? = null
            beforeSignOut.around {
                // After the steps, one of which clears a stale mark of an ordinary sign-out
                mark = pendingDeletions.mark(userId)
                end = matrixClient.logoutAfter(
                    endAccount = ::requestDeletion,
                    checkCredentials = ::checkCredentials,
                    wasSent = { !(it is AgentPlatformError.Network && !it.mayHaveBeenSent) },
                )
            }
            val ended = checkNotNull(end)
            // Credentials gone without a confirmation: the page of the ended session says it is a deletion, and clears the mark
            if (ended == AccountEnd.Confirmed) mark?.let { pendingDeletions.clearMark(userId, it) }
            ended
        } catch (failure: Exception) {
            mark?.let { pendingDeletions.clearMark(userId, it) }
            throw failure
        }
    }

    private suspend fun requestDeletion() {
        when (val answer = client.me.deleteMe()) {
            is AgentPlatformResult.Success -> Unit
            is AgentPlatformResult.Failure -> when (val error = answer.error) {
                // A 2xx this build can't read is still the server's confirmation (decision 96): the counters are never read here
                is AgentPlatformError.Decoding -> Timber.i("The deletion was confirmed with an answer this build can't read")
                else -> throw error
            }
        }
    }

    /**
     * A request with the account's token. Its answer decides nothing: when the token is refused, its refresh goes through the SDK, which
     * reports a refresh token that died with the account; an expired token whose refresh couldn't run is refused just the same.
     */
    private suspend fun checkCredentials() {
        client.me.getSignInMethods()
    }
}

private fun Throwable.toDeletionFailure(): DeletionFailure = when {
    this is AgentPlatformError.Network && !mayHaveBeenSent -> DeletionFailure.Offline
    else -> DeletionFailure.Refused
}
