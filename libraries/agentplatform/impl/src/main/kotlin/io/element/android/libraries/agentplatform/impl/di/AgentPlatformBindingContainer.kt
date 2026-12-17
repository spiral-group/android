/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl.di

import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformClientFactory
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient

@BindingContainer
@ContributesTo(SessionScope::class)
object AgentPlatformBindingContainer {
    @Provides
    @SingleIn(SessionScope::class)
    fun providesAgentPlatformClient(
        factory: AgentPlatformClientFactory,
        matrixClient: MatrixClient,
    ): AgentPlatformClient = factory.create(matrixClient)
}
