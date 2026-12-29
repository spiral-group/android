/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.telecom.TelecomManager
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** T3 (§ 3): the person turned Spiral's rows in the call log off, and only then do the kept redials go. */
@RunWith(RobolectricTestRunner::class)
class CallLogPreferenceReceiverTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val uuid = "1775075f-0b6c-4c84-9e33-0f2c7f1f6a10"
    private val table = FakeCallBackTable().apply {
        calls[uuid] = CallBackTarget(SessionId("@me:spiral.md"), RoomId("!dm:spiral.md"), CallMedia.AUDIO)
    }

    @After
    fun tearDown() {
        CallLogPreferenceReceiver.bindingsOf = { error("not set") }
    }

    private fun TestScope.receive(intent: Intent) {
        CallLogPreferenceReceiver.bindingsOf = {
            object : CallLogPreferenceBindings {
                override fun callLogPreference() = CallLogPreference(backgroundScope, table)
            }
        }
        CallLogPreferenceReceiver().onReceive(app, intent)
        runCurrent()
    }

    private fun preference(status: Boolean?) = Intent(TelecomManager.ACTION_VOIP_CALL_LOG_PREFERENCE).apply {
        status?.let { putExtra(TelecomManager.EXTRA_VOIP_CALL_LOG_PREFERENCE_STATUS, it) }
    }

    @Test
    fun `another action empties nothing`() = runTest {
        receive(Intent(Intent.ACTION_BOOT_COMPLETED).putExtra(TelecomManager.EXTRA_VOIP_CALL_LOG_PREFERENCE_STATUS, false))
        assertThat(table.calls).containsKey(uuid)
    }

    @Test
    fun `the integration turned on, or a status not said, empties nothing`() = runTest {
        receive(preference(status = true))
        receive(preference(status = null))
        assertThat(table.calls).containsKey(uuid)
    }

    @Test
    fun `the integration turned off empties the kept redials`() = runTest {
        receive(preference(status = false))
        assertThat(table.calls).isEmpty()
    }

    @Test
    fun `only the system can send it, so no app can empty every redial`() {
        val info = app.packageManager.getReceiverInfo(ComponentName(app, CallLogPreferenceReceiver::class.java), 0)
        assertThat(info.exported).isTrue()
        assertThat(info.permission).isEqualTo(CallBackActivityTest.SYSTEM_ONLY)
    }
}
