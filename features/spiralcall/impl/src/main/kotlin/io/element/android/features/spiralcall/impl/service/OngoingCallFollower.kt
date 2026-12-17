/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.service

import android.content.res.Resources
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.impl.session.CallSession
import io.element.android.features.spiralcall.impl.session.CallSessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import io.element.android.libraries.spiral.strings.R as SpiralR

/**
 * Keeps [session]'s call in the foreground service from its start until its teardown is over: the notification follows the
 * session's state, Hang up and Mute act on it, and its end, after the end tone, lets the service go (K1–K3 § 6.5).
 * [CallForeground.start] must have returned true first, from a visible activity.
 */
fun CallForeground.follow(session: CallSession, title: String, resources: Resources, scope: CoroutineScope): Job = scope.launch {
    val actions = launch {
        actions.filter { it.callId == session.id }.collect { action ->
            when (action) {
                is OngoingCallAction.HangUp -> session.hangUp()
                // The wish, as the button shows it, not the engine
                is OngoingCallAction.ToggleMute -> session.setMicrophone(!session.state.value.isMicrophoneWanted)
            }
        }
    }
    val cameraRefused = launch {
        cameraRefused.filter { it == session.id }.collect { session.stopCameraRefusedInBackground() }
    }
    val drawn = launch {
        // A redraw restarts the foreground service: only a change of what it shows is one
        session.state
            .map { state -> OngoingCall(session.id, title, state.statusText(resources), state.connectedAtMs, !state.isMicrophoneWanted, state.isCameraEnabled) }
            .distinctUntilChanged()
            .collect(::update)
    }
    // ENDED comes only once the teardown is over, its end tone played and the audio given back
    session.state.first { it.state == CallState.ENDED }
    actions.cancel()
    cameraRefused.cancel()
    drawn.cancel()
    end(session.id)
}

/** The call's status as the screen says it (W7 § 2), for the notification. */
internal fun CallSessionState.statusText(resources: Resources): String {
    if (state == CallState.ENDED || end != null) return resources.getString(end.endText())
    return when (state) {
        CallState.CONNECTING -> resources.getString(SpiralR.string.screen_native_call_status_connecting)
        CallState.RINGING -> resources.getString(SpiralR.string.screen_native_call_status_ringing)
        CallState.ON_HOLD -> resources.getString(SpiralR.string.screen_native_call_status_on_hold)
        CallState.RECONNECTING -> resources.getString(SpiralR.string.screen_native_call_status_reconnecting)
        CallState.CONNECTED, CallState.ENDED -> {
            val people = derived?.participants.orEmpty().count { !it.isAgent }
            if (people <= 1) {
                resources.getString(SpiralR.string.screen_native_call_status_waiting)
            } else {
                resources.getQuantityString(SpiralR.plurals.screen_native_call_status_people_count, people, people)
            }
        }
    }
}

private fun CallEnd?.endText(): Int = when (this) {
    CallEnd.Declined -> SpiralR.string.screen_native_call_status_declined
    CallEnd.Unanswered -> SpiralR.string.screen_native_call_status_no_answer
    CallEnd.EveryoneLeft -> SpiralR.string.screen_native_call_status_everyone_left
    CallEnd.ConnectionLost -> SpiralR.string.screen_native_call_status_connection_lost
    CallEnd.UserHungUp, CallEnd.RemoteEnded, is CallEnd.Failed, null -> SpiralR.string.screen_native_call_status_ended
}
