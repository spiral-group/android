/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package config

import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test

class SpiralServerTest {
    private val property = "spiral.server"
    private val before = System.getProperty(property)

    @After
    fun tearDown() {
        if (before == null) System.clearProperty(property) else System.setProperty(property, before)
    }

    @Test
    fun `the dev stack is the default, production is asked for by name`() {
        System.clearProperty(property)
        assertThat(SpiralServer.current).isEqualTo(SpiralServer.DEV)
        System.setProperty(property, "prod")
        assertThat(SpiralServer.current).isEqualTo(SpiralServer.PROD)
        System.setProperty(property, "staging")
        assertThat(SpiralServer.current).isEqualTo(SpiralServer.STAGING)
        System.setProperty(property, "production")
        assertThrows(IllegalArgumentException::class.java) { SpiralServer.current }
    }

    @Test
    fun `every server has its own application id, redirect scheme, homeserver and push gateway`() {
        listOf<(SpiralServer) -> String>(
            { it.applicationId },
            { it.oAuthRedirectScheme },
            { it.homeserverUrl },
            { it.platformUrl },
            { it.pushGatewayUrl },
        ).forEach { value ->
            assertThat(SpiralServer.entries.map(value).toSet()).hasSize(SpiralServer.entries.size)
        }
    }

    @Test
    fun `production and staging have their own app in Spiral's Firebase project, the dev stack has none`() {
        val apps = listOf(SpiralServer.PROD, SpiralServer.STAGING).map { it.firebaseAppId }
        apps.forEach { assertThat(it).matches("1:${SpiralFirebase.SENDER_ID}:android:[0-9a-f]{22}") }
        assertThat(apps.toSet()).hasSize(2)
        // Blank, so the build behaves as a phone without the Play services (A13 § 5.1).
        assertThat(SpiralServer.DEV.firebaseAppId).isNull()
    }

    @Test
    fun `no build carries Element's Firebase project`() {
        assertThat(SpiralFirebase.PROJECT_ID).isEqualTo("spiral-md")
        assertThat(SpiralFirebase.SENDER_ID).isEqualTo("962863069313")
        // A boolean, so that a failure doesn't print the key into the test report.
        assertThat(Regex("AIza[0-9A-Za-z_-]{35}").matches(SpiralFirebase.API_KEY)).isTrue()
        val values = SpiralServer.entries.mapNotNull { it.firebaseAppId } + listOf(SpiralFirebase.PROJECT_ID, SpiralFirebase.SENDER_ID)
        values.forEach {
            assertThat(it).doesNotContain("912726360885")
            assertThat(it).doesNotContain("vector-alpha")
        }
    }
}
