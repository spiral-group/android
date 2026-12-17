/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.model

import androidx.compose.runtime.Immutable
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolMoment
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.collections.immutable.ImmutableList

@Immutable
enum class VisitorPolicy { AskFirst, Reply, Off }

@Immutable
enum class VoiceLanguage { Ukrainian, Russian, English }

@Immutable
data class AgentPersona(
    val ownerDisplayName: String,
    val tone: String,
    val greeting: String,
    val visitorGreeting: String,
)

/** An agent's read model. */
@Immutable
data class AgentDetail(
    val id: AgentId,
    val userId: UserId,
    val displayName: String,
    val avatarUrl: String?,
    val kind: AgentKind,
    val lifecycle: AgentLifecycle,
    val isPaused: Boolean,
    /** `null` for a value newer than this build. */
    val isShownInSearch: Boolean?,
    val roomCount: Int,
    val toolCount: Int,
    /** `null` for an agent that has none. */
    val persona: AgentPersona?,
    /** `null` without one, and for a value newer than this build. */
    val visitorPolicy: VisitorPolicy?,
    /** As [visitorPolicy]. */
    val voiceLanguage: VoiceLanguage?,
    /**
     * Whether the agent can write to the person it acts for in their DM with it: `false` when they left it, declined its invite or were
     * removed. Always `true` to anyone but that person.
     */
    val isOwnerDmReachable: Boolean,
    /**
     * The person's DM with the agent, as the platform records it: Message opens it while [isOwnerDmReachable], never another DM with the
     * agent (`DECISIONS.md` 2026-11-30, «Завжди власний DM»). `null` when the agent has none yet, and always to anyone but that person.
     */
    val ownerDmRoomId: RoomId?,
)

/**
 * A tool on in one of an agent's chats, as the SDK's rules read its wire ([io.element.android.libraries.agents.api.tools.RoomToolsRules]).
 *
 * @property id the tool's id.
 * @property kind null for a kind newer than this build.
 * @property moment null for a trigger newer than this build.
 * @property audience whose messages it takes; [AudienceScope.Unknown] for one this build can't read.
 * @property targetLanguages a translation's languages.
 */
@Immutable
data class AgentRoomTool(
    val id: String,
    val kind: RoomToolKind?,
    val moment: ToolMoment?,
    val audience: AudienceScope,
    val targetLanguages: ImmutableList<String>,
)

@Immutable
data class AgentRoom(
    val roomId: RoomId,
    val isDm: Boolean,
    /** The server's name for it, see [io.element.android.libraries.agents.api.rules.agentRoomTitle]. */
    val serverName: String?,
    val tools: ImmutableList<AgentRoomTool>,
)

/** One agent as its screen reads it. */
@Immutable
data class AgentPage(
    val detail: AgentDetail,
    val rooms: ImmutableList<AgentRoom>,
    /** The ones that still wait; `null` until a read of them succeeded, and a failed one keeps the last. */
    val verifications: ImmutableList<AgentVerification>?,
)

/** A text's lengths, in code points after trimming. */
@Immutable
data class TextBounds(val min: Int, val max: Int)

/** What an agent's edit forms may hold. */
@Immutable
data class EditSchema(
    val displayName: TextBounds,
    val ownerDisplayName: TextBounds,
    val tone: TextBounds,
    val greeting: TextBounds,
    val visitorGreeting: TextBounds,
)
