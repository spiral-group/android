/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl

import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiralpush.api.SpiralNotificationsAllowed

class FakeSpiralNotificationsAllowed(
    var allowed: Boolean = true,
    var direct: Boolean = true,
) : SpiralNotificationsAllowed {
    /** Who was asked: each ask reads the account's push store. */
    val asked = mutableListOf<SessionId>()

    override suspend fun invoke(sessionId: SessionId): Boolean {
        asked += sessionId
        return allowed
    }

    override suspend fun direct(sessionId: SessionId): Boolean = allowed && direct
}
