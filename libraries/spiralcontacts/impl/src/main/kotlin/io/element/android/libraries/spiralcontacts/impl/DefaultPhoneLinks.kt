/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.lockscreen.api.LockScreenLockState
import io.element.android.features.lockscreen.api.LockScreenService
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformProblemType
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.isRateLimited
import io.element.android.libraries.agentplatform.api.isUnauthorized
import io.element.android.libraries.agentplatform.api.model.CompletePhoneRequest
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumber
import io.element.android.libraries.spiralcontacts.api.PhoneLinkAccounts
import io.element.android.libraries.spiralcontacts.api.PhoneLinkEnd
import io.element.android.libraries.spiralcontacts.api.PhoneLinkState
import io.element.android.libraries.spiralcontacts.api.PhoneLinks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The server asks for five seconds when it can't tell; a longer wait is the person's to choose. */
private val SEND_AGAIN_AFTER: Duration = 5.seconds
private val LONGEST_WAIT: Duration = 10.seconds
private const val SENDS = 3

/**
 * Every code that comes back is sent, one after another: one that is dropped can be finished by whoever made its link until it dies, and the
 * server's refusal is what kills it. Neither a code nor a nonce is ever logged.
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultPhoneLinks(
    private val platform: AgentPlatformClient,
    private val ownPhoneNumber: OwnPhoneNumber,
    private val accounts: PhoneLinkAccounts,
    private val matrixClient: MatrixClient,
    private val lockScreenService: LockScreenService,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
) : PhoneLinks {
    private val oneAtATime = Mutex()

    /** On their way, or waiting for their turn. */
    private val sending = mutableSetOf<String>()

    /** The code [PhoneLinkEnd.NotSent] speaks of. */
    @Volatile private var unsent: String? = null

    private val mutableState = MutableStateFlow<PhoneLinkState>(PhoneLinkState.Idle)
    override val state: StateFlow<PhoneLinkState> = mutableState.asStateFlow()

    override suspend fun start(): String? = when (val answer = platform.me.createPhoneLink()) {
        is AgentPlatformResult.Success -> {
            // Without it the way back would find no account but the one on screen
            accounts.remember(matrixClient.sessionId, answer.value.returnNonce, sessionCoroutineScope)
            answer.value.url
        }
        is AgentPlatformResult.Failure -> {
            Timber.w("No page to confirm a phone number: ${answer.error.message}")
            // The feature may be off by now, and then the screens go
            ownPhoneNumber.refresh()
            null
        }
    }

    override fun finish(code: String) {
        // The same link tapped twice
        if (!synchronized(sending) { sending.add(code) }) return
        mutableState.value = PhoneLinkState.Finishing
        sessionCoroutineScope.launch {
            oneAtATime.withLock {
                mutableState.value = PhoneLinkState.Finishing
                val end = sendOnceUnlocked(code)
                unsent = code.takeIf { end == PhoneLinkEnd.NotSent }
                mutableState.value = end?.let(PhoneLinkState::Ended) ?: PhoneLinkState.Idle
            }
        }
    }

    override suspend fun finishUnasked(code: String): PhoneLinkEnd? {
        if (!synchronized(sending) { sending.add(code) }) return null
        // In the session's scope: whoever asked may go, the code is sent
        return sessionCoroutineScope.async { oneAtATime.withLock { sendOnceUnlocked(code) } }.await()
    }

    private suspend fun sendOnceUnlocked(code: String): PhoneLinkEnd? {
        awaitUnlocked()
        val end = send(code)
        Timber.i("Confirming a phone number ended: ${end ?: "done"}")
        synchronized(sending) { sending.remove(code) }
        return end
    }

    override fun sendAgain() {
        unsent?.let(::finish)
    }

    override fun dismiss() {
        val shown = mutableState.value
        if (shown is PhoneLinkState.Ended && mutableState.compareAndSet(shown, PhoneLinkState.Idle)) unsent = null
    }

    /** A link opened over a locked app changes nothing until its owner is there. A process that starts isn't known to be locked at first. */
    private suspend fun awaitUnlocked() {
        combine(lockScreenService.isLockStateKnown, lockScreenService.lockState) { isKnown, lockState ->
            isKnown && lockState == LockScreenLockState.Unlocked
        }.first { it }
    }

    /** Null once there is nothing more to say than the number itself. */
    private suspend fun send(code: String): PhoneLinkEnd? {
        var sends = 0
        while (true) {
            val error = when (val answer = platform.me.completePhone(CompletePhoneRequest(code))) {
                is AgentPlatformResult.Success -> return endOf(answer.value.result)
                is AgentPlatformResult.Failure -> answer.error
            }
            val wait = error.waitBeforeSendingAgain()
            if (wait == null || ++sends == SENDS) return endOf(error)
            delay(wait)
        }
    }

    private suspend fun endOf(result: String): PhoneLinkEnd? {
        if (result == TAKEN) return PhoneLinkEnd.Taken
        val isRead = ownPhoneNumber.refresh()
        // Added and not to be seen: sent again, the same code answers the same
        return PhoneLinkEnd.NotSent.takeIf { result == LINKED && !isRead }
    }

    private suspend fun endOf(error: AgentPlatformError): PhoneLinkEnd? {
        Timber.w("A phone number could not be put on the account: ${error.message}")
        // Done, by a server that says it in a way this build can't read
        if (error is AgentPlatformError.Decoding) {
            ownPhoneNumber.refresh()
            return null
        }
        return when ((error as? AgentPlatformError.Http)?.problemType) {
            AgentPlatformProblemType.PhoneLinkOtherAccount -> PhoneLinkEnd.OtherAccount
            AgentPlatformProblemType.PhoneLinkExpired -> PhoneLinkEnd.Expired
            AgentPlatformProblemType.PhoneLinkUnavailable,
            AgentPlatformProblemType.PhoneNotForThisAccount -> {
                ownPhoneNumber.refresh()
                PhoneLinkEnd.Failed
            }
            else -> when {
                error.isRateLimited -> PhoneLinkEnd.TooManyTries
                // The token was refreshed already, so no retry here can work, and the code doesn't outlast the next sign-in for sure
                error.isUnauthorized -> PhoneLinkEnd.Expired
                error is AgentPlatformError.Network || error.isServerFailure -> PhoneLinkEnd.NotSent
                else -> PhoneLinkEnd.Failed
            }
        }
    }

    private fun AgentPlatformError.waitBeforeSendingAgain(): Duration? {
        val failure = this as? AgentPlatformError.Http ?: return null
        if (!isServerFailure || failure.problemType == AgentPlatformProblemType.PhoneLinkUnavailable) return null
        return (failure.retryAfter ?: SEND_AGAIN_AFTER).takeIf { it <= LONGEST_WAIT }
    }

    private val AgentPlatformError.isServerFailure: Boolean
        get() = this is AgentPlatformError.Http && status >= 500

    private companion object {
        const val LINKED = "linked"
        const val TAKEN = "taken"
    }
}
