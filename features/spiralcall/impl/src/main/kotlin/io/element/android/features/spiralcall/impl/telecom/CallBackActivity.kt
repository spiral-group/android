/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.telecom.TelecomManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.lifecycleScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import io.element.android.features.spiralcall.impl.ui.CallStarts
import io.element.android.libraries.architecture.bindings
import kotlinx.coroutines.launch

@ContributesTo(AppScope::class)
interface CallBackActivityBindings {
    fun inject(activity: CallBackActivity)
}

/**
 * A redial from the system's call log (T3, § 3). Exported, as the dialer starts it, for `ACTION_CALL_BACK` alone; any other action is
 * refused before anything is read. It shows nothing of its own: the call's screen opens (after the question, when it would end the call the
 * person is in), or the app with a short message.
 */
class CallBackActivity : ComponentActivity() {
    @Inject lateinit var table: CallBackTable

    @Inject lateinit var rooms: CallBackRooms

    @Inject lateinit var callStarts: CallStarts

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A recreation of this short-lived screen redials nothing twice
        if (savedInstanceState != null) return finish()
        if (intent?.action != TelecomManager.ACTION_CALL_BACK) return finish()
        bindingsOf(this).inject(this)
        val uuid = intent.getStringExtra(TelecomManager.EXTRA_UUID)
        lifecycleScope.launch {
            act(callBackOf(intent.action, uuid, table, rooms))
            finish()
        }
    }

    private fun act(callBack: CallBack) {
        when (callBack) {
            is CallBack.Start -> {
                val target = callBack.target
                startActivity(callStarts.intent(this, target.sessionId, target.roomId, target.media))
            }
            is CallBack.Explain -> {
                packageManager.getLaunchIntentForPackage(packageName)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                Toast.makeText(applicationContext, callBack.message.text, Toast.LENGTH_LONG).show()
            }
            CallBack.Refused -> Unit
        }
    }

    companion object {
        @VisibleForTesting
        internal var bindingsOf: (Context) -> CallBackActivityBindings = { it.bindings() }
    }
}
