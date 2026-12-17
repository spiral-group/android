/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.api

import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import kotlinx.coroutines.flow.Flow

/**
 * A room's post moves that encryption refused (`docs/DESIGNS/posts-moves-simplified.md`, the host contract on the SDK's
 * `RawSendError::MaybeSent`, step 3). A refused move is answered `rejected` and never sent again; the room says one line about itself,
 * never about the move, whose one action, «Review», opens Element's own resolve screen. One per room.
 */
interface SpiralPostMovesPaused {
    /**
     * Each move refused for encryption in this room, as it is refused: `InsecureDevices`, `IdentityViolations` or
     * `CrossVerificationRequired`. Replays nothing.
     */
    val refusals: Flow<SpiralRawSendException>

    /**
     * «Review» on the room's line for [refusal]: Element's resolve sheet on [sheet], one user at a time, the way a draft's refused send
     * goes. «Send anyway» sets that user's devices aside (`ignoreDeviceTrust`), for a changed identity it withdraws the verification
     * (`withdrawVerification`). Nothing is sent again: the person taps the move again. A failure when a user couldn't be set aside, or the
     * sheet couldn't be shown or name anyone: the person decided nothing, and is told so with the generic error. «Not now» is no failure.
     */
    suspend fun review(refusal: SpiralRawSendException, sheet: SpiralSendRefusalSheet): Result<Unit>
}
