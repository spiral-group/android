/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.element.android.libraries.architecture.bindings

/** Hang up and Mute on the ongoing call's notification; not exported, reached only by our own immutable intents. */
class SpiralCallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val callId = intent.getStringExtra(EXTRA_CALL_ID) ?: return
        val action = when (intent.action) {
            ACTION_HANG_UP -> OngoingCallAction.HangUp(callId)
            ACTION_TOGGLE_MUTE -> OngoingCallAction.ToggleMute(callId)
            else -> return
        }
        context.bindings<SpiralCallBindings>().callForeground().onAction(action)
    }

    companion object {
        const val ACTION_HANG_UP = "io.element.android.features.spiralcall.HANG_UP"
        const val ACTION_TOGGLE_MUTE = "io.element.android.features.spiralcall.TOGGLE_MUTE"
        const val EXTRA_CALL_ID = "call_id"
    }
}
