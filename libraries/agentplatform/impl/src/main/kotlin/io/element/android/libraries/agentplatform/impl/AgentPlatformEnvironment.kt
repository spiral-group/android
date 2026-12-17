/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl

import io.element.android.appconfig.SpiralEnvironment

/**
 * Where the platform API of an account is, by the account's server name.
 *
 * iOS reads the build's environment; here the account decides, so that an account's token only ever goes to its own server's platform,
 * whichever build it was signed in with. A server that is none of these has no platform. The dev stack's is only for a build made for the
 * dev server ([SpiralEnvironment.server], fixed when the app is built), debuggable or not: a minified release build of it reaches the
 * platform as a debug build does, and a build for production or staging never does.
 */
internal enum class AgentPlatformEnvironment(
    private val serverName: String,
    val platformUrl: String,
) {
    Production(serverName = "spiral.md", platformUrl = "https://spiral.md/"),
    Staging(serverName = "staging.spiral.md", platformUrl = "https://staging.spiral.md/"),

    /**
     * The dev stack's orchestrator itself, on loopback through `adb reverse` (A9 § 4.1–4.2): an app on Android resolves no name under
     * `localhost`, so Caddy's `synapse.localhost` is out of reach. Caddy passes `/api/v1/` through unchanged, so the paths are the same.
     */
    LocalDev(serverName = "localhost", platformUrl = "http://localhost:3000/");

    companion object {
        /** The platform of an account of [serverName], in this build. */
        fun of(serverName: String?): AgentPlatformEnvironment? = of(serverName, buildServer = SpiralEnvironment.server)

        fun of(serverName: String?, buildServer: SpiralEnvironment.Server): AgentPlatformEnvironment? =
            entries.firstOrNull { it.serverName == serverName && (it != LocalDev || buildServer == SpiralEnvironment.Server.DEV) }
    }
}
