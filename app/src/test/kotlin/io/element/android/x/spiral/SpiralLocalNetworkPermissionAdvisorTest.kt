/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import com.google.common.truth.Truth.assertWithMessage
import io.element.android.appconfig.SpiralEnvironment
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The start screen draws no dialog for this permission: there is nothing that could ask for it. */
class SpiralLocalNetworkPermissionAdvisorTest {
    @Test
    fun `no server asks for the local network, not even one on it`() = runTest {
        listOf(
            SpiralEnvironment.HOMESERVER_URL,
            "http://localhost:8008",
            "http://192.168.1.2:8008",
            "http://10.0.2.2:8008",
            "https://server.local",
        ).forEach { url ->
            assertWithMessage(url).that(SpiralLocalNetworkPermissionAdvisor().shouldRequestPermissionFor(url)).isFalse()
        }
    }
}
