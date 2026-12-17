/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.tab

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.agents.impl.common.aPreviewAgentCard
import io.element.android.libraries.agents.api.model.AgentLifecycle
import io.element.android.libraries.platformsync.api.SyncLine
import kotlinx.collections.immutable.persistentListOf

internal class AgentsTabStatePreviewParam : PreviewParameterProvider<AgentsTabState> {
    override val values = sequenceOf(
        anAgentsTabState(content = AgentsTabContent.Loading),
        anAgentsTabState(content = AgentsTabContent.Provisioning),
        anAgentsTabState(content = AgentsTabContent.Failure),
        anAgentsTabState(content = AgentsTabContent.Loaded(persistentListOf(AgentsTabRow.AssistantPending)), pendingCount = 2),
        anAgentsTabState(),
        anAgentsTabState(
            content = AgentsTabContent.Loaded(
                persistentListOf(
                    AgentsTabRow.Agent(aPreviewAgentCard()),
                    AgentsTabRow.Agent(
                        aPreviewAgentCard(
                            id = "01933f2a-7c2e-7b44-9a51-3f1e2d4c5b02",
                            displayName = "Scribe",
                            isPaused = true,
                            lifecycle = AgentLifecycle.Active,
                            roomCount = 1,
                            toolCount = 0,
                        )
                    ),
                )
            ),
            pendingCount = 120,
        ),
        anAgentsTabState(
            content = AgentsTabContent.Loaded(persistentListOf(AgentsTabRow.SpaceFailed("space"))),
        ),
        anAgentsTabState(line = SyncLine.Updating),
        anAgentsTabState(line = SyncLine.NoConnection),
    )
}

internal fun anAgentsTabState(
    content: AgentsTabContent = AgentsTabContent.Loaded(persistentListOf(AgentsTabRow.Agent(aPreviewAgentCard()))),
    pendingCount: Int? = null,
    line: SyncLine? = null,
    eventSink: (AgentsTabEvent) -> Unit = {},
) = AgentsTabState(content = content, pendingCount = pendingCount, line = line, eventSink = eventSink)
