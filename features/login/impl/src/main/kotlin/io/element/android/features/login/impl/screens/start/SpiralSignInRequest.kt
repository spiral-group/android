/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.oauth.api.OAuthRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The request of the sign-in page. It lives as long as the SDK's does, in the memory of the process: a screen that is made anew, behind the
 * page or over it, still takes the callback, and a new process doesn't. It ends with the next tap, another invitation or the callback, and
 * not when the page goes: a tab can be minimised, or go on in the browser.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SpiralSignInRequest : OAuthRequest {
    /** [StartPhase.WebOpen] or [StartPhase.Returned] while it waits. */
    var phase: StartPhase = StartPhase.Idle
        private set

    /** The invitation that the page was opened with. Never logged. */
    var inviteToken: String? = null
        private set

    override val isWaiting: Boolean get() = phase != StartPhase.Idle

    /** Asking for the page's address, or making the session from its answer: no callback is awaited, but a sign-in is on. */
    private var isBusy = false

    override val isInProgress: Boolean get() = isBusy || isWaiting

    private val mutableStrayCallback = MutableStateFlow(false)

    /** Whether a callback came that answers nothing, and nobody was told yet. */
    val strayCallback: StateFlow<Boolean> = mutableStrayCallback.asStateFlow()

    fun open(inviteToken: String?) {
        isBusy = false
        phase = StartPhase.WebOpen
        this.inviteToken = inviteToken
    }

    /** The page isn't in front any more. */
    fun onReturned() {
        if (phase == StartPhase.WebOpen) phase = StartPhase.Returned
    }

    /** What answered it was refused. Its own callback may still come. */
    fun keep(inviteToken: String?) {
        phase = StartPhase.Returned
        this.inviteToken = inviteToken
    }

    fun end() {
        isBusy = false
        phase = StartPhase.Idle
        inviteToken = null
    }

    /** The tap asks for the page's address, or the callback is being exchanged for a session. */
    fun busy() {
        end()
        isBusy = true
    }

    override fun onStrayCallback() {
        mutableStrayCallback.value = true
    }

    fun clearStrayCallback() {
        mutableStrayCallback.value = false
    }
}
