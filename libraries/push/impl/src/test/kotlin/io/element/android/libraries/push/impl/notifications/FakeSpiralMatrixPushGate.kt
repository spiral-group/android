/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.push.impl.notifications

import io.element.android.features.lockscreen.api.LockScreenService
import io.element.android.features.lockscreen.test.FakeLockScreenService
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.push.impl.notifications.model.NotifiableEvent
import io.element.android.libraries.pushstore.api.UserPushStoreFactory
import io.element.android.libraries.pushstore.test.userpushstore.FakeUserPushStoreFactory
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.spiralpush.api.SpiralSignOutState
import io.element.android.libraries.spiralrules.push.SpiralMatrixEvent
import io.element.android.libraries.spiralrules.push.SpiralMatrixPushDecision
import io.element.android.services.appnavstate.api.AppNavigationStateService
import io.element.android.services.appnavstate.test.FakeAppNavigationStateService

class FakeSpiralMatrixPushGate(
    private val decideResult: (SessionId, SpiralMatrixEvent, NotifiableEvent?) -> SpiralMatrixPushDecision = { _, _, _ ->
        SpiralMatrixPushDecision.Show(generic = false)
    },
    private val isEndingResult: (SessionId) -> Boolean = { false },
) : SpiralMatrixPushGate {
    override suspend fun decide(sessionId: SessionId, event: SpiralMatrixEvent, notifiable: NotifiableEvent?) = decideResult(sessionId, event, notifiable)

    override suspend fun isEnding(sessionId: SessionId): Boolean = isEndingResult(sessionId)
}

/** The real gate over fakes: by default a signed-in account, not signing out, notifications on, nothing on screen, no PIN. */
fun aSpiralMatrixPushGate(
    sessionStore: SessionStore = InMemorySessionStore(listOf(aSessionData(sessionId = A_SESSION_ID.value))),
    signOutState: SpiralSignOutState = SpiralSignOutState { false },
    userPushStoreFactory: UserPushStoreFactory = FakeUserPushStoreFactory(),
    appNavigationStateService: AppNavigationStateService = FakeAppNavigationStateService(),
    lockScreenService: LockScreenService = FakeLockScreenService(),
) = DefaultSpiralMatrixPushGate(
    sessionStore = sessionStore,
    signOutState = signOutState,
    userPushStoreFactory = userPushStoreFactory,
    appNavigationStateService = appNavigationStateService,
    lockScreenService = lockScreenService,
)
