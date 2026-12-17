/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.presence

import io.element.android.libraries.spiralrules.people.SpiralBridgeUsers

/**
 * Whose presence is worth asking for and showing (`SpiralPresencePolicy`): a person's and an agent's; never a bridge's puppet or bot,
 * whose person never opens this app and would read as "a long time ago" for ever.
 */
object PresencePolicy {
    fun hasPresence(userId: String): Boolean = userId.startsWith('@') && ':' in userId && !SpiralBridgeUsers.isBridgeUser(userId)
}
