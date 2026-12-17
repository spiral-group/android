/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

@Config(sdk = [34])
class MeteredNetworkTest : RobolectricTest() {
    @Test
    fun `the viewer follows the default network while it is open`() = runAndroidComposeUiTest {
        val connectivity = ApplicationProvider.getApplicationContext<Context>().getSystemService(ConnectivityManager::class.java)
        val shadow = shadowOf(connectivity)
        var metered: Boolean? = null
        var open by mutableStateOf(true)
        setSafeContent {
            if (open) metered = rememberMeteredNetwork().value
        }
        waitForIdle()
        assertThat(shadow.networkCallbacks).hasSize(1)
        val callback = shadow.networkCallbacks.single()
        val wifi = ShadowNetwork.newInstance(1)
        val other = ShadowNetwork.newInstance(2)
        val unmetered = ShadowNetworkCapabilities.newInstance().also {
            shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }
        runOnUiThread { callback.onCapabilitiesChanged(wifi, unmetered) }
        waitForIdle()
        assertThat(metered).isFalse()
        // Another network going away changes nothing; the default one does
        runOnUiThread { callback.onLost(other) }
        waitForIdle()
        assertThat(metered).isFalse()
        runOnUiThread { callback.onLost(wifi) }
        waitForIdle()
        assertThat(metered).isTrue()

        open = false
        waitForIdle()
        assertThat(shadow.networkCallbacks).isEmpty()
    }
}
