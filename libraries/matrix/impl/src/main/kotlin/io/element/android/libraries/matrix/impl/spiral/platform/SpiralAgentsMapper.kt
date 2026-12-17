/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.platform

import io.element.android.libraries.agents.api.core.AgentsCoreView
import io.element.android.libraries.agents.api.core.AgentsEffect
import io.element.android.libraries.agents.api.core.AgentsResourceKey
import io.element.android.libraries.agents.api.core.AgentsRetryTicket
import io.element.android.libraries.agents.api.core.AgentsTicket
import io.element.android.libraries.agents.api.core.ReadOutcome
import org.matrix.rustcomponents.sdk.SpiralAgentsEffect
import org.matrix.rustcomponents.sdk.SpiralAgentsOutcome
import org.matrix.rustcomponents.sdk.SpiralAgentsResource
import org.matrix.rustcomponents.sdk.SpiralAgentsView
import kotlin.time.Duration.Companion.milliseconds

internal fun AgentsResourceKey.toSpiral(): SpiralAgentsResource = when (this) {
    AgentsResourceKey.Spaces -> SpiralAgentsResource.Spaces
    is AgentsResourceKey.Agent -> SpiralAgentsResource.Agent(agentId)
    is AgentsResourceKey.Activity -> SpiralAgentsResource.Activity(agentId, filter)
    is AgentsResourceKey.Usage -> SpiralAgentsResource.Usage(agentId)
    is AgentsResourceKey.Blocks -> SpiralAgentsResource.Blocks(agentId)
    AgentsResourceKey.NeedsAction -> SpiralAgentsResource.NeedsAction
    AgentsResourceKey.HubActivity -> SpiralAgentsResource.HubActivity
    is AgentsResourceKey.RoomTools -> SpiralAgentsResource.RoomTools(roomId)
    is AgentsResourceKey.ToolsCatalog -> SpiralAgentsResource.ToolsCatalog(agentId, roomId)
    AgentsResourceKey.AiConsent -> SpiralAgentsResource.AiConsent
    is AgentsResourceKey.EditSchema -> SpiralAgentsResource.EditSchema(agentId)
}

/** `null` for what this app never shows (companies' outreach and public profiles are off, as on iOS): it is never asked for. */
internal fun SpiralAgentsResource.toKey(): AgentsResourceKey? = when (this) {
    SpiralAgentsResource.Spaces -> AgentsResourceKey.Spaces
    is SpiralAgentsResource.Agent -> AgentsResourceKey.Agent(agent)
    is SpiralAgentsResource.Activity -> AgentsResourceKey.Activity(agent, filter)
    is SpiralAgentsResource.Usage -> AgentsResourceKey.Usage(agent)
    is SpiralAgentsResource.Blocks -> AgentsResourceKey.Blocks(agent)
    SpiralAgentsResource.NeedsAction -> AgentsResourceKey.NeedsAction
    SpiralAgentsResource.HubActivity -> AgentsResourceKey.HubActivity
    is SpiralAgentsResource.RoomTools -> AgentsResourceKey.RoomTools(room)
    is SpiralAgentsResource.ToolsCatalog -> AgentsResourceKey.ToolsCatalog(agent, room)
    SpiralAgentsResource.AiConsent -> AgentsResourceKey.AiConsent
    is SpiralAgentsResource.EditSchema -> AgentsResourceKey.EditSchema(agent)
    is SpiralAgentsResource.Approval,
    is SpiralAgentsResource.Outreach,
    is SpiralAgentsResource.PublicProfile -> null
}

internal fun AgentsCoreView.toSpiral(): SpiralAgentsView = when (this) {
    is AgentsCoreView.Resource -> SpiralAgentsView.Resource(resource.toSpiral())
    AgentsCoreView.Status -> SpiralAgentsView.Status
}

internal fun ReadOutcome.toSpiral(): SpiralAgentsOutcome = when (this) {
    is ReadOutcome.Read -> SpiralAgentsOutcome.Read(rows.coerceAtLeast(0).toUInt())
    ReadOutcome.PartlyRead -> SpiralAgentsOutcome.PartlyRead
    ReadOutcome.NotFound -> SpiralAgentsOutcome.NotFound
    is ReadOutcome.Failed -> SpiralAgentsOutcome.Failed(code.name)
    is ReadOutcome.FailedAfterRetries -> SpiralAgentsOutcome.FailedAfterRetries(code.name)
}

/** `null` for a resource this app never shows; [SpiralPlatformEffects] answers such a read at once. */
internal fun SpiralAgentsEffect.toEffect(): AgentsEffect? = when (this) {
    is SpiralAgentsEffect.Read -> resource.toKey()?.let { AgentsEffect.Read(it, AgentsTicket(ticket.toLong()), limit?.toInt()) }
    is SpiralAgentsEffect.Retry -> resource.toKey()?.let { AgentsEffect.Retry(it, AgentsRetryTicket(ticket.toLong()), afterMs.toWait()) }
    is SpiralAgentsEffect.CancelRetry -> resource.toKey()?.let { AgentsEffect.CancelRetry(it, AgentsRetryTicket(ticket.toLong())) }
}

private fun ULong.toWait() = coerceAtMost(Long.MAX_VALUE.toULong()).toLong().milliseconds
