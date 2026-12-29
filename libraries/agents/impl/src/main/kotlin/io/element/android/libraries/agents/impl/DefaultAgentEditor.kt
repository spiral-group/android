/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.agentplatform.api.AgentPlatformClientFactory
import io.element.android.libraries.agents.api.AgentEditor
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.model.AgentEdit
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.impl.di.AgentsStores
import io.element.android.libraries.matrix.api.MatrixClient

@ContributesBinding(AppScope::class)
class DefaultAgentEditor(
    private val clientFactory: AgentPlatformClientFactory,
    private val stores: AgentsStores,
) : AgentEditor {
    // Without a store no screen of the session was made yet, so nothing is held that could be wrong
    override suspend fun edit(matrixClient: MatrixClient, id: AgentId, edit: AgentEdit): AgentsResult<Unit> =
        clientFactory.create(matrixClient).editAgent(id, edit, store = stores.held(matrixClient))
}
