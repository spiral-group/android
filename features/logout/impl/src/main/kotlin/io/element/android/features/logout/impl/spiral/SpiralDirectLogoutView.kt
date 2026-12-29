/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.logout.impl.spiral

import androidx.compose.runtime.Composable
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.logout.api.direct.DirectLogoutEvent
import io.element.android.features.logout.api.direct.DirectLogoutState
import io.element.android.features.logout.api.direct.DirectLogoutView
import io.element.android.features.logout.impl.direct.DefaultDirectLogoutView
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.spiral.SignOutUnreachableException

/** The sign-out of the page that confirms the identity: Element's dialogs, and Spiral's question when the server can't be reached. */
@ContributesBinding(SessionScope::class, replaces = [DefaultDirectLogoutView::class])
class SpiralDirectLogoutView : DirectLogoutView {
    private val elements = DefaultDirectLogoutView()

    @Composable
    override fun Render(state: DirectLogoutState) {
        if (state.logoutAction.errorOrNull() is SignOutUnreachableException) {
            SignOutUnreachableDialog(
                onSignOutAnyway = { state.eventSink(DirectLogoutEvent.Logout(ignoreSdkError = true, skipConfirmation = false)) },
                onDismiss = { state.eventSink(DirectLogoutEvent.CloseDialogs) },
            )
        } else {
            elements.Render(state)
        }
    }
}
