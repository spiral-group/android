/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralcall.core.MAX_RING_MS
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRingState
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcRing
import kotlinx.coroutines.delay
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What came of a ring's decline. */
enum class DeclineEnd {
    SENT,

    /** Refused for a reason that won't pass: given up, the caller's ring runs out on its own. */
    REFUSED,

    /** Not sent, and no longer worth trying: the ring's window ended, its account signed out, or its room rang again. */
    NO_LONGER_MATTERS,
}

/**
 * A ring's decline, sent directly (the SDK's `spiral_decline_call`) and tried again while it still matters (1.0.5, as iOS
 * `CallKitService.sendDeclineCallEvent`): a [DeclineSend.TRANSIENT] is tried again after 1 s, doubling up to 8 s, only while the ring's
 * own window lasts, its account is signed in, no later ring of its room came, and Rust doesn't say its caller left. Later is by the
 * rings' own server times, the newest per room for the last [RING_RECORDS] rooms, so an older ring still known here is no redial and an
 * equal one isn't later. A ring with no known server time is declined once. Any other failure gives up. A job's decline
 * ([sendParked]) is checked before its first try too. The logs say a failure's kind and how many tries, never who.
 */
@SingleIn(AppScope::class)
@Inject
class CallDeclines(
    private val rooms: CallRooms,
    private val clock: CallClock,
) {
    /** The newest ring's server time per room, the room rung least recently first. */
    private val newestRings = LinkedHashMap<Pair<SessionId, RoomId>, Long>()

    /** A ring of [roomId] reached this process, sent at [timestamp] by the server's clock. */
    fun noteRing(sessionId: SessionId, roomId: RoomId, timestamp: Long) = synchronized(newestRings) {
        val room = sessionId to roomId
        val newest = maxOf(newestRings.remove(room) ?: timestamp, timestamp)
        newestRings[room] = newest
        while (newestRings.size > RING_RECORDS) newestRings.remove(newestRings.keys.first())
    }

    /** A ring of [request]'s room sent after its own came: that ring is the one that counts now (in a group, anyone's). */
    private fun hasLaterRing(request: DeclineRequest): Boolean = synchronized(newestRings) {
        (newestRings[request.sessionId to request.roomId] ?: return false) > request.ringTimestamp
    }

    /** A decline a job goes on with: it may run late (Doze, a used-up quota, a restart), so it is sent only if it still matters. */
    suspend fun sendParked(request: DeclineRequest): DeclineEnd =
        if (stillMatters(request, beforeFirstTry = true)) send(request) else DeclineEnd.NO_LONGER_MATTERS

    /**
     * Sends [request]'s decline at once (the person just declined), and tries again while it still matters. Returns once it went out,
     * was refused, or stopped mattering.
     */
    suspend fun send(request: DeclineRequest): DeclineEnd {
        var backoff = FIRST_BACKOFF
        var tries = 1
        while (true) {
            when (rooms.decline(request.sessionId, request.roomId, request.eventId)) {
                DeclineSend.SENT -> return DeclineEnd.SENT
                DeclineSend.REFUSED -> {
                    Timber.w("The ring's decline was refused, not tried again (try %d)", tries)
                    return DeclineEnd.REFUSED
                }
                DeclineSend.TRANSIENT -> Timber.w("The ring's decline didn't go out (try %d)", tries)
            }
            delay(backoff)
            if (!stillMatters(request)) return DeclineEnd.NO_LONGER_MATTERS
            backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF)
            tries++
        }
    }

    private suspend fun stillMatters(request: DeclineRequest, beforeFirstTry: Boolean = false): Boolean {
        val remaining = request.deadlineElapsedMs - clock.now()
        // Past its end, or further off than any ring lasts: this device restarted since, and its clock began again
        if (remaining <= 0 || remaining > MAX_RING_MS) {
            Timber.i("The ring is over; its decline is not tried again")
            return false
        }
        // A store that can't be read isn't a sign-out
        if (!runCatchingExceptions { rooms.isSignedIn(request.sessionId) }.getOrDefault(true)) {
            Timber.i("The ring's account signed out; its decline is not tried again")
            return false
        }
        // A ring whose push wasn't known any more: declined once, never again. A job makes that one try when the try here was cut
        // at the receiver's budget; with no server time, no ring of its room is known to be later, nor its state to Rust
        if (request.ringTimestamp <= 0) {
            if (beforeFirstTry) return true
            Timber.i("The ring's server time isn't known; its decline is not tried again")
            return false
        }
        if (hasLaterRing(request)) {
            Timber.i("The ring's room rang again; the old ring's decline is not tried again")
            return false
        }
        if (ringState(request) == SpiralRingState.ENDED) {
            Timber.i("The ring's caller left the call; its decline is not tried again")
            return false
        }
        return true
    }

    /** Rust's ring state of [request]'s ring; null when it can't be read, or the caller isn't known: that ends nothing. */
    private suspend fun ringState(request: DeclineRequest): SpiralRingState? {
        val caller = request.callerId ?: return null
        val room = runCatchingExceptions { rooms.open(request.sessionId, request.roomId) }.getOrNull() ?: return null
        return room.use { it.ringState(SpiralRtcRing(caller, request.ringTimestamp, request.eventId)).getOrNull() }
    }

    companion object {
        /** How many rooms' newest rings are kept. */
        const val RING_RECORDS = 8

        val FIRST_BACKOFF: Duration = 1.seconds
        val MAX_BACKOFF: Duration = 8.seconds
    }
}
