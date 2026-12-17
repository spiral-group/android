/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl.closed

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.features.agecheck.api.AgeCheck
import io.element.android.features.agecheck.api.AppClosed
import io.element.android.features.agecheck.api.AppClosedState
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.core.meta.BuildType
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch

@Inject
class AgeClosedPresenter(
    private val appClosed: AppClosed,
    private val ageCheck: AgeCheck,
    private val sessionStore: SessionStore,
    private val buildMeta: BuildMeta,
) : Presenter<AgeClosedState> {
    @Composable
    override fun present(): AgeClosedState {
        val coroutineScope = rememberCoroutineScope()
        val closed by appClosed.state.collectAsState()
        val accounts by produceState<ImmutableList<ClosedAccount>?>(null) {
            sessionStore.sessionsFlow().collect { sessions ->
                value = sessions
                    .map { ClosedAccount(SessionId(it.userId), it.userDisplayName?.takeIf(String::isNotBlank) ?: it.userId) }
                    .toImmutableList()
            }
        }
        var isChecking by remember { mutableStateOf(false) }
        var isAgeUnknown by remember { mutableStateOf(false) }
        var isSourceShown by rememberSaveable { mutableStateOf(false) }
        var areAccountsShown by rememberSaveable { mutableStateOf(false) }

        fun handleEvent(event: AgeClosedEvent) {
            when (event) {
                AgeClosedEvent.CheckAgain -> {
                    if (isChecking) return
                    isChecking = true
                    isAgeUnknown = false
                    coroutineScope.launch {
                        try {
                            // The screen follows the flag: it closes for another reason, or the root opens the app
                            isAgeUnknown = !ageCheck.checkAgain()
                        } finally {
                            isChecking = false
                        }
                    }
                }
                AgeClosedEvent.ClearError -> isAgeUnknown = false
                AgeClosedEvent.ShowSource -> isSourceShown = true
                AgeClosedEvent.HideSource -> isSourceShown = false
                AgeClosedEvent.ShowAccounts -> areAccountsShown = true
                AgeClosedEvent.HideAccounts -> areAccountsShown = false
            }
        }

        return AgeClosedState(
            reason = (closed as? AppClosedState.Closed)?.reason,
            accounts = accounts,
            isChecking = isChecking,
            isAgeUnknown = isAgeUnknown,
            isSourceShown = isSourceShown,
            areAccountsShown = areAccountsShown,
            showDeveloperSettings = buildMeta.buildType != BuildType.RELEASE,
            eventSink = ::handleEvent,
        )
    }
}
