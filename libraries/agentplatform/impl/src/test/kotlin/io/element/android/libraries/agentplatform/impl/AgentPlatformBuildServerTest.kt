/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.appconfig.SpiralEnvironment
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import org.junit.Test

/**
 * The dev stack's platform is for a build made for the dev server, whether it is debuggable or not, so that a minified release
 * build of it reaches the platform too. Run with `-Dspiral.server=prod` or `staging` to check the value compiled into such a build.
 */
class AgentPlatformBuildServerTest {
    private val isDevServerBuild = SpiralEnvironment.server == SpiralEnvironment.Server.DEV
    private val devAccount = FakeMatrixClient(sessionId = SessionId("@someone:localhost"))

    @Test
    fun `a build for the dev server, debuggable or not, reaches the dev stack's platform, no other build does`() {
        assertThat(DefaultAgentPlatformAvailability(devAccount).isAvailable()).isEqualTo(isDevServerBuild)
        assertThat(DefaultPlatformSyncAddress(devAccount).platformUrl()).isEqualTo("http://localhost:3000/".takeIf { isDevServerBuild })
    }

    @Test
    fun `the server compiled into this build decides`() {
        assertThat(AgentPlatformEnvironment.of("localhost")).isEqualTo(AgentPlatformEnvironment.LocalDev.takeIf { isDevServerBuild })
    }
}
