/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl

import android.os.Build
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.lockscreen.api.LockScreenService
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.pushproviders.api.PushHandler
import io.element.android.libraries.pushstore.api.clientsecret.PushClientSecret
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.spiralpush.api.SpiralNotificationChannels
import io.element.android.libraries.spiralpush.api.SpiralNotificationsAllowed
import io.element.android.libraries.spiralpush.api.SpiralOnScreen
import io.element.android.libraries.spiralpush.api.SpiralPushReceiver
import io.element.android.libraries.spiralpush.api.SpiralTarget
import io.element.android.libraries.spiralpush.impl.feed.FeedPushNamer
import io.element.android.libraries.spiralpush.impl.notifications.SpiralNotificationPresenter
import io.element.android.libraries.spiralpush.impl.registration.SpiralPushDevices
import io.element.android.libraries.spiralrules.push.FeedPushWords
import io.element.android.libraries.spiralrules.push.SpiralPushDecision
import io.element.android.libraries.spiralrules.push.SpiralPushFacts
import io.element.android.libraries.spiralrules.push.SpiralPushPayload
import io.element.android.libraries.spiralrules.push.SpiralPushRoute
import io.element.android.libraries.spiralrules.push.SpiralPushShowRule
import io.element.android.services.appnavstate.api.AppForegroundStateService
import io.element.android.services.toolbox.api.sdk.BuildVersionSdkIntProvider
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.time.Duration.Companion.milliseconds

private const val TAG = "SpiralPush"

/**
 * The platform's direct pushes, from the provider to the shade (A13 § 4.3, § 7). What is shown is [SpiralPushShowRule]'s alone:
 * this class reads what it needs to know and does what it says.
 */
