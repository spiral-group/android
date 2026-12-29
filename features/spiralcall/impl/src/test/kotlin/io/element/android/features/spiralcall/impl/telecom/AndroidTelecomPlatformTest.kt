/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import android.content.pm.PackageManager
import android.os.Build
import android.telecom.DisconnectCause
import android.telecom.VideoProfile
import androidx.core.telecom.CallAttributesCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.TelecomEnd
import io.element.android.features.spiralcall.impl.telecom.AndroidTelecomPlatform.Companion.ADDRESS
import io.element.android.features.spiralcall.impl.telecom.AndroidTelecomPlatform.Companion.answerCallType
import io.element.android.features.spiralcall.impl.telecom.AndroidTelecomPlatform.Companion.attributesOf
import io.element.android.features.spiralcall.impl.telecom.AndroidTelecomPlatform.Companion.disconnectCauseOf
import io.element.android.features.spiralcall.impl.telecom.AndroidTelecomPlatform.Companion.isDecline
import io.element.android.features.spiralcall.impl.telecom.AndroidTelecomPlatform.Companion.isSupported
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The T0 record's crashes (row 5): the values Telecom takes, and every call left out of the call log until T3. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class AndroidTelecomPlatformTest {
    @Test
    fun `answer takes Core-Telecom's call types, never a VideoProfile state`() {
        assertThat(answerCallType(isVideo = false)).isEqualTo(1)
        assertThat(answerCallType(isVideo = true)).isEqualTo(2)
        assertThat(answerCallType(isVideo = false)).isNotEqualTo(VideoProfile.STATE_AUDIO_ONLY)
        assertThat(answerCallType(isVideo = true)).isNotEqualTo(VideoProfile.STATE_BIDIRECTIONAL)
    }

    @Test
    fun `disconnect is given only the four codes Telecom takes, never ANSWERED_ELSEWHERE`() {
        val codes = TelecomEnd.entries.associateWith { disconnectCauseOf(it).code }
        assertThat(codes).isEqualTo(
            mapOf(
                TelecomEnd.LOCAL to DisconnectCause.LOCAL,
                TelecomEnd.REMOTE to DisconnectCause.REMOTE,
                TelecomEnd.MISSED to DisconnectCause.MISSED,
                TelecomEnd.REJECTED to DisconnectCause.REJECTED,
            )
        )
        assertThat(codes.values).doesNotContain(DisconnectCause.ANSWERED_ELSEWHERE)
    }

    @Test
    fun `a call with a row is in the call log under the row's address and name`() {
        val matched = TelecomLogEntry("tel:+380501234567", "Olena K.", "content://com.android.contacts/contacts/lookup/0r1", isGroupCall = false)
        val dm = attributesOf(TelecomCallAttributes("Olena", isIncoming = true, isVideo = false, log = matched))
        assertThat(dm.isLogExcluded).isFalse()
        assertThat(dm.address.toString()).isEqualTo("tel:+380501234567")
        assertThat(dm.displayName.toString()).isEqualTo("Olena K.")

        val group = attributesOf(
            TelecomCallAttributes(
                "Family",
                isIncoming = false,
                isVideo = true,
                log = TelecomLogEntry(CallLogRule.NO_NUMBER, "Family", null, isGroupCall = true)
            )
        )
        assertThat(group.isLogExcluded).isFalse()
        assertThat(group.address).isEqualTo(ADDRESS)
        assertThat(group.callType).isEqualTo(CallAttributesCompat.CALL_TYPE_VIDEO_CALL)
    }

    @Test
    fun `a call without a row is out of the call log, can be held, and its address names nothing`() {
        val incoming = attributesOf(TelecomCallAttributes("Mira", isIncoming = true, isVideo = true))
        assertThat(incoming.isLogExcluded).isTrue()
        assertThat(incoming.direction).isEqualTo(CallAttributesCompat.DIRECTION_INCOMING)
        assertThat(incoming.callType).isEqualTo(CallAttributesCompat.CALL_TYPE_VIDEO_CALL)
        assertThat(incoming.callCapabilities and CallAttributesCompat.SUPPORTS_SET_INACTIVE).isNotEqualTo(0)
        assertThat(incoming.displayName.toString()).isEqualTo("Mira")

        val outgoing = attributesOf(TelecomCallAttributes("Room — Mira", isIncoming = false, isVideo = false))
        assertThat(outgoing.isLogExcluded).isTrue()
        assertThat(outgoing.direction).isEqualTo(CallAttributesCompat.DIRECTION_OUTGOING)
        assertThat(outgoing.callType).isEqualTo(CallAttributesCompat.CALL_TYPE_AUDIO_CALL)
        // No digits: a dialer would show them as a number (T0 row 9)
        assertThat(ADDRESS.toString().any { it.isDigit() }).isFalse()
        assertThat(outgoing.address).isEqualTo(ADDRESS)
    }

    @Test
    fun `Telecom has our calls from API 34 only, on a phone with Telecom`() {
        assertThat(isSupported(Build.VERSION_CODES.TIRAMISU) { true }).isFalse()
        assertThat(isSupported(Build.VERSION_CODES.O) { true }).isFalse()
        assertThat(isSupported(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) { true }).isTrue()
        assertThat(isSupported(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) { false }).isFalse()
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.TIRAMISU])
    fun `on API 33 a phone with Telecom isn't registered, every call takes the app's own path`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_TELECOM, true)
        assertThat(AndroidTelecomPlatform(context).register()).isFalse()
    }

    @Test
    fun `only a person's REJECTED is a decline, Telecom's own LOCAL end of a ring is not`() {
        assertThat(isDecline(DisconnectCause(DisconnectCause.REJECTED))).isTrue()
        assertThat(isDecline(DisconnectCause(DisconnectCause.LOCAL))).isFalse()
        assertThat(isDecline(DisconnectCause(DisconnectCause.MISSED))).isFalse()
        assertThat(isDecline(DisconnectCause(DisconnectCause.REMOTE))).isFalse()
    }
}
