/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telecom.TelecomManager
import androidx.annotation.VisibleForTesting
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.di.annotations.AppCoroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@ContributesTo(AppScope::class)
interface CallLogPreferenceBindings {
    fun callLogPreference(): CallLogPreference
}

/**
 * The person turned Spiral's rows in the system's call log off (Android 17's «Integrated call logs», `ACTION_VOIP_CALL_LOG_PREFERENCE`):
 * the system purged the rows, and the redials we kept for them go too (T3, § 3; Q6 (a): we never read the log to prune them).
 */
class CallLogPreferenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelecomManager.ACTION_VOIP_CALL_LOG_PREFERENCE) return
        if (intent.getBooleanExtra(TelecomManager.EXTRA_VOIP_CALL_LOG_PREFERENCE_STATUS, true)) return
        val pending: PendingResult? = goAsync()
        bindingsOf(context).callLogPreference().turnedOff { pending?.finish() }
    }

    companion object {
        @VisibleForTesting
        internal var bindingsOf: (Context) -> CallLogPreferenceBindings = { it.bindings() }
    }
}

@SingleIn(AppScope::class)
@Inject
class CallLogPreference(
    @AppCoroutineScope private val appScope: CoroutineScope,
    private val table: CallBackTable,
) {
    /** Empties the kept redials, then [done]. */
    fun turnedOff(done: () -> Unit) {
        appScope.launch {
            try {
                table.clear()
            } finally {
                done()
            }
        }
    }
}
