/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.registration

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiralpush.api.SpiralSignOutState

/** The registry's own record of a sign-out under way: the one the direct pushes read too. */
@ContributesBinding(AppScope::class)
class DefaultSpiralSignOutState(
    private val devices: SpiralPushDevices,
) : SpiralSignOutState {
    override fun isSigningOut(sessionId: SessionId): Boolean = devices.isSigningOut(sessionId)
}
