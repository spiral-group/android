/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.deeplink.api

import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiralpush.api.SpiralTarget

/** The link a direct notification's tap carries to the app (A13 § 8). Its own host: upstream's reads its second part as a room. */
fun interface SpiralDeepLinkCreator {
    /** [target] `null`: the app opens as it was, in [sessionId]. */
    fun create(sessionId: SessionId, target: SpiralTarget?): String
}
