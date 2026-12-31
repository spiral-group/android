/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import androidx.compose.runtime.Immutable
import io.element.android.features.login.impl.error.ChangeServerError
import io.element.android.features.login.impl.login.LoginModeState
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.spirallinks.InviteLookup

data class SpiralStartState(
    val applicationName: String,
    /** The word beside the name in a build that isn't production. */
    val environmentName: String?,
    val version: String,
    val showDeveloperSettings: Boolean,
    val invite: StartInvite?,
    /** Why the invitation that was opened can't be used, said in its place; none beside an [invite]. */
    val deadInvite: InviteLookup.Dead?,
    /** Another invitation, opened while one is stored or a page is open: the person chooses whether it replaces what they have. */
    val offeredInvite: StartInvite?,
    val phase: StartPhase,
    /** The button that was tapped. */
    val flow: StartFlow?,
    val loginModeState: LoginModeState,
    /** No account without the store's word where a law applies, and the store gave none: «Try again». */
    val isAgeUnknown: Boolean,
    /** Over a closed app, whose own screen says what is next. */
    val isOver: Boolean,
    val eventSink: (SpiralStartEvent) -> Unit,
) {
    /** Not while a callback that nobody waited for is being answered. */
    val canStart: Boolean
        get() = phase.canStart && loginModeState.loginMode !is AsyncData.Loading

    // The login mode has the address of the page, with the request's state and the invitation
    override fun toString() = "SpiralStartState(phase=$phase)"

    /** «Try again» for the button that was tapped, and not Element's advice to check an address, which nobody types here. */
    val hasNoAnswer: Boolean
        get() = flow != null && loginModeState.loginMode.errorOrNull() == ChangeServerError.InvalidServer

    /** The button that is at work. */
    val startingFlow: StartFlow?
        get() = flow.takeIf { phase == StartPhase.Starting || phase == StartPhase.WebOpen }
}

enum class StartPhase {
    Idle,

    /** Asking for the address of the page. */
    Starting,

    /** The page is in front, in a tab of the browser. */
    WebOpen,

    /** The page isn't in front any more, and gave no answer. One may still come, until the next tap. */
    Returned,

    /** The answer came, and a session is made from it. */
    Exchanging;

    val canStart: Boolean get() = this == Idle || this == Returned
}

/** What the person wants. Never read back from a URL. */
enum class StartFlow {
    Register,
    SignIn,
}

/** Who invites. Not the invitation, whose token takes a seat. */
@Immutable
sealed interface StartInvite {
    /** A campaign, or an invitation that could not be looked up yet. */
    data object Campaign : StartInvite

    data class Person(
        val id: String,
        val name: String,
    ) : StartInvite
}
