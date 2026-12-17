/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.publish

import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.spiralpost.api.SpiralRefusalSends
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.features.spiralpost.impl.drafts.refusalRawSend
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.room.BaseRoom

/** [SpiralRefusalSends]: the room's raw `m.room.message` send, asked about on the sheet as a draft's send is. */
@ContributesBinding(SessionScope::class)
class DefaultSpiralRefusalSends : SpiralRefusalSends {
    override fun rawSend(room: BaseRoom, sheet: SpiralSendRefusalSheet) = refusalRawSend(room, sheet)
}
