/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.service

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.services.appnavstate.api.AppForegroundStateService
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber

/** What the ongoing call's notification says (K1–K3 § 6.4). */
data class OngoingCall(
    val callId: String,
    /** The ring's title: the person for a DM, «Room — Person» for a group. */
    val title: String,
    /** The call's status, said as the screen says it (W7 § 2). */
    val status: String,
    /** `elapsedRealtime` of the first `connected`: the chronometer counts from it; none before. */
    val connectedAtMs: Long? = null,
    val isMuted: Boolean = false,
    val isCameraOn: Boolean = false,
)

/** What the person did on the notification. */
sealed interface OngoingCallAction {
    val callId: String

    data class HangUp(override val callId: String) : OngoingCallAction
    data class ToggleMute(override val callId: String) : OngoingCallAction
}

/**
 * The calls' one foreground service (K1–K3 § 6.5): started from a visible activity before a call joins, kept while any call is
 * active, held or reconnecting, and stopped after the last call's teardown, its end tone played. It shows the call in use.
 * The service itself only draws what this says.
 */
@SingleIn(AppScope::class)
@Inject
class CallForeground(
    @ApplicationContext private val context: Context,
    private val appForegroundStateService: AppForegroundStateService,
) {
    /** How the service is started; a seam, since a test can't make Android refuse it. */
    internal var startService: (Intent) -> Unit = { ContextCompat.startForegroundService(context, it) }

    private val calls = LinkedHashMap<String, OngoingCall>()
    private var activeId: String? = null
    private val mutableShown = MutableStateFlow<OngoingCall?>(null)

    /** The call the notification shows, and its Hang up and Mute act on: the active one (K1–K3 § 6.4), whatever updated last. */
    val shown: StateFlow<OngoingCall?> = mutableShown.asStateFlow()

    /**
     * Android was asked to start the service and hasn't run its `onStartCommand` yet: it owes Android a `startForeground`, so
     * nobody may stop it before; with no call left by then it draws a placeholder and stops itself.
     */
    private var isStartOwed = false

    private val mutableRefused = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** Calls Android refused the service for after [start] returned (`startForeground` failed): nothing may join. */
    val refused: SharedFlow<String> = mutableRefused.asSharedFlow()

    private val mutableCameraRefused = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** Calls whose camera Android refused the service's camera type for (from the background, Android 14+): stop that camera. */
    val cameraRefused: SharedFlow<String> = mutableCameraRefused.asSharedFlow()

    private val mutableActions = MutableSharedFlow<OngoingCallAction>(extraBufferCapacity = 8)
    val actions: SharedFlow<OngoingCallAction> = mutableActions.asSharedFlow()

    private val mutableTaskRemoved = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** The app's task was swiped away while the service ran (`stopWithTask=false`): the registry hangs up (W7 § 10.4). */
    val taskRemoved: SharedFlow<Unit> = mutableTaskRemoved.asSharedFlow()

    /** The running service, to redraw it; null when it isn't running. */
    internal var service: SpiralCallService? = null

    /**
     * From a visible activity, before the session starts: Android lets a microphone service start only then (W7 § 10.2).
     *
     * @return false when Android refused it (`ForegroundServiceStartNotAllowedException`, `SecurityException`): nothing may
     * join, the screen says «Could not connect», and a ring goes on until its time so another device can answer.
     */
    fun start(call: OngoingCall): Boolean = synchronized(this) {
        val first = calls.isEmpty()
        val previous = activeId
        // A call that starts is the active one: the registry holds the other (§ 5.3)
        calls[call.callId] = call
        activeId = call.callId
        mutableShown.value = call
        if (!first && (service != null || isStartOwed)) {
            service?.redraw()
            return true
        }
        val started = runCatchingExceptions { startService(Intent(context, SpiralCallService::class.java)) }
            .onFailure { Timber.w("The call's foreground service was refused: %s", it.javaClass.simpleName) }
            .isSuccess
        if (!started) {
            calls.remove(call.callId)
            activeId = previous
            mutableShown.value = previous?.let(calls::get)
            return false
        }
        isStartOwed = true
        // Before the join: sync goes on in the background while a call is on (SyncOrchestrator)
        if (first) appForegroundStateService.updateIsInCallState(true)
        true
    }

    /** A kept call changed. The active one is drawn again, and the camera's type follows it. */
    fun update(call: OngoingCall) = synchronized(this) {
        if (call.callId !in calls) return@synchronized
        calls[call.callId] = call
        if (call.callId != activeId) return@synchronized
        mutableShown.value = call
        service?.redraw()
    }

    /** A swap made [callId] the active call (the registry, K3-8): the notification shows it. */
    fun activate(callId: String) = synchronized(this) {
        // Already shown (a call that just started is the active one): a redraw restarts the foreground service for nothing
        if (callId == activeId) return@synchronized
        val call = calls[callId] ?: return@synchronized
        activeId = callId
        mutableShown.value = call
        service?.redraw()
    }

    /** After the call's teardown, its end tone played. The last one stops the service, once it has started. */
    fun end(callId: String) = synchronized(this) {
        if (calls.remove(callId) == null) return@synchronized
        // The active call ended: the one left resumes (§ 5.3)
        if (callId == activeId) activeId = calls.keys.lastOrNull()
        mutableShown.value = activeId?.let(calls::get)
        if (calls.isEmpty()) {
            appForegroundStateService.updateIsInCallState(false)
            // A service that hasn't run onStartCommand yet stops itself there, after its startForeground
            if (!isStartOwed) context.stopService(Intent(context, SpiralCallService::class.java))
        } else {
            service?.redraw()
        }
    }

    /**
     * The service's `onStartCommand` runs: it calls `startForeground` now with what this returns, the call to show or none,
     * read under the same lock as the owed start is settled, and may be stopped from here on.
     */
    internal fun onStartCommand(): OngoingCall? = synchronized(this) {
        isStartOwed = false
        mutableShown.value
    }

    internal fun onCameraTypeRefused(callId: String) {
        mutableCameraRefused.tryEmit(callId)
    }

    /** An activity of ours is in front: a refused camera type may be asked for again (W7 § 10.2). */
    internal val isAppVisible: Boolean get() = appForegroundStateService.isInForeground.value

    internal fun onRefused() = synchronized(this) {
        val gone = calls.keys.toList()
        calls.clear()
        activeId = null
        mutableShown.value = null
        gone.forEach { mutableRefused.tryEmit(it) }
        if (gone.isNotEmpty()) appForegroundStateService.updateIsInCallState(false)
    }

    internal fun onTaskRemoved() {
        mutableTaskRemoved.tryEmit(Unit)
    }

    internal fun onAction(action: OngoingCallAction) {
        mutableActions.tryEmit(action)
    }
}
