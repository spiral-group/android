/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.common

import io.element.android.libraries.agents.api.model.AgentLifecycle

/** What an agent's card and page say of it (W5 § 2): paused before online, since a paused agent answers nobody. */
enum class AgentStatus { Paused, Online }

internal fun agentStatus(isPaused: Boolean, lifecycle: AgentLifecycle): AgentStatus? = when {
    isPaused -> AgentStatus.Paused
    lifecycle == AgentLifecycle.Active -> AgentStatus.Online
    else -> null
}
