/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.service

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import androidx.core.app.NotificationManagerCompat
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.impl.registry.CallSnapshot
import io.element.android.features.spiralcall.impl.session.CallSessionState
import io.element.android.features.spiralcall.impl.session.RingRefusal
import io.element.android.features.spiralcall.impl.ui.CallAlert
import io.element.android.features.spiralcall.impl.ui.CallMembers
import io.element.android.features.spiralcall.impl.ui.EndNotice
import io.element.android.features.spiralcall.impl.ui.MemberProfile
import io.element.android.features.spiralcall.impl.ui.SpiralCallActivity
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** D9 (operator, 2026-12-21): a ring refused in the background is said by a notification that opens the call screen on its end. */
class RefusedCallNotificationTest : RobolectricTest() {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    @Before
    fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun `a refused ring is said with the screen's title and reason line, and its tap opens the screen on that end`() = runTest {
        notification().show(aRefusedCall(insecureDevices = listOf(DeviceId("PHONE"))))

        val shown = shownFor(ROOM)
        // Where Element posts a missed call (Messages): a banner the person in another app sees
        assertThat(shown.channelId).isEqualTo(MESSAGES)
        assertThat(shown.extras.getCharSequence(Notification.EXTRA_TITLE)).isEqualTo("Call failed")
        assertThat(shown.extras.getCharSequence(Notification.EXTRA_TEXT).toString()).startsWith("Mira has a device that isn't verified")
        assertThat(shown.flags and Notification.FLAG_AUTO_CANCEL).isNotEqualTo(0)
        val tap = shadowOf(shown.contentIntent)
        assertThat(tap.isActivity).isTrue()
        assertThat(tap.flags and PendingIntent.FLAG_IMMUTABLE).isNotEqualTo(0)
        assertThat(tap.savedIntent.component?.className).isEqualTo(SpiralCallActivity::class.java.name)
        assertThat(tap.savedIntent.getStringExtra("md.spiral.EXTRA_CALL_ID")).isEqualTo("refused")
        // Opened as the call's own, as the registry's showEnd opens it: the screen says its end
        assertThat(tap.savedIntent.getBooleanExtra(SpiralCallActivity.EXTRA_FOLLOWS_CALL, true)).isFalse()
        // The end whole, for a tap after the process died: what the screen's alert and a fresh call need, nothing else
        assertThat(EndNotice.from(tap.savedIntent, "refused")).isEqualTo(
            EndNotice("refused", ME, ROOM, CallMedia.AUDIO, "Mira", CallAlert.RingRefused(CallAlert.RingRefused.Reason.THEIR_DEVICE, "Mira")),
        )
    }

    @Test
    fun `keys that couldn't be shared say the keys' line`() = runTest {
        notification().show(aCall(end = CallEnd.Failed(CallFailure.RING_KEYS_NOT_SHARED)))
        assertThat(shownFor(ROOM).extras.getCharSequence(Notification.EXTRA_TEXT).toString()).startsWith("Couldn't secure the call")
    }

    @Test
    fun `a group's refusal names the person as the room knows them`() = runTest {
        val members = CallMembers { _, _ -> flowOf(mapOf(PEER to MemberProfile("Mira Testova", null))) }
        notification(members).show(aRefusedCall(insecureDevices = listOf(DeviceId("PHONE")), scope = CallScope.GROUP))
        assertThat(shownFor(ROOM).extras.getCharSequence(Notification.EXTRA_TEXT).toString()).startsWith("Mira Testova has a device that isn't verified")
    }

    @Test
    fun `a hang-up, a ring nobody took or a refusal naming nobody posts nothing`() = runTest {
        val notification = notification()
        notification.show(aCall(end = CallEnd.UserHungUp))
        notification.show(aCall(end = CallEnd.Failed(CallFailure.COULD_NOT_CONNECT)))
        notification.show(aCall(end = CallEnd.Failed(CallFailure.RING_REFUSED)))
        assertThat(manager.allNotifications).isEmpty()
    }

