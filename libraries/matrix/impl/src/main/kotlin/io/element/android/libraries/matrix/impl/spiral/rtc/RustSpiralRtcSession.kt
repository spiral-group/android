/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.rtc

import io.element.android.libraries.core.extensions.mapFailure
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.exception.ClientException
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcCredentials
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcJoinConfiguration
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcJoinException
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcMembership
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcSession
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcUpdate
import io.element.android.libraries.matrix.impl.exception.mapClientException
import io.element.android.libraries.matrix.impl.util.cancelAndDestroy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.MatrixRtcJoinException
import org.matrix.rustcomponents.sdk.MatrixRtcSession
import org.matrix.rustcomponents.sdk.MatrixRtcSessionListener
import org.matrix.rustcomponents.sdk.MatrixRtcSessionUpdate
import org.matrix.rustcomponents.sdk.SpiralVerifiedUserProblem
import timber.log.Timber

/**
 * Subscribes when created, so that nothing sent by a join is missed. The Rust thread only puts updates in [channel]: one
 * queue keeps their order, and it has no limit, as a lost key would end the sound of the call.
 *
 * What changes the membership runs in [actions], so a caller that stops waiting leaves it to finish. Cancelling it would drop
 * the Rust future midway: a leave would then not be sent, and can't be tried again. The join is the exception: the SDK makes a
 * cancelled join publish and ring nothing and withdraw what it published, so a caller that stops waiting cancels it.
 */
class RustSpiralRtcSession(
    private val inner: MatrixRtcSession,
    private val dispatcher: CoroutineDispatcher,
) : SpiralRtcSession {
    private val channel = Channel<SpiralRtcUpdate>(Channel.UNLIMITED)
    private val lock = Any()
    private var isClosed = false
    private val actionsJob = SupervisorJob()
    private val actions = CoroutineScope(actionsJob + dispatcher)

    override val ownIdentity: String = inner.ownIdentity()

    override val updates: Flow<SpiralRtcUpdate> = channel.receiveAsFlow()

    private val taskHandle = inner.subscribe(QueueingListener(channel))

    override suspend fun isJoined(): Result<Boolean> = call { inner.isJoined() }

    override suspend fun join(configuration: SpiralRtcJoinConfiguration): Result<Unit> {
        val join = start(map = Throwable::mapJoinException) { inner.join(configuration.map()) } ?: return closed()
        return try {
            join.await()
        } catch (e: CancellationException) {
            // The caller's own cancel, or a ceiling's: the SDK undoes what the join did
            join.cancel()
            throw e
        }
    }

    override suspend fun leave(): Result<Unit> = action { inner.leave() }

    override suspend fun notificationEventId(): Result<EventId?> = call { inner.rtcNotificationEventId()?.let(::EventId) }

    override suspend fun updateCallIntent(callIntent: CallIntent): Result<Unit> = action { inner.updateCallIntent(callIntent.map()) }

    override suspend fun updateLanguage(language: String?): Result<Unit> = action { inner.updateLanguage(language) }

    override suspend fun transportCredentials(): Result<SpiralRtcCredentials> = call { inner.transportCredentials().map() }

    override suspend fun memberships(): Result<List<SpiralRtcMembership>> = call { inner.memberships().map { it.map() } }

    override fun close() {
        synchronized(lock) {
            if (isClosed) return
            isClosed = true
        }
        taskHandle.cancelAndDestroy()
        channel.close()
        // At once, not after a join in flight: Rust then undoes that join itself, and only if no redial took its place.
        // Does nothing for a session that has left or never joined.
        actions.launch {
            runCatchingExceptions { inner.leave() }.onFailure { Timber.w(it, "Could not leave a closed call session") }
        }
        // Once the last action is over
        actionsJob.invokeOnCompletion { inner.destroy() }
        actionsJob.complete()
    }

    private suspend fun <T> action(block: suspend () -> T): Result<T> = start(block = block)?.await() ?: closed()

    /** Null once closed. */
    private suspend fun <T> start(map: (Throwable) -> Throwable = Throwable::mapClientException, block: suspend () -> T): Deferred<Result<T>>? =
        withContext(dispatcher) {
            synchronized(lock) {
                // Run in the lock up to its first suspension, where Rust has noted a join: the leave of close() finds it
                if (isClosed) {
                    null
                } else {
                    actions.async(start = CoroutineStart.UNDISPATCHED) {
                        runCatchingExceptions { block() }.mapFailure(map)
                    }
                }
            }
        }

    private fun <T> closed(): Result<T> = Result.failure(ClientException.Other("The session is closed"))

    private suspend fun <T> call(block: suspend () -> T): Result<T> = withContext(dispatcher) {
        runCatchingExceptions { block() }.mapFailure { it.mapClientException() }
    }
}

/** The SDK's bounded failures as the app's; anything else as a client failure, so Rust's text never reaches a screen. */
private fun Throwable.mapJoinException(): Throwable = when (this) {
    is MatrixRtcJoinException.MembersUnavailable -> SpiralRtcJoinException.MembersUnavailable()
    is MatrixRtcJoinException.TimedOut -> SpiralRtcJoinException.TimedOut()
    is MatrixRtcJoinException.RingRefused -> problem.named() ?: SpiralRtcJoinException.RingKeysNotShared()
    is MatrixRtcJoinException.RingKeyShareFailed -> SpiralRtcJoinException.RingKeysNotShared()
    is MatrixRtcJoinException.Client -> source.mapClientException()
    else -> mapClientException()
}

/**
 * The one person the SDK names (it fills exactly one of the two, for one user, chosen in Rust for both apps); null when it names nobody,
 * which has nothing to decide.
 */
private fun SpiralVerifiedUserProblem.named(): SpiralRtcJoinException.RingRefused? =
    changedIdentityUsers.firstOrNull()?.let { SpiralRtcJoinException.RingRefused(UserId(it), insecureDevices = null) }
        ?: unsignedDevices.entries.firstOrNull()?.let { (userId, devices) -> SpiralRtcJoinException.RingRefused(UserId(userId), devices.map(::DeviceId)) }

/**
 * Not an inner class: Rust holds it as long as it is subscribed, and must not hold a session nobody closed.
 */
private class QueueingListener(private val channel: SendChannel<SpiralRtcUpdate>) : MatrixRtcSessionListener {
    override fun onUpdate(update: MatrixRtcSessionUpdate) {
        channel.trySend(update.map())
    }
}
