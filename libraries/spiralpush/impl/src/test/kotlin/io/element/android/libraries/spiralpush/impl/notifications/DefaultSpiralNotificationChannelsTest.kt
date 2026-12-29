/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.google.common.truth.Truth.assertThat
import io.element.android.features.enterprise.test.FakeEnterpriseService
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.preferences.api.store.NotificationSound
import io.element.android.libraries.preferences.test.InMemoryAppPreferencesStore
import io.element.android.libraries.push.impl.notifications.channels.DefaultNotificationChannels
import io.element.android.libraries.push.impl.notifications.channels.NotificationChannels
import io.element.android.libraries.spiralpush.api.SpiralChannels
import io.element.android.services.toolbox.impl.strings.AndroidStringProvider
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.Executors

class DefaultSpiralNotificationChannelsTest : RobolectricTest() {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val system = context.getSystemService(NotificationManager::class.java)

    // A fresh install: no sound picked yet, which upstream's migration makes the bundled tone, the channel's first version
    private val messages = "DEFAULT_NOISY_NOTIFICATION_CHANNEL_ID_V2_v1"
    private val quiet = "DEFAULT_SILENT_NOTIFICATION_CHANNEL_ID_V2"
    private val incoming = "RINGING_CALL_NOTIFICATION_CHANNEL_ID"
    private val callWithoutRing = "CALL_NOTIFICATION_CHANNEL_ID_V3"

    @Test
    fun `the channels of AD35, each as it is fixed for good`() = runTest {
        createChannels()

        assertThat(system.notificationChannels.map { it.id }).containsExactly(
            messages,
            quiet,
            incoming,
            SpiralChannels.CALL_WAITING,
            SpiralChannels.ONGOING_CALL,
            SpiralChannels.APPROVALS,
            SpiralChannels.YOUR_MOVE,
            SpiralChannels.FEED,
        )
        with(channel(messages)) {
            assertThat(importance).isEqualTo(NotificationManager.IMPORTANCE_HIGH)
            assertThat(sound.toString()).endsWith("/${io.element.android.libraries.push.impl.R.raw.message}")
            assertThat(canShowBadge()).isTrue()
        }
        with(channel(quiet)) {
            assertThat(importance).isEqualTo(NotificationManager.IMPORTANCE_LOW)
            assertThat(sound).isNull()
            assertThat(canShowBadge()).isTrue()
        }
        with(channel(incoming)) {
            assertThat(importance).isEqualTo(NotificationManager.IMPORTANCE_MAX)
            assertThat(sound).isEqualTo(Settings.System.DEFAULT_RINGTONE_URI)
            assertThat(group).isEqualTo(SpiralChannels.CALLS_GROUP)
        }
        with(channel(SpiralChannels.CALL_WAITING)) {
            assertThat(importance).isEqualTo(NotificationManager.IMPORTANCE_HIGH)
            assertThat(sound).isNull()
            assertThat(shouldVibrate()).isTrue()
            assertThat(vibrationPattern.toList()).containsExactly(0L, 200L).inOrder()
            assertThat(canShowBadge()).isFalse()
            assertThat(group).isEqualTo(SpiralChannels.CALLS_GROUP)
        }
        with(channel(SpiralChannels.ONGOING_CALL)) {
            // Android hides silent channels on the lock screen, and with them the only Hang up there
            assertThat(importance).isEqualTo(NotificationManager.IMPORTANCE_DEFAULT)
            assertThat(sound).isNull()
            assertThat(shouldVibrate()).isFalse()
            assertThat(canShowBadge()).isFalse()
            assertThat(group).isEqualTo(SpiralChannels.CALLS_GROUP)
        }
        with(channel(SpiralChannels.APPROVALS)) {
            assertThat(importance).isEqualTo(NotificationManager.IMPORTANCE_HIGH)
            assertThat(sound).isEqualTo(Settings.System.DEFAULT_NOTIFICATION_URI)
            assertThat(shouldVibrate()).isTrue()
            assertThat(canShowBadge()).isFalse()
            assertThat(group).isNull()
        }
        with(channel(SpiralChannels.YOUR_MOVE)) {
            assertThat(importance).isEqualTo(NotificationManager.IMPORTANCE_HIGH)
            assertThat(sound).isEqualTo(channel(messages).sound)
            assertThat(shouldVibrate()).isTrue()
            assertThat(canShowBadge()).isTrue()
        }
        with(channel(SpiralChannels.FEED)) {
            assertThat(importance).isEqualTo(NotificationManager.IMPORTANCE_LOW)
            assertThat(sound).isNull()
            assertThat(shouldVibrate()).isFalse()
            assertThat(canShowBadge()).isFalse()
        }
        assertThat(system.notificationChannelGroups.map { it.id to it.name.toString() })
            .containsExactly(SpiralChannels.CALLS_GROUP to "Calls")
    }

    @Test
    fun `no channel for a call that doesn't ring, and the one an earlier build made is deleted`() = runTest {
        system.createNotificationChannel(NotificationChannel(callWithoutRing, "Call", NotificationManager.IMPORTANCE_HIGH))

        createChannels()

        assertThat(system.getNotificationChannel(callWithoutRing)).isNull()
    }

