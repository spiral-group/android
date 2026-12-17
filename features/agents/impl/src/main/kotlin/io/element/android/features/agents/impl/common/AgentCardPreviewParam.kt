/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.common

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.AgentLifecycle
import io.element.android.libraries.matrix.api.core.UserId

internal class AgentCardPreviewParam : PreviewParameterProvider<AgentCard> {
    override val values = sequenceOf(
        aPreviewAgentCard(),
        aPreviewAgentCard(isPaused = true, roomCount = 1, toolCount = 0),
        aPreviewAgentCard(
            displayName = "An assistant with a name long enough to take two lines of the row and more",
            kind = AgentKind.Other,
            lifecycle = AgentLifecycle.Suspended,
        ),
    )
}

/** The previews' agent; the tests' are `anAgentCard()` of `libraries/agents/test`. */
internal fun aPreviewAgentCard(
    id: String = "01933f2a-7c2e-7b44-9a51-3f1e2d4c5b01",
    displayName: String = "Olena · assistant",
    kind: AgentKind = AgentKind.PersonalAssistant,
    lifecycle: AgentLifecycle = AgentLifecycle.Active,
    isPaused: Boolean = false,
    roomCount: Int = 3,
    toolCount: Int = 2,
) = AgentCard(
    id = AgentId.of(id),
    userId = UserId("@assistant-olena:spiral.md"),
    displayName = displayName,
    avatarUrl = null,
    kind = kind,
    lifecycle = lifecycle,
    isPaused = isPaused,
    isShownInSearch = false,
    roomCount = roomCount,
    toolCount = toolCount,
)
