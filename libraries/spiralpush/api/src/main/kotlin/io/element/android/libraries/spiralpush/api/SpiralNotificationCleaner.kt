/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.api

import io.element.android.libraries.matrix.api.core.SessionId

/** Takes the platform's direct notifications off the shade (W1 § 6, A13 § 7.6). */
interface SpiralNotificationCleaner {
    /** What [target] is about was opened, decided here, or closed elsewhere. */
    fun clear(sessionId: SessionId, target: SpiralTarget)

    /** Every one of the account's: it signed out, or was deleted. */
    fun clearAll(sessionId: SessionId)
}
