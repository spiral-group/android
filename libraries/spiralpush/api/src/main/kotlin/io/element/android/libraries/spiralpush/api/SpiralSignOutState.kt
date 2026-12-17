/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.api

import io.element.android.libraries.matrix.api.core.SessionId

/** Whether an account has begun to sign out (A13 § 5.6): from then on no push of it is shown, Matrix or direct. */
fun interface SpiralSignOutState {
    fun isSigningOut(sessionId: SessionId): Boolean
}
