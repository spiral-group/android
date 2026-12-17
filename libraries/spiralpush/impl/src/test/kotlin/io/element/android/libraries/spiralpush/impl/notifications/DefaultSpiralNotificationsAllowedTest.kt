/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.element.android.features.agecheck.test.FakeAppClosed
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.pushstore.test.userpushstore.FakeUserPushStore
import io.element.android.libraries.pushstore.test.userpushstore.FakeUserPushStoreFactory
import io.element.android.libraries.spiralpush.api.SpiralChannels
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.Shadows.shadowOf

class DefaultSpiralNotificationsAllowedTest : RobolectricTest() {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val manager = NotificationManagerCompat.from(context)
    private val appClosed = FakeAppClosed()
    private val userPushStore = FakeUserPushStore()
    private val allowed = DefaultSpiralNotificationsAllowed(FakeUserPushStoreFactory { userPushStore }, manager, appClosed)

    @Test
    fun `the switch and the system's permission both`() = runTest {
        assertThat(allowed(A_SESSION_ID)).isTrue()
        userPushStore.setNotificationEnabledForDevice(false)
        assertThat(allowed(A_SESSION_ID)).isFalse()
        userPushStore.setNotificationEnabledForDevice(true)
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        assertThat(allowed(A_SESSION_ID)).isFalse()
        assertThat(allowed.direct(A_SESSION_ID)).isFalse()
    }

    @Test
    fun `a closed app is allowed none, so its registrations go, and come back once it opens`() = runTest {
        appClosed.close()
        assertThat(allowed(A_SESSION_ID)).isFalse()
        assertThat(allowed.direct(A_SESSION_ID)).isFalse()
        appClosed.open()
        assertThat(allowed(A_SESSION_ID)).isTrue()
        assertThat(allowed.direct(A_SESSION_ID)).isTrue()
    }

    @Test
    fun `the platform's pushes need one of their channels on`() = runTest {
        // Not made yet: they will be made as the app wants them
        assertThat(allowed.direct(A_SESSION_ID)).isTrue()
        channel(SpiralChannels.APPROVALS, NotificationManagerCompat.IMPORTANCE_NONE)
        channel(SpiralChannels.FEED, NotificationManagerCompat.IMPORTANCE_LOW)
        assertThat(allowed.direct(A_SESSION_ID)).isTrue()
        channel(SpiralChannels.FEED, NotificationManagerCompat.IMPORTANCE_NONE)
        assertThat(allowed.direct(A_SESSION_ID)).isFalse()
        // Messages still can be shown
        assertThat(allowed(A_SESSION_ID)).isTrue()
    }

    private fun channel(id: String, importance: Int) {
        manager.deleteNotificationChannel(id)
        manager.createNotificationChannel(NotificationChannelCompat.Builder(id, importance).setName(id).build())
    }
}