    @Test
    fun `without the permission to notify the call ends silently`() = runTest {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notification().show(aRefusedCall(insecureDevices = null))
        assertThat(manager.allNotifications).isEmpty()
    }

    @Test
    fun `one per room, a second refusal there replacing the first, and another call started there clears it`() = runTest {
        val notification = notification()
        notification.show(aRefusedCall(insecureDevices = null, id = "first"))
        notification.show(aRefusedCall(insecureDevices = null, id = "second"))
        assertThat(manager.allNotifications).hasSize(1)
        assertThat(shadowOf(shownFor(ROOM).contentIntent).savedIntent.getStringExtra("md.spiral.EXTRA_CALL_ID")).isEqualTo("second")

        notification.clear(ME, ROOM)
        assertThat(manager.allNotifications).isEmpty()
    }

    @Test
    fun `signing out clears every notice of that account, also one an earlier process posted, and no other account's`() = runTest {
        notification().show(aRefusedCall(insecureDevices = null))
        notification().show(aRefusedCall(insecureDevices = null, room = OTHER_ROOM))
        notification().show(aRefusedCall(insecureDevices = null).copy(sessionId = OTHER_ME))
        assertThat(manager.allNotifications).hasSize(3)

        // A fresh notifier, as after a process death: it reads what the system shows
        notification().clearAll(ME)
        assertThat(manager.allNotifications).hasSize(1)
        assertThat(manager.getNotification(RefusedCallNotification.tagOf(OTHER_ME, ROOM), RefusedCallNotification.NOTIFICATION_ID)).isNotNull()
    }

    @Test
    fun `a call started in the room while a group's names are read leaves its old end unsaid`() = runTest {
        val names = MutableStateFlow<Map<String, MemberProfile>>(emptyMap())
        val notification = notification(CallMembers { _, _ -> names })
        val shown = async { notification.show(aRefusedCall(insecureDevices = null, scope = CallScope.GROUP)) }
        runCurrent()
        notification.clear(ME, ROOM)
        names.value = mapOf(PEER to MemberProfile("Mira Testova", null))
        shown.await()
        assertThat(manager.allNotifications).isEmpty()
    }

    private fun notification(members: CallMembers = CallMembers { _, _ -> flowOf(emptyMap()) }) =
        RefusedCallNotification(app, NotificationManagerCompat.from(app), members) { MESSAGES }

    private fun shownFor(room: RoomId): Notification =
        requireNotNull(manager.getNotification(RefusedCallNotification.tagOf(ME, room), RefusedCallNotification.NOTIFICATION_ID))

    private fun aRefusedCall(insecureDevices: List<DeviceId>?, scope: CallScope = CallScope.DIRECT, id: String = "refused", room: RoomId = ROOM) =
        aCall(
            end = CallEnd.Failed(CallFailure.RING_REFUSED),
            refusal = RingRefusal(UserId(PEER), insecureDevices),
            scope = scope,
            id = id,
        ).copy(roomId = room)

    private fun aCall(end: CallEnd, refusal: RingRefusal? = null, scope: CallScope = CallScope.DIRECT, id: String = "refused") = CallSnapshot(
        id = id,
        sessionId = ME,
        roomId = ROOM,
        title = "Mira",
        avatarUrl = null,
        media = CallMedia.AUDIO,
        scope = scope,
        isRoomEncrypted = true,
        state = CallSessionState.INITIAL.copy(state = CallState.ENDED, end = end, ringRefusal = refusal),
    )

    private companion object {
        val ME = SessionId("@me:spiral.test")
        val ROOM = RoomId("!dm:spiral.test")
        val OTHER_ROOM = RoomId("!other:spiral.test")
        val OTHER_ME = SessionId("@me:other.test")
        const val PEER = "@mira:spiral.test"
        const val MESSAGES = "MESSAGES"
    }
}
