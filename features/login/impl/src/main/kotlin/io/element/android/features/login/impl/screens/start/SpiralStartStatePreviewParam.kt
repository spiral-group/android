/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.login.impl.error.ChangeServerError
import io.element.android.features.login.impl.login.LoginModeState
import io.element.android.features.login.impl.login.aLoginModeState
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.spirallinks.InviteLookup

open class SpiralStartStatePreviewParam : PreviewParameterProvider<SpiralStartState> {
    override val values: Sequence<SpiralStartState>
        get() = sequenceOf(
            aSpiralStartState(),
            aSpiralStartState(invite = StartInvite.Campaign),
            aSpiralStartState(invite = aStartInvitePerson()),
            aSpiralStartState(invite = aStartInvitePerson(name = "Wolfeschlegelsteinhausenbergerdorff the Younger")),
            aSpiralStartState(phase = StartPhase.Starting, flow = StartFlow.Register),
            aSpiralStartState(phase = StartPhase.WebOpen, flow = StartFlow.SignIn),
            aSpiralStartState(phase = StartPhase.Exchanging, flow = StartFlow.SignIn),
            aSpiralStartState(loginModeState = aLoginModeState(loginMode = AsyncData.Failure(IllegalStateException("An error")))),
            aSpiralStartState(environmentName = "Staging", showDeveloperSettings = true),
            aSpiralStartState(invite = aStartInvitePerson(), offeredInvite = aStartInvitePerson(name = "Bob")),
            aSpiralStartState(phase = StartPhase.Returned, flow = StartFlow.Register, offeredInvite = StartInvite.Campaign),
            aSpiralStartState(flow = StartFlow.Register, isAgeUnknown = true),
            aSpiralStartState(deadInvite = InviteLookup.Dead.UsedUp),
            aSpiralStartState(deadInvite = InviteLookup.Dead.Unknown),
            aSpiralStartState(
                flow = StartFlow.SignIn,
                loginModeState = aLoginModeState(loginMode = AsyncData.Failure(ChangeServerError.InvalidServer)),
            ),
        )
}

internal fun aStartInvitePerson(
    name: String = "Alice",
) = StartInvite.Person(
    id = "@alice:spiral.md",
    name = name,
)

internal fun aSpiralStartState(
    environmentName: String? = null,
    showDeveloperSettings: Boolean = false,
    invite: StartInvite? = null,
    deadInvite: InviteLookup.Dead? = null,
    offeredInvite: StartInvite? = null,
    phase: StartPhase = StartPhase.Idle,
    flow: StartFlow? = null,
    loginModeState: LoginModeState = aLoginModeState(),
    isAgeUnknown: Boolean = false,
    isOver: Boolean = false,
    eventSink: (SpiralStartEvent) -> Unit = {},
) = SpiralStartState(
    applicationName = "Spiral",
    environmentName = environmentName,
    version = "1.0.0",
    showDeveloperSettings = showDeveloperSettings,
    invite = invite,
    deadInvite = deadInvite,
    offeredInvite = offeredInvite,
    phase = phase,
    flow = flow,
    loginModeState = loginModeState,
    isAgeUnknown = isAgeUnknown,
    isOver = isOver,
    eventSink = eventSink,
)
