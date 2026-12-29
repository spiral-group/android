/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.session

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId

/**
 * The one person a ring was refused over, as the SDK named them ([SpiralRtcJoinException.RingRefused]; whom it names is Rust's choice):
 * [insecureDevices] are their unverified devices, or null when their verified identity was reset. Of several in a group the SDK names one,
 * and the next try names the next: one tap never sets aside a person the screen didn't name.
 */
data class RingRefusal(val userId: UserId, val insecureDevices: List<DeviceId>?)

/** Where the person looks at the devices of their own account: the account's page, as Security has it. */
fun interface OwnDevicesPage {
    /** Null when it can't be known now. */
    suspend fun urlOf(sessionId: SessionId): String?
}

@ContributesBinding(AppScope::class)
class MatrixOwnDevicesPage(private val matrixClientProvider: MatrixClientProvider) : OwnDevicesPage {
    override suspend fun urlOf(sessionId: SessionId): String? =
        matrixClientProvider.getOrRestore(sessionId).getOrNull()?.getAccountManagementUrl(null)?.getOrNull()
}

/** Sets a refusal aside, as the person calling decided: the next ring is encrypted for that person again. */
fun interface RingRefusals {
    suspend fun setAside(sessionId: SessionId, roomId: RoomId, refusal: RingRefusal): Result<Unit>
}

@ContributesBinding(AppScope::class)
class MatrixRingRefusals(private val matrixClientProvider: MatrixClientProvider) : RingRefusals {
    override suspend fun setAside(sessionId: SessionId, roomId: RoomId, refusal: RingRefusal): Result<Unit> {
        val client = matrixClientProvider.getOrRestore(sessionId).getOrElse { return Result.failure(it) }
        val room = client.getRoom(roomId) ?: return Result.failure(IllegalStateException("The call's room isn't known"))
        return room.use {
            val devices = refusal.insecureDevices
            if (devices != null) {
                it.spiral.events.ignoreDeviceTrust(mapOf(refusal.userId to devices))
            } else {
                it.spiral.events.withdrawVerification(listOf(refusal.userId))
            }
        }
    }
}
