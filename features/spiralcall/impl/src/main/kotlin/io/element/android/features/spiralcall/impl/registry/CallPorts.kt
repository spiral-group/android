/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.registry

import android.content.Context
import android.os.PowerManager
import androidx.core.content.getSystemService
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralcall.core.CallRef
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRingState
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcRing
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import java.io.Closeable
import java.util.concurrent.Executors
import kotlin.time.Duration

/** Draws a ring (K1–K3 § 6.4): upstream's incoming-call notification, with our slots. Upstream's module implements it. */
interface RingPresenter {
    /** Posts the ring's notification; suspends while its avatar loads. [waiting]: a call is live here (the quiet channel). */
    suspend fun show(call: CallRef, ring: IncomingRing, waiting: Boolean, remainingMs: Long, deadlineElapsedMs: Long)

    /** Takes ring [id]'s notification down; nothing when another ring has its place by now. */
    fun clear(id: String)

    /** Takes down whatever ring notification is shown: one that outlived its process (§ 6.3 row 5). */
    fun clearAny()
}

/** The room of a ring or a call, open for as long as it is watched. */
interface CallRoom : Closeable {
    /**
     * Whether another device of this account is in the room's call, by device (ANDROID-PLAN K3: «mine» is this device, not the account), the
     * current value first; null when the memberships couldn't be read, which decides nothing.
     */
    val otherDeviceOfMineIn: Flow<Boolean?>

    /** A tick on every update of the room the SDK sends: Rust's ring state may have changed. */
    val updates: Flow<Unit>

    /** Who declines the ring [eventId] sent (MSC4310). */
    suspend fun declines(eventId: EventId): Flow<UserId>

    /** Where [ring] stands, as Rust reads the room's stored state; a failure says nothing about it. */
    suspend fun ringState(ring: SpiralRtcRing): Result<SpiralRingState>
}

/** The rooms, as the registry needs them; a seam, so its rules run without a Matrix client. */
interface CallRooms {
    /** Whether [sessionId] is still signed in here: a ring handed over during its sign-out doesn't ring. */
    suspend fun isSignedIn(sessionId: SessionId): Boolean

    /** Whether the room is a direct chat; null when it can't be found. A ring's title says the person, or «Room — Person». */
    suspend fun isDm(sessionId: SessionId, roomId: RoomId): Boolean?

    /** The room, or null when it can't be found. The caller closes it. */
    suspend fun open(sessionId: SessionId, roomId: RoomId): CallRoom?

    /** Sends `m.rtc.decline` for [eventId] once, directly (the SDK's `spiral_decline_call`). */
    suspend fun decline(sessionId: SessionId, roomId: RoomId, eventId: EventId): DeclineSend
}

/** How one send of a decline went. */
enum class DeclineSend {
    SENT,

    /** Not sent, for a reason that may pass: worth another try while the ring still rings. */
    TRANSIENT,

    /** Not sent, and the same send won't do better: given up. */
    REFUSED,
}

/**
 * A ring's decline: the ring's event, its server time ([ringTimestamp], to tell a later ring of the room), and the end of its own
 * window on `elapsedRealtime` ([deadlineElapsedMs]), past which it isn't tried again.
 */
data class DeclineRequest(
    val sessionId: SessionId,
    val roomId: RoomId,
    val eventId: EventId,
    val ringTimestamp: Long,
    val deadlineElapsedMs: Long,
    /** Who rang, for Rust's ring state; null when the ring's push isn't known any more. */
    val callerId: UserId? = null,
)

/** A decline that couldn't go out in a receiver's time, handed to an expedited job that keeps its ring's window (§ 6.3 row 5). */
fun interface DeclineWork {
    suspend fun enqueue(request: DeclineRequest)
}

/** A partial wake lock for the ring, as upstream's `ActiveCallManager` holds one (§ 6.3 row 1). */
interface RingWakeLock {
    fun acquire(timeout: Duration)

    /** Safe when not held. */
    fun release()
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultRingWakeLock(@ApplicationContext context: Context) : RingWakeLock {
    private val lock = context.getSystemService<PowerManager>()
        ?.takeIf { it.isWakeLockLevelSupported(PowerManager.PARTIAL_WAKE_LOCK) }
        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "${context.packageName}:SpiralRingWakeLock")
        ?.apply { setReferenceCounted(false) }

    override fun acquire(timeout: Duration) {
        lock?.acquire(timeout.inWholeMilliseconds)
    }

    override fun release() {
        if (lock?.isHeld == true) lock.release()
    }
}

/** The calls' one thread (K1–K3 § 4.3): the registry and every session run on it, so their state needs no lock. */
fun interface CallDispatcher {
    fun get(): CoroutineDispatcher
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultCallDispatcher : CallDispatcher {
    private val dispatcher by lazy { Executors.newSingleThreadExecutor { Thread(it, "spiral-calls") }.asCoroutineDispatcher() }

    override fun get(): CoroutineDispatcher = dispatcher
}

/** `elapsedRealtime`: the registry's monotonic clock. */
fun interface CallClock {
    fun now(): Long
}

@ContributesBinding(AppScope::class)
class DefaultCallClock : CallClock {
    override fun now(): Long = android.os.SystemClock.elapsedRealtime()
}
