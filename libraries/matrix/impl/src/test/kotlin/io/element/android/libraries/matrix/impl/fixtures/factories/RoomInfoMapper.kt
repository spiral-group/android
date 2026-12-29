/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.fixtures.factories

import io.element.android.libraries.matrix.impl.room.RoomInfoMapper
import io.element.android.libraries.matrix.impl.spiral.SpiralRoomNames

/** Rust isn't on the JVM: unless [roomNames] tells one, no chat is empty. */
internal fun aRoomInfoMapper(roomNames: SpiralRoomNames = SpiralRoomNames { _, _, _ -> null }) = RoomInfoMapper(roomNames)
