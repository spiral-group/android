/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.detail

import io.element.android.features.agents.impl.common.AgentSettingsSection
import io.element.android.libraries.agents.api.model.ActivityFilter
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.libraries.matrix.api.core.RoomId

/** Where the agent's page leads (W5 § 7). */
sealed interface AgentPageTarget {
    data object Edit : AgentPageTarget

    data class Settings(val section: AgentSettingsSection) : AgentPageTarget

    data class Activity(val filter: ActivityFilter) : AgentPageTarget

    data object Usage : AgentPageTarget

    data object Blocked : AgentPageTarget

    data class Verification(val id: VerificationId) : AgentPageTarget

    /** The agent in one of its chats. */
    data class InRoom(val roomId: RoomId) : AgentPageTarget
}
