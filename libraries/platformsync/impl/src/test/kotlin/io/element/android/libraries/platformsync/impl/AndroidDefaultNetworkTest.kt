/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.platformsync.impl

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetwork

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class AndroidDefaultNetworkTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val manager = shadowOf(context.getSystemService(ConnectivityManager::class.java))
    private val wifi: Network = ShadowNetwork.newInstance(1)
    private val mobile: Network = ShadowNetwork.newInstance(2)

    /** Robolectric keeps the callbacks of the default network and of any other in one set, so which of the two is asked is read here. */
    @Test
    fun `it follows the default network alone, and a refusal ends in silence`() = runTest {
        val system = mockk<ConnectivityManager> { every { registerDefaultNetworkCallback(any()) } throws RuntimeException("too many") }
        val refusing = mockk<Context> { every { getSystemService(ConnectivityManager::class.java) } returns system }
        var told = 0
        val reader = launch { AndroidDefaultNetwork(refusing).handles.collect { told++ } }
        runCurrent()
        reader.cancel()
        runCurrent()

        assertThat(told).isEqualTo(0)
        verify(exactly = 1) { system.registerDefaultNetworkCallback(any()) }
        confirmVerified(system)
    }

    @Test
    fun `another network that takes over with no gap is told, and nothing after the last reader`() = runTest {
        val told = mutableListOf<Long>()
        val reader = launch { AndroidDefaultNetwork(context).handles.collect { told += it } }
        runCurrent()
        val callback = manager.networkCallbacks.single()

        callback.onAvailable(wifi)
        runCurrent()
        callback.onAvailable(mobile)
        runCurrent()
        assertThat(told).containsExactly(wifi.networkHandle, mobile.networkHandle).inOrder()

        callback.onLost(mobile)
        runCurrent()
        assertThat(told).containsExactly(wifi.networkHandle, mobile.networkHandle).inOrder()

        reader.cancel()
        runCurrent()
        assertThat(manager.networkCallbacks).isEmpty()
    }
}
