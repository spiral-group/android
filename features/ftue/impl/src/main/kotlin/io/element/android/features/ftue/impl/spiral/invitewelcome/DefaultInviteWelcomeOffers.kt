/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral.invitewelcome

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.features.ftue.api.invitewelcome.InviteWelcomeOffers
import io.element.android.features.ftue.api.invitewelcome.Inviter
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.PerClientMemory
import io.element.android.libraries.matrix.ui.spiral.SpiralSessionTask
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Asks the platform once per session start, once per Matrix client, whether the invite welcome is owed (W10 § 3.7, A12-A14 § 7) and
 * holds the inviter until the logged-in flow shows it. Shown is written on this device before the platform is told, so that a write lost
 * with the app is only tried again, never shown twice; the platform's answer then settles it for the account.
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class, binding = binding<InviteWelcomeOffers>())
@ContributesIntoSet(SessionScope::class, binding = binding<SpiralSessionTask>())
class DefaultInviteWelcomeOffers(
    private val platform: AgentPlatformClient,
    private val matrixClient: MatrixClient,
    private val store: InviteWelcomeStore,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
    memory: InviteWelcomeMemory,
) : InviteWelcomeOffers, SpiralSessionTask {
    /**
     * The client's ([InviteWelcomeMemory]): its start asks once; a rebuilt logged-in flow, or a recreated activity's session graph, runs
     * the task again and must not ask twice, nor lose the offer on screen, but a run cancelled before its end (the flow went with the
     * screen) is run again.
     */
    private val welcome = memory.of(matrixClient)
    override val offer: StateFlow<Inviter?> = welcome.offer.asStateFlow()

    override suspend fun run() = welcome.runLock.withLock {
        if (welcome.hasRun) return@withLock
        decideOnce()
        welcome.hasRun = true
    }

    private suspend fun decideOnce() {
        val flags = store.flags()
        val answer = if (InviteWelcomeRules.needsAnswer(flags.hasSettled, flags.hasShown)) readInvitedBy() else null
        when (val decision = InviteWelcomeRules.decide(flags.hasSettled, flags.hasShown, answer, matrixClient.sessionId.value)) {
            InviteWelcomeDecision.Nothing, InviteWelcomeDecision.AskNextStart -> Unit
            InviteWelcomeDecision.RecordOnly -> record()
            InviteWelcomeDecision.Settle -> store.setSettled()
            is InviteWelcomeDecision.Offer -> if (MatrixPatterns.isUserId(decision.inviterUserId)) {
                val inviter = UserId(decision.inviterUserId)
                // Read first, so that the page has its words from its first frame; without them it greets the ID's localpart
                val profile = matrixClient.getProfile(inviter).getOrNull()
                welcome.offer.value = Inviter(inviter, profile?.displayName, profile?.avatarUrl)
            } else {
                // An ID this build can't read has nobody to greet
                store.setSettled()
            }
        }
    }

    override fun onShown() {
        if (!welcome.hasBeenShown.compareAndSet(false, true)) return
        sessionCoroutineScope.launch {
            withContext(NonCancellable) {
                store.setShown()
                record()
            }
        }
    }

    override fun onClosed() {
        welcome.offer.value = null
    }

    private suspend fun readInvitedBy(): InvitedByAnswer =
        when (val answer = runCatchingExceptions { platform.me.getInvitedBy() }.getOrNull()) {
            is AgentPlatformResult.Success -> InvitedByAnswer.Known(answer.value.welcomeOwed, answer.value.inviterUserId)
            is AgentPlatformResult.Failure -> {
                Timber.tag(TAG).w("Could not read who invited the person: ${answer.error.message}")
                InvitedByAnswer.Failed
            }
            null -> InvitedByAnswer.Failed
        }

    private suspend fun record() {
        when (val answer = runCatchingExceptions { platform.me.markInviteWelcomed() }.getOrNull()) {
            is AgentPlatformResult.Success -> store.setSettled()
            is AgentPlatformResult.Failure -> Timber.tag(TAG).w("Could not record the welcome: ${answer.error.message}")
            null -> Timber.tag(TAG).w("Could not record the welcome")
        }
    }

    private companion object {
        const val TAG = "InviteWelcome"
    }
}

/** One client's welcome: asked once during its life, the offer it holds, shown once. */
class ClientInviteWelcome {
    /** A run at a time, whichever graph's it is. */
    val runLock = Mutex()

    /** Under [runLock]. */
    var hasRun = false
    val offer = MutableStateFlow<Inviter?>(null)
    val hasBeenShown = AtomicBoolean(false)
}

/**
 * Each client's [ClientInviteWelcome] ([PerClientMemory]): a recreated activity's new session graph neither asks the platform again nor
 * loses an offer on screen; a new client, a sign-in or a launch, asks once.
 */
@SingleIn(AppScope::class)
@Inject
class InviteWelcomeMemory : PerClientMemory<ClientInviteWelcome>(::ClientInviteWelcome)
