/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api

import io.element.android.libraries.agents.api.model.AgentEdit
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.matrix.api.MatrixClient

/** [AgentsRepository.editAgent] for work outside a session graph, such as a call. What the Agents tab holds of the agent follows the edit. */
fun interface AgentEditor {
    suspend fun edit(matrixClient: MatrixClient, id: AgentId, edit: AgentEdit): AgentsResult<Unit>
}
