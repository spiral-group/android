/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.api

import io.element.android.libraries.matrix.api.core.SessionId

/** May the phone show this account's notifications (A13 § 5.5, C3, C4). A phone that shows nothing registers nothing. */
interface SpiralNotificationsAllowed {
    /** The account's switch on this phone, and the system's permission. */
    suspend operator fun invoke(sessionId: SessionId): Boolean

    /** That, and one of the channels the platform's own pushes are shown on (approvals, the feed) isn't turned off. */
    suspend fun direct(sessionId: SessionId): Boolean
}
