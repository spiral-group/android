/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.appconfig.SpiralEnvironment.Server
import org.junit.Test

class AgentPlatformEnvironmentTest {
    @Test
    fun `the platform of an account is its own server's, whichever build it signed in with`() {
        Server.entries.forEach { build ->
            assertThat(url("spiral.md", build)).isEqualTo("https://spiral.md/")
            assertThat(url("staging.spiral.md", build)).isEqualTo("https://staging.spiral.md/")
        }
    }

    @Test
    fun `any other server has none`() {
        Server.entries.forEach { build ->
            listOf("matrix.org", "evil.spiral.md", "spiral.md.evil.org", "", null).forEach { assertThat(url(it, build)).isNull() }
        }
    }

    @Test
    fun `the dev stack is for builds made for the dev server only`() {
        // On loopback: no app on Android resolves a name under localhost (A9 § 4.1)
        assertThat(url("localhost", Server.DEV)).isEqualTo("http://localhost:3000/")
        // The store build, and staging's
        assertThat(url("localhost", Server.PROD)).isNull()
        assertThat(url("localhost", Server.STAGING)).isNull()
    }

    private fun url(serverName: String?, build: Server) = AgentPlatformEnvironment.of(serverName, build)?.platformUrl
}
