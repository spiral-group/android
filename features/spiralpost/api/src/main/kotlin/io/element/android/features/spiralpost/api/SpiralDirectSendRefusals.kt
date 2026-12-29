/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.api

import io.element.android.libraries.matrix.api.room.BaseRoom

/**
 * A direct send (a poll's vote or end, 1.0.5) through the room's resolve sheet, as a raw send goes (iOS `SpiralDirectSendResolution`):
 * a refusal for a verified user's devices or identity is asked on the sheet one user at a time, and sent again on «send anyway» or «try
 * again».
 */
fun interface SpiralDirectSendRefusals {
    /**
     * [attempt] into [room]. «Not now» fails with a [SpiralSendNotNowException], nothing sent. Any other failure, a refusal the sheet
     * couldn't ask about, or one asked about too often, is [attempt]'s own last failure.
     */
    suspend fun send(room: BaseRoom, sheet: SpiralSendRefusalSheet, attempt: suspend () -> Result<Unit>): Result<Unit>
}