    @Test
    @Config(qualifiers = "uk")
    fun `the names are in the app's language`() = runTest {
        createChannels()

        assertThat(channel(SpiralChannels.APPROVALS).name.toString()).isEqualTo("Схвалення")
        assertThat(channel(SpiralChannels.YOUR_MOVE).name.toString()).isEqualTo("Ваш хід")
        assertThat(channel(SpiralChannels.FEED).name.toString()).isEqualTo("Стрічка")
        assertThat(channel(SpiralChannels.CALL_WAITING).name.toString()).isEqualTo("Другий дзвінок")
        assertThat(channel(SpiralChannels.ONGOING_CALL).name.toString()).isEqualTo("Поточний дзвінок")
        assertThat(system.getNotificationChannelGroup(SpiralChannels.CALLS_GROUP).name.toString()).isEqualTo("Дзвінки")
    }

    @Test
    fun `an update from 1_0_0 leaves one ongoing-call channel in the settings`() = runTest {
        system.createNotificationChannel(NotificationChannel("call_foreground_service_channel", "Ongoing call", NotificationManager.IMPORTANCE_LOW))
        spiralChannels().create()
        assertThat(system.getNotificationChannel("call_foreground_service_channel")).isNull()
        assertThat(system.notificationChannels).hasSize(8)
    }

    @Test
    fun `created twice, one set`() = runTest {
        val channels = spiralChannels()

        channels.create()
        channels.create()
        spiralChannels().create()

        assertThat(system.notificationChannels).hasSize(8)
        assertThat(system.notificationChannelGroups).hasSize(1)
    }

    @Test
    fun `what the person chose stays, the name follows the language`() = runTest {
        createChannels()
        // As the system settings do: the person mutes Approvals and Messages, the app's language changes
        for (id in listOf(SpiralChannels.APPROVALS, messages)) {
            system.createNotificationChannel(
                channel(id).apply {
                    importance = NotificationManager.IMPORTANCE_NONE
                    name = "renamed"
                }
            )
        }

        createChannels()

        assertThat(channel(SpiralChannels.APPROVALS).importance).isEqualTo(NotificationManager.IMPORTANCE_NONE)
        assertThat(channel(SpiralChannels.APPROVALS).name.toString()).isEqualTo("Approvals")
        assertThat(channel(messages).importance).isEqualTo(NotificationManager.IMPORTANCE_NONE)
    }

    @Test
    fun `a failure is logged, and the next call tries again`() = runTest {
        var calls = 0
        val channels = spiralChannels(
            upstream = FakeNotificationChannels(onCreate = { if (calls++ == 0) error("binder died") }),
        )

        channels.create()
        channels.create()
        channels.create()

        assertThat(calls).isEqualTo(2)
    }

    @Test
    fun `two callers at once, the channels are created once`() = runTest {
        var calls = 0
        val channels = spiralChannels(
            upstream = FakeNotificationChannels(
                onCreate = {
                    delay(100)
                    calls++
                }
            ),
        )

        listOf(async { channels.create() }, async { channels.create() }).awaitAll()
        channels.create()

        assertThat(calls).isEqualTo(1)
    }

    @Test
    fun `the work runs on the io dispatcher, never on the caller's thread`() = runTest {
        val io = Executors.newSingleThreadExecutor { Thread(it, "spiral-io") }
        var createdOn: String? = null
        val channels = spiralChannels(
            upstream = FakeNotificationChannels(onCreate = { createdOn = Thread.currentThread().name }),
            io = io.asCoroutineDispatcher(),
        )

        channels.create()

        assertThat(createdOn).isEqualTo("spiral-io")
        io.shutdown()
    }

    // D9: a ring refused in the background is said where Element says a missed call, Messages, which shows a banner
    @Test
    fun `a call notice goes where Element posts a missed call, Messages with its banner`() = runTest {
        createChannels()
        val id = DefaultMissedCallChannel(upstreamChannels()).id()
        assertThat(id).isEqualTo(messages)
        assertThat(channel(id).importance).isEqualTo(NotificationManager.IMPORTANCE_HIGH)
    }

    private fun channel(id: String): NotificationChannel = checkNotNull(system.getNotificationChannel(id)) { "no channel $id" }

    private suspend fun createChannels() = spiralChannels().create()

    private fun upstreamChannels() = DefaultNotificationChannels(
        notificationManager = NotificationManagerCompat.from(context),
        stringProvider = AndroidStringProvider(context.resources),
        context = context,
        enterpriseService = FakeEnterpriseService(getNoisyNotificationChannelIdResult = { null }),
        appPreferencesStore = InMemoryAppPreferencesStore(),
        coroutineDispatchers = CoroutineDispatchers.Default, // AGENT-PLATFORM
    )

    private fun spiralChannels(
        upstream: NotificationChannels = upstreamChannels(),
        io: CoroutineDispatcher = Dispatchers.IO,
    ) = DefaultSpiralNotificationChannels(
        notificationManager = NotificationManagerCompat.from(context),
        notificationChannels = upstream,
        stringProvider = AndroidStringProvider(context.resources),
        context = context,
        dispatchers = CoroutineDispatchers.Default.copy(io = io),
    )

    private class FakeNotificationChannels(private val onCreate: suspend () -> Unit) : NotificationChannels {
        override suspend fun createNotificationChannels() = onCreate()
        override fun getChannelForIncomingCall(ring: Boolean) = error("not read")
        override fun getChannelIdForMessage(sessionId: io.element.android.libraries.matrix.api.core.SessionId, noisy: Boolean) = error("not read")
        override fun getChannelIdForTest() = error("not read")
        override fun recreateNoisyChannel(sound: NotificationSound, version: Int) = error("not recreated")
        override fun recreateRingingCallChannel(sound: NotificationSound, version: Int) = error("not recreated")
        override suspend fun readNoisyChannelSound() = error("not read")
        override suspend fun readRingingCallChannelSound() = error("not read")
    }
}
