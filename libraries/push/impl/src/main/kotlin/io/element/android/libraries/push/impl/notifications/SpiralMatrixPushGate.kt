/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.push.impl.notifications

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.lockscreen.api.LockScreenService
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.push.impl.notifications.model.NotifiableEvent
import io.element.android.libraries.pushstore.api.UserPushStoreFactory
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.spiralpush.api.SpiralSignOutState
import io.element.android.libraries.spiralrules.push.SpiralMatrixEvent
import io.element.android.libraries.spiralrules.push.SpiralMatrixPushDecision
import io.element.android.libraries.spiralrules.push.SpiralMatrixPushFacts
import io.element.android.libraries.spiralrules.push.SpiralMatrixPushRule
import io.element.android.services.appnavstate.api.AppNavigationStateService
import kotlinx.coroutines.flow.first

/**
 * Reads what [SpiralMatrixPushRule] needs about a pushed Matrix event, now, and asks it. Every Matrix push goes through here between
 * its fetch and the shade (A13 § 9); nothing else decides whether one is shown.
 */
interface SpiralMatrixPushGate {
    /**
     * @param sessionId the account the push's secret named.
     * @param event what the fetch made of it.
     * @param notifiable the event to show, to compare with what is on screen; `null` for a redaction.
     */
    suspend fun decide(sessionId: SessionId, event: SpiralMatrixEvent, notifiable: NotifiableEvent?): SpiralMatrixPushDecision

    /** The account signs out or has: what was just posted for it is taken back (the rule again, after posting). */
    suspend fun isEnding(sessionId: SessionId): Boolean
}

@ContributesBinding(AppScope::class)
class DefaultSpiralMatrixPushGate(
    private val sessionStore: SessionStore,
    private val signOutState: SpiralSignOutState,
    private val userPushStoreFactory: UserPushStoreFactory,
    private val appNavigationStateService: AppNavigationStateService,
    private val lockScreenService: LockScreenService,
) : SpiralMatrixPushGate {
    override suspend fun decide(sessionId: SessionId, event: SpiralMatrixEvent, notifiable: NotifiableEvent?): SpiralMatrixPushDecision {
        // The sign-out first, then the session: a sign-out marks itself before it removes the session, so one that lands between the
        // two reads is seen by one of them; one that lands after both is caught by isEnding after posting
        val isSigningOut = signOutState.isSigningOut(sessionId)
        val isSignedIn = sessionStore.getSession(sessionId.value) != null
        // Not read for an account that is gone: its push store may be reset already, and reading it would make it again
        val allowed = isSignedIn && userPushStoreFactory.getOrCreate(sessionId).getNotificationEnabledForDevice().first()
        val facts = SpiralMatrixPushFacts(
            isSignedIn = isSignedIn,
            isSigningOut = isSigningOut,
            notificationsAllowed = allowed,
            event = event,
            roomOnScreen = notifiable != null && appNavigationStateService.appNavigationState.value.shouldIgnoreEvent(notifiable),
            isPinOn = lockScreenService.isPinSetup().first(),
        )
        return SpiralMatrixPushRule.decide(facts)
    }

    /**
     * Read after posting. The order of its two reads doesn't matter here: a sign-out marks itself before the session is removed, so
     * one under way is seen by either read; and one that removes the session after both reads is followed by its listeners, the
     * drawer's `onSessionDeleted` (which clears every notification of the account) and the ring notice's, which run after the removal.
     */
    override suspend fun isEnding(sessionId: SessionId): Boolean {
        val facts = SpiralMatrixPushFacts(
            isSignedIn = sessionStore.getSession(sessionId.value) != null,
            isSigningOut = signOutState.isSigningOut(sessionId),
            notificationsAllowed = true,
            event = SpiralMatrixEvent.Shown,
            roomOnScreen = false,
            isPinOn = false,
        )
        val decision = SpiralMatrixPushRule.decide(facts)
        return decision is SpiralMatrixPushDecision.Drop
    }
}