@ContributesBinding(AppScope::class)
class DefaultSpiralPushReceiver(
    private val pushHandler: PushHandler,
    private val pushClientSecret: PushClientSecret,
    private val sessionStore: SessionStore,
    private val spiralPushDevices: SpiralPushDevices,
    private val notificationsAllowed: SpiralNotificationsAllowed,
    private val lockScreenService: LockScreenService,
    private val onScreen: SpiralOnScreen,
    private val appForegroundStateService: AppForegroundStateService,
    private val buildVersionSdkIntProvider: BuildVersionSdkIntProvider,
    private val channels: SpiralNotificationChannels,
    private val presenter: SpiralNotificationPresenter,
    private val namer: FeedPushNamer,
    private val deletedMessages: SpiralDeletedMessages,
    private val systemClock: SystemClock,
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
) : SpiralPushReceiver {
    override fun claims(data: Map<String, String?>): Boolean = SpiralPushPayload.claims(data)

    override suspend fun receive(data: Map<String, String?>, providerInfo: String, sentAtMillis: Long?) {
        runCatchingExceptions {
            val payload = SpiralPushPayload.parse(data)
            when (val decision = decide(payload, sentAtMillis)) {
                // No value of a push reaches the push history, the logs or the counters (A13 § 4.4)
                is SpiralPushDecision.Count -> pushHandler.handleInvalid(providerInfo, decision.keys.joinToString())
                is SpiralPushDecision.Drop -> onDropped(payload, decision.reason)
                is SpiralPushDecision.Show -> {
                    // Taken here, in the order the pushes come: per tag the newest wins, and a late one posts nothing
                    val turn = presenter.take(decision)
                    val entryId = decision.nameFrom
                    if (entryId == null) {
                        try {
                            post(turn, decision, named = null)
                        } finally {
                            presenter.release(turn)
                        }
                    } else {
                        // Named off the provider's thread, which is the only one for every push: a ring must not wait behind a like
                        // (A13 C5). Posted once, when named or when the budget has passed
                        appCoroutineScope.launch {
                            try {
                                nameAndPost(payload, sentAtMillis, turn, decision, entryId)
                            } finally {
                                presenter.release(turn)
                            }
                        }
                    }
                }
            }
        }.onFailure { Timber.tag(TAG).e("Direct push failed: ${it.javaClass.simpleName}") } // a class name, never the message
    }

    private suspend fun nameAndPost(
        payload: SpiralPushPayload?,
        sentAtMillis: Long?,
        turn: SpiralNotificationPresenter.Turn,
        decision: SpiralPushDecision.Show,
        entryId: String,
    ) {
        runCatchingExceptions {
            val words = namer.words(SessionId(decision.sessionId), entryId)
            // The rule again, with what is true now: a sign-out, the PIN or the screen may have changed while it was named
            when (val now = decide(payload, sentAtMillis)) {
                is SpiralPushDecision.Show -> post(turn, now, named = words.takeIf { now.nameFrom != null })
                // Its turn ends with the caller's finally, so an older push of the tag may still post
                is SpiralPushDecision.Drop -> onDropped(payload, now.reason)
                is SpiralPushDecision.Count -> Unit
            }
        }.onFailure { Timber.tag(TAG).e("Direct push failed: ${it.javaClass.simpleName}") }
    }

    private suspend fun post(turn: SpiralNotificationPresenter.Turn, decision: SpiralPushDecision.Show, named: FeedPushWords?) {
        // A push may start the process without the activity, and so before the channels exist
        channels.create()
        when (presenter.show(turn, decision, named)) {
            SpiralNotificationPresenter.Outcome.Posted -> withdrawIfEnding(decision)
            SpiralNotificationPresenter.Outcome.Superseded -> Timber.tag(TAG).i("A direct push of kind ${decision.subject.kind} was superseded")
            SpiralNotificationPresenter.Outcome.NotPosted -> Timber.tag(TAG).w("A direct push of kind ${decision.subject.kind} could not be posted")
        }
    }

    /** A sign-out that began while it was posted, or ended meanwhile, leaves nothing of it in the shade. */
    private suspend fun withdrawIfEnding(decision: SpiralPushDecision.Show) {
        val sessionId = SessionId(decision.sessionId)
        if (spiralPushDevices.isSigningOut(sessionId) || sessionStore.getSession(sessionId.value) == null) {
            presenter.withdraw(decision)
            Timber.tag(TAG).i("A direct push of kind ${decision.subject.kind} was taken back: its account signs out")
        }
    }

    /** Firebase dropped what it kept: every account syncs once (A13 § 9.4). Called off FCM's only thread, never throws. */
    override suspend fun onDeletedMessages() {
        runCatchingExceptions { deletedMessages() }.onFailure { Timber.tag(TAG).e("Dropped pushes: ${it.javaClass.simpleName}") }
    }

    /** What the rule needs, read now. Only the account the secret names is looked at; no account is guessed. */
    private suspend fun decide(payload: SpiralPushPayload?, sentAtMillis: Long?): SpiralPushDecision {
        val secret = (payload as? SpiralPushPayload.Subject)?.clientSecret
        val facts = secret?.let { pushClientSecret.getUserIdFromSecret(it) }?.let { facts(it, sentAtMillis) }
        return SpiralPushShowRule.decide(payload, facts)
    }

    /**
     * The sign-out first, then the session: a sign-out marks itself before it removes the session, so one that lands between the
     * two reads is seen by one of them; one that lands after both is caught by the look after posting.
     */
    private suspend fun facts(sessionId: SessionId, sentAtMillis: Long?): SpiralPushFacts {
        val isSigningOut = spiralPushDevices.isSigningOut(sessionId)
        val isSignedIn = sessionStore.getSession(sessionId.value) != null
        // Not read for an account that is gone: its push store may be reset already, and reading it would make it again
        val notificationsAllowed = isSignedIn && notificationsAllowed(sessionId)
        val isPinOn = lockScreenService.isPinSetup().first()
        val shown = onScreen.shown.value?.takeIf { appForegroundStateService.isInForeground.value && it.sessionId == sessionId }
        return SpiralPushFacts(
            sessionId = sessionId.value,
            isSignedIn = isSignedIn,
            isSigningOut = isSigningOut,
            notificationsAllowed = notificationsAllowed,
            isPinOn = isPinOn,
            onScreen = shown?.target?.toRoute(),
            canAskUnlock = buildVersionSdkIntProvider.isAtLeast(Build.VERSION_CODES.S),
            pushAge = sentAtMillis?.let { (systemClock.epochMillis() - it).milliseconds },
        )
    }

    private suspend fun onDropped(payload: SpiralPushPayload?, reason: SpiralPushDecision.Reason) {
        val subject = payload as? SpiralPushPayload.Subject ?: return
        // The kind and why only: never an id, a secret or the account
        Timber.tag(TAG).i("A direct push of kind ${subject.kind} is not shown: $reason")
        if (reason == SpiralPushDecision.Reason.NotAllowed) {
            // The phone shows nothing for this account: the registry is brought in line, which removes its row (A13 § 5.4)
            subject.clientSecret?.let { pushClientSecret.getUserIdFromSecret(it) }?.let { spiralPushDevices.later(it) }
        }
    }
}

/** What a screen shows, as the rule compares it with what a push is about. The activity hides nothing: it only clears; no push is of an agent. */
private fun SpiralTarget.toRoute(): SpiralPushRoute? = when (this) {
    is SpiralTarget.Approval -> SpiralPushRoute.Approval(id)
    is SpiralTarget.Post -> SpiralPushRoute.Post(id)
    SpiralTarget.Notices -> SpiralPushRoute.Notices
    SpiralTarget.Activity, is SpiralTarget.Agent, is SpiralTarget.AgentLimit -> null
}
