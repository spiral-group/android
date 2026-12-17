/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.test

import io.element.android.features.ftue.api.invitewelcome.InviteWelcomeOffers
import io.element.android.features.ftue.api.invitewelcome.Inviter
import kotlinx.coroutines.flow.MutableStateFlow

class FakeInviteWelcomeOffers : InviteWelcomeOffers {
    override val offer = MutableStateFlow<Inviter?>(null)
    var shownCount = 0
        private set

    override fun onShown() {
        shownCount++
    }

    override fun onClosed() {
        offer.value = null
    }
}
