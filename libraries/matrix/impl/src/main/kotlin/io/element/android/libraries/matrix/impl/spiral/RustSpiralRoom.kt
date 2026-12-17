/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral

import io.element.android.libraries.core.extensions.mapFailure
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.spiral.SpiralMemberHint
import io.element.android.libraries.matrix.api.spiral.SpiralRoom
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcSession
import io.element.android.libraries.matrix.impl.exception.mapClientException
import io.element.android.libraries.matrix.impl.spiral.events.RustSpiralRoomEvents
import io.element.android.libraries.matrix.impl.spiral.rtc.RustSpiralRtcSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.Room

class RustSpiralRoom(
    internal val room: Room,
    private val dispatcher: CoroutineDispatcher,
) : SpiralRoom {
    override val events = RustSpiralRoomEvents(room, dispatcher)

    override suspend fun createRtcSession(): Result<SpiralRtcSession> {
        var session: SpiralRtcSession? = null
        return try {
            withContext(dispatcher) {
                runCatchingExceptions {
                    RustSpiralRtcSession(room.matrixRtcSession(), dispatcher).also { session = it }
                }.mapFailure { it.mapClientException() }
            }
        } catch (e: CancellationException) {
            // Created, but the caller will never have it
            session?.close()
            throw e
        }
    }

    override suspend fun memberHint(): Result<SpiralMemberHint> = withContext(dispatcher) {
        runCatchingExceptions {
            val info = room.roomInfo()
            SpiralMemberHint(serviceMembers = info.serviceMembers, activeServiceMembersCount = info.activeServiceMembersCount.toLong())
        }.mapFailure { it.mapClientException() }
    }
}
