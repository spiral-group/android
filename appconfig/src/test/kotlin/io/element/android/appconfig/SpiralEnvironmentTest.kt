/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appconfig

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Run with `-Dspiral.server=` to check another server than the dev stack.
 */
class SpiralEnvironmentTest {
    @Test
    fun `a build talks to one server only`() {
        val hosts = listOf(SpiralEnvironment.SERVER_NAME, SpiralEnvironment.HOMESERVER_URL, SpiralEnvironment.PLATFORM_URL, SpiralEnvironment.IDENTITY_HOST)
            .map { it.substringAfter("://").substringBefore(":") }
        val expected = when (SpiralEnvironment.server) {
            SpiralEnvironment.Server.PROD -> listOf("spiral.md", "spiral.md", "spiral.md", "id.spiral.md")
            SpiralEnvironment.Server.STAGING -> listOf("staging.spiral.md", "staging.spiral.md", "staging.spiral.md", "id.staging.spiral.md")
            SpiralEnvironment.Server.DEV -> listOf("localhost", "localhost", "localhost", "id.localhost")
        }
        assertThat(hosts).isEqualTo(expected)
    }

    @Test
    fun `only the dev stack is reached without TLS`() {
        val expectedScheme = if (SpiralEnvironment.server == SpiralEnvironment.Server.DEV) "http://" else "https://"
        assertThat(SpiralEnvironment.HOMESERVER_URL).startsWith(expectedScheme)
        assertThat(SpiralEnvironment.PLATFORM_URL).startsWith(expectedScheme)
        assertThat(SpiralEnvironment.BASE_URL).startsWith("https://")
    }

    @Test
    fun `the push gateway is the one of the server, for the dev stack too`() {
        val host = when (SpiralEnvironment.server) {
            SpiralEnvironment.Server.PROD -> "spiral.md"
            SpiralEnvironment.Server.STAGING -> "staging.spiral.md"
            SpiralEnvironment.Server.DEV -> "synapse.localhost"
        }
        assertThat(SpiralEnvironment.PUSH_GATEWAY_URL).isEqualTo("https://$host/_matrix/push/v1/notify")
    }

    @Test
    fun `the catalogue is on the public site`() {
        assertThat(SpiralEnvironment.CATALOG_URL).isEqualTo("${SpiralEnvironment.BASE_URL}/catalog/")
    }

    @Test
    fun `bug reports go nowhere`() {
        assertThat(RageshakeConfig.BUG_REPORT_URL).isEmpty()
        assertThat(RageshakeConfig.BUG_REPORT_APP_NAME).isEmpty()
    }
}
