/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.call.impl.spiral

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.api.CallData
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.impl.registry.CallSnapshot
import io.element.android.features.spiralcall.impl.session.CallSessionState
import io.element.android.features.spiralcall.impl.ui.CallStarts
import io.element.android.features.spiralcall.impl.ui.EndCurrentCallActivity
import io.element.android.features.spiralcall.impl.ui.SpiralCallActivity
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** Where every call button of the app meets (the history, Contacts, a chat, a profile, the contact card, «Join»). */
class SpiralElementCallEntryPointTest : RobolectricTest() {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val registry = FakeCallRegistry()
    private val entryPoint = SpiralElementCallEntryPoint(app, registry, CallStarts(registry))
    private val call = CallData(SessionId("@me:server"), RoomId("!olena:server"), isAudioCall = false)

    @Test
    fun `with no call on, the call's screen opens before startCall returns, and nothing else does`() {
        entryPoint.startCall(call)
        // Nothing on the main thread ran since: no look-up came between
        val started = shadowOf(app).nextStartedActivity
        assertThat(started.component?.className).isEqualTo(SpiralCallActivity::class.java.name)
        assertThat(started.getStringExtra("md.spiral.EXTRA_MEDIA")).isEqualTo("VIDEO")
        assertThat(shadowOf(app).nextStartedActivity).isNull()
    }

    @Test
    fun `a start in the room of a call that is on goes back to it by its id, and one over is a start again`() {
        fun put(state: CallSessionState) {
            registry.calls.value =
                mapOf("on" to CallSnapshot("on", call.sessionId, call.roomId, "Olena", null, CallMedia.VIDEO, CallScope.DIRECT, true, state))
        }
        put(CallSessionState.INITIAL.copy(state = CallState.RECONNECTING))
        entryPoint.startCall(call)
        val back = shadowOf(app).nextStartedActivity
        assertThat(back.getStringExtra("md.spiral.EXTRA_CALL_ID")).isEqualTo("on")
        assertThat(back.hasExtra("md.spiral.EXTRA_ROOM_ID")).isFalse()

        put(CallSessionState.INITIAL.copy(state = CallState.ENDED, end = CallEnd.UserHungUp))
        entryPoint.startCall(call)
        assertThat(shadowOf(app).nextStartedActivity.getStringExtra("md.spiral.EXTRA_ROOM_ID")).isEqualTo("!olena:server")
    }

    @Test
    fun `a start that would end the call the person is in asks first`() {
        registry.endedByStart.value = listOf("team")
        entryPoint.startCall(call)
        val started = shadowOf(app).nextStartedActivity
        assertThat(started.component?.className).isEqualTo(EndCurrentCallActivity::class.java.name)
        assertThat(started.getStringExtra("md.spiral.EXTRA_SESSION_ID")).isEqualTo("@me:server")
        assertThat(started.getStringExtra("md.spiral.EXTRA_ROOM_ID")).isEqualTo("!olena:server")
        assertThat(started.getStringExtra("md.spiral.EXTRA_MEDIA")).isEqualTo("VIDEO")
        assertThat(shadowOf(app).nextStartedActivity).isNull()
    }
}
