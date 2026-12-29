/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.links.test

import io.element.android.features.links.api.PendingInviteStore
import io.element.android.libraries.spirallinks.InviteLookup
import io.element.android.libraries.spirallinks.PendingInvite
import kotlinx.coroutines.flow.MutableStateFlow

class FakePendingInviteStore(
    override val pending: MutableStateFlow<PendingInvite?> = MutableStateFlow(null),
    var isSignedIn: Boolean = false,
) : PendingInviteStore {
    val openedTokens = mutableListOf<String>()

    override val offered = MutableStateFlow<PendingInvite?>(null)
    override val dead = MutableStateFlow<InviteLookup.Dead?>(null)
    var acceptedOffers = 0
    var declinedOffers = 0

    override suspend fun open(token: String): Boolean {
        if (isSignedIn) return false
        openedTokens += token
        pending.value = PendingInvite.afterLink(pending.value, token)
        return true
    }

    override suspend fun acceptOffer() {
        acceptedOffers++
        offered.value?.let { pending.value = it }
        offered.value = null
    }

    override suspend fun declineOffer() {
        declinedOffers++
        offered.value = null
    }
}
