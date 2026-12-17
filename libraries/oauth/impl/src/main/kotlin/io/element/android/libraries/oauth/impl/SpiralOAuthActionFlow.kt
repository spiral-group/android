/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.oauth.impl

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.oauth.api.OAuthAction
import io.element.android.libraries.oauth.api.OAuthActionFlow
import io.element.android.libraries.oauth.api.OAuthRequest
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Upstream's, for a callback that a request waits for. Any app can send a callback at any time, and upstream keeps it until a login screen
 * hands it to the SDK, be it after the next sign-out. Here the SDK sees none that answers nothing, and nobody who is signed in hears of it.
 */
@ContributesBinding(AppScope::class, replaces = [DefaultOAuthActionFlow::class])
@SingleIn(AppScope::class)
class SpiralOAuthActionFlow(
    private val request: OAuthRequest,
    private val sessionStore: SessionStore,
    @AppCoroutineScope private val coroutineScope: CoroutineScope,
) : OAuthActionFlow {
    private val mutableStateFlow = MutableStateFlow<OAuthAction?>(null)

    override fun post(oAuthAction: OAuthAction) {
        when {
            request.isWaiting -> mutableStateFlow.value = oAuthAction
            oAuthAction is OAuthAction.Success -> coroutineScope.launch {
                // Nothing is said when the sessions can't be read
                if (runCatchingExceptions { sessionStore.numberOfSessions() }.getOrNull() == 0) request.onStrayCallback()
            }
        }
    }

    override suspend fun collect(collector: FlowCollector<OAuthAction?>) {
        mutableStateFlow.collect(collector)
    }

    override fun reset() {
        mutableStateFlow.value = null
    }
}
