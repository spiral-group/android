/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.mapping

import io.element.android.libraries.agentplatform.api.model.AgentBlockedContactView
import io.element.android.libraries.agentplatform.api.model.AgentCardResponse
import io.element.android.libraries.agentplatform.api.model.AgentDetailResponse
import io.element.android.libraries.agentplatform.api.model.AgentEditSchemaResponse
import io.element.android.libraries.agentplatform.api.model.AgentRoomEntryResponse
import io.element.android.libraries.agentplatform.api.model.AgentRoomToolResponse
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.agents.api.model.AgentDetail
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.AgentLifecycle
import io.element.android.libraries.agents.api.model.AgentPersona
import io.element.android.libraries.agents.api.model.AgentRoom
import io.element.android.libraries.agents.api.model.AgentRoomTool
import io.element.android.libraries.agents.api.model.BlockedContact
import io.element.android.libraries.agents.api.model.EditSchema
import io.element.android.libraries.agents.api.model.TextBounds
import io.element.android.libraries.agents.api.model.VisitorPolicy
import io.element.android.libraries.agents.api.model.VoiceLanguage
import io.element.android.libraries.agents.api.model.toRoomIdOrNull
import io.element.android.libraries.agents.api.model.toUserIdOrNull
import io.element.android.libraries.agents.api.tools.RoomToolsRules
import kotlinx.collections.immutable.toImmutableList
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import timber.log.Timber

// A row whose Matrix id isn't one is left out: the app's own ids refuse it.

internal fun AgentCardResponse.toCard(): AgentCard? {
    val userId = matrixUserId.toUserIdOrNull() ?: return dropped("card")
    return AgentCard(
        id = AgentId.of(agentId),
        userId = userId,
        displayName = displayName,
        avatarUrl = avatarMxc.toAvatarUrl(),
        kind = kind.toAgentKind(),
        lifecycle = lifecycleState.toLifecycle(),
        isPaused = paused,
        isShownInSearch = visibility.toIsShownInSearch(),
        roomCount = roomCount.toInt(),
        toolCount = activeToolCount.toInt(),
    )
}

internal fun AgentDetailResponse.toDetail(): AgentDetail? {
    val userId = matrixUserId.toUserIdOrNull() ?: return dropped("agent")
    return AgentDetail(
        id = AgentId.of(agentId),
        userId = userId,
        displayName = displayName,
        avatarUrl = avatarMxc.toAvatarUrl(),
        kind = kind.toAgentKind(),
        lifecycle = lifecycleState.toLifecycle(),
        isPaused = paused,
        isShownInSearch = visibility.toIsShownInSearch(),
        roomCount = roomCount.toInt(),
        toolCount = activeToolCount.toInt(),
        persona = persona?.let { AgentPersona(it.ownerDisplayName, it.tone, it.greeting, it.visitorGreeting) },
        visitorPolicy = persona?.let { VisitorPolicy.entries.byWire(it.visitorPolicy) { policy -> policy.wire } },
        voiceLanguage = voiceLanguage?.let { VoiceLanguage.entries.byWire(it) { language -> language.wire } },
        isOwnerDmReachable = ownerDmReachable,
        ownerDmRoomId = ownerDmRoomId?.toRoomIdOrNull(),
    )
}

internal fun AgentRoomEntryResponse.toRoom(rules: RoomToolsRules): AgentRoom? {
    val id = roomId.toRoomIdOrNull() ?: return dropped("room")
    return AgentRoom(
        roomId = id,
        isDm = kind == "dm",
        serverName = displayName,
        tools = activeTools.map { it.toTool(rules) }.toImmutableList(),
    )
}

private fun AgentRoomToolResponse.toTool(rules: RoomToolsRules) = AgentRoomTool(
    id = toolId.lowercase(),
    kind = rules.kindFromWire(toolKind),
    moment = rules.momentOf(triggerKind),
    audience = rules.scopeOf(audience, audienceMembers),
    targetLanguages = targetLanguages.toImmutableList(),
)

/** Never left out: the owner could not unblock whom the list doesn't show. */
internal fun AgentBlockedContactView.toBlockedContact() = BlockedContact(contactMxid, displayName, blockedAt)

internal fun AgentEditSchemaResponse.toEditSchema() = EditSchema(
    displayName = profileSchema.bounds("display_name", max = 64),
    ownerDisplayName = personaSchema.bounds("owner_display_name", max = 64),
    tone = personaSchema.bounds("tone", max = 120),
    greeting = personaSchema.bounds("greeting", max = 500),
    visitorGreeting = personaSchema.bounds("visitor_greeting", max = 500),
)

/** The lengths of a JSON Schema's property. No text of an agent's may be empty, whatever the schema says. */
private fun JsonElement?.bounds(property: String, max: Int): TextBounds {
    val properties = (this as? JsonObject)?.get("properties") as? JsonObject
    val schema = properties?.get(property) as? JsonObject
    fun length(key: String) = (schema?.get(key) as? JsonPrimitive)?.intOrNull
    return TextBounds(min = maxOf(length("minLength") ?: 1, 1), max = length("maxLength") ?: max)
}

/** `""` is how the platform says there is none. */
private fun String?.toAvatarUrl(): String? = this?.takeIf { it.isNotEmpty() }

private fun String.toAgentKind() = if (this == "personal_assistant") AgentKind.PersonalAssistant else AgentKind.Other

private fun String.toLifecycle() = when (this) {
    "active" -> AgentLifecycle.Active
    "suspended" -> AgentLifecycle.Suspended
    "archived" -> AgentLifecycle.Archived
    else -> AgentLifecycle.Other
}

private fun String.toIsShownInSearch(): Boolean? = when (this) {
    "public" -> true
    "private" -> false
    else -> null
}

internal val VisitorPolicy.wire: String
    get() = when (this) {
        VisitorPolicy.AskFirst -> "ask_first"
        VisitorPolicy.Reply -> "reply"
        VisitorPolicy.Off -> "off"
    }

internal val VoiceLanguage.wire: String
    get() = when (this) {
        VoiceLanguage.Ukrainian -> "uk"
        VoiceLanguage.Russian -> "ru"
        VoiceLanguage.English -> "en"
    }

private fun <T> List<T>.byWire(value: String, wire: (T) -> String): T? = firstOrNull { wire(it) == value }

private fun dropped(what: String): Nothing? {
    Timber.tag("Agents").w("Left out a $what whose Matrix id isn't one")
    return null
}
