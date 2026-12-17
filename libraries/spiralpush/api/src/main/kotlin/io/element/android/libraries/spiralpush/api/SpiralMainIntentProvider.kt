/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.api

import android.content.Intent
import io.element.android.libraries.matrix.api.core.SessionId

/** The app's main activity, for what a direct notification is about (A13 § 8). Only `:app` sees the activity. */
fun interface SpiralMainIntentProvider {
    /** Explicit, `ACTION_VIEW`, with the deep link of [target]: no manifest filter is needed, and no web page can send it. */
    fun intent(sessionId: SessionId, target: SpiralTarget?): Intent
}
