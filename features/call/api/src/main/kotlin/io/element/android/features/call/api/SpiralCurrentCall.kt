/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.call.api

import io.element.android.libraries.matrix.api.core.RoomId

/** Whether this device is in the call of [roomId]; a held call is this device's too (W7 § 8.4). */
fun CurrentCall.isIn(roomId: RoomId): Boolean = this is CurrentCall.RoomCall && (this.roomId == roomId || heldRoomId == roomId)
