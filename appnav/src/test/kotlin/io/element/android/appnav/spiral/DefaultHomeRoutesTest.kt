/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.SettingsTarget
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** Home's routes asked for outside Home (A16-2): each is delivered once, also when asked before the flow collects. */
class DefaultHomeRoutesTest {
    @Test
    fun `a route asked for while nobody collects waits, and each comes once in order`() = runTest {
        val routes = DefaultHomeRoutes()
        routes.open(HomeRoute.StartChat)
        routes.open(HomeRoute.Settings(SettingsTarget.InviteToSpiral))
        routes.requests.test {
            assertThat(awaitItem()).isEqualTo(HomeRoute.StartChat)
            assertThat(awaitItem()).isEqualTo(HomeRoute.Settings(SettingsTarget.InviteToSpiral))
            expectNoEvents()
        }
    }
}
