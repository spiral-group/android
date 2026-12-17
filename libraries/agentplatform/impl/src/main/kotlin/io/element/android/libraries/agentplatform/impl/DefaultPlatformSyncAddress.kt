/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl

import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.platformsync.api.PlatformSyncAddress

/** The platform sync's address is the REST client's: the account's server name decides ([AgentPlatformEnvironment]). */
@ContributesBinding(SessionScope::class)
class DefaultPlatformSyncAddress(
    private val matrixClient: MatrixClient,
) : PlatformSyncAddress {
    override fun platformUrl(): String? = AgentPlatformEnvironment.of(serverName = matrixClient.sessionId.domainName)?.platformUrl
}
