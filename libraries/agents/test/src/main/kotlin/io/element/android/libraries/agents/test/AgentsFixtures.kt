/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.test

import io.element.android.libraries.agents.api.model.ActivityOutcome
import io.element.android.libraries.agents.api.model.ActivityRow
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.agents.api.model.AgentDetail
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.AgentLifecycle
import io.element.android.libraries.agents.api.model.AgentPage
import io.element.android.libraries.agents.api.model.AgentPersona
import io.element.android.libraries.agents.api.model.AgentRoom
import io.element.android.libraries.agents.api.model.AgentRoomTool
import io.element.android.libraries.agents.api.model.AgentSpace
import io.element.android.libraries.agents.api.model.AgentSpaces
import io.element.android.libraries.agents.api.model.AgentUsage
import io.element.android.libraries.agents.api.model.AgentVerification
import io.element.android.libraries.agents.api.model.AgentVerificationState
import io.element.android.libraries.agents.api.model.Approval
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.api.model.ApprovalMessageDelivery
import io.element.android.libraries.agents.api.model.ApprovalState
import io.element.android.libraries.agents.api.model.BlockedContact
import io.element.android.libraries.agents.api.model.EditSchema
import io.element.android.libraries.agents.api.model.NeedsAction
import io.element.android.libraries.agents.api.model.NeedsActionItem
import io.element.android.libraries.agents.api.model.SasEmoji
import io.element.android.libraries.agents.api.model.TextBounds
import io.element.android.libraries.agents.api.model.UsageDay
import io.element.android.libraries.agents.api.model.UsagePeriod
import io.element.android.libraries.agents.api.model.UsageShare
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.libraries.agents.api.model.VisitorMessage
import io.element.android.libraries.agents.api.model.VisitorMessageKind
import io.element.android.libraries.agents.api.model.VisitorPolicy
import io.element.android.libraries.agents.api.model.VoiceLanguage
import io.element.android.libraries.agents.api.rules.ApprovalContext
import io.element.android.libraries.agents.api.rules.ApprovalEscalation
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlin.time.Instant

val AN_AGENT_ID = AgentId.of("01933f2a-7c2e-7b44-9a51-3f1e2d4c5b01")
val AN_APPROVAL_ID = ApprovalId.of("01933f2a-7c2e-7b44-9a51-00000000000a")
val A_VERIFICATION_ID = VerificationId.of("01933f2a-7c2e-7b44-9a51-00000000000b")
val AN_AGENT_USER_ID = UserId("@assistant-ann:spiral.md")
val AN_AGENTS_INSTANT = Instant.parse("2026-11-25T10:00:00Z")

fun anAgentCard(
    id: AgentId = AN_AGENT_ID,
    userId: UserId = AN_AGENT_USER_ID,
    displayName: String = "Ann's assistant",
    avatarUrl: String? = null,
    kind: AgentKind = AgentKind.PersonalAssistant,
    lifecycle: AgentLifecycle = AgentLifecycle.Active,
    isPaused: Boolean = false,
    isShownInSearch: Boolean? = false,
    roomCount: Int = 2,
    toolCount: Int = 1,
) = AgentCard(id, userId, displayName, avatarUrl, kind, lifecycle, isPaused, isShownInSearch, roomCount, toolCount)

fun anAgentSpace(
    id: String = "space",
    isPersonal: Boolean = true,
    name: String = "Personal",
    agents: List<AgentCard>? = listOf(anAgentCard()),
) = AgentSpace(id, isPersonal, name, agents?.toImmutableList())

fun someAgentSpaces(
    spaces: List<AgentSpace> = listOf(anAgentSpace()),
    isProvisioning: Boolean = false,
    failedSpaceIds: Set<String> = emptySet(),
) = AgentSpaces(spaces.toImmutableList(), isProvisioning, failedSpaceIds.toImmutableSet())

fun anAgentDetail(
    id: AgentId = AN_AGENT_ID,
    userId: UserId = AN_AGENT_USER_ID,
    displayName: String = "Ann's assistant",
    avatarUrl: String? = null,
    kind: AgentKind = AgentKind.PersonalAssistant,
    lifecycle: AgentLifecycle = AgentLifecycle.Active,
    isPaused: Boolean = false,
    isShownInSearch: Boolean? = false,
    roomCount: Int = 2,
    toolCount: Int = 1,
    persona: AgentPersona? = AgentPersona("Ann", "Calm", "Hello", "Good day"),
    visitorPolicy: VisitorPolicy? = VisitorPolicy.AskFirst,
    voiceLanguage: VoiceLanguage? = VoiceLanguage.English,
    isOwnerDmReachable: Boolean = true,
    ownerDmRoomId: RoomId? = null,
) = AgentDetail(
    id,
    userId,
    displayName,
    avatarUrl,
    kind,
    lifecycle,
    isPaused,
    isShownInSearch,
    roomCount,
    toolCount,
    persona,
    visitorPolicy,
    voiceLanguage,
    isOwnerDmReachable,
    ownerDmRoomId,
)

fun anAgentRoom(
    roomId: RoomId = RoomId("!room:spiral.md"),
    isDm: Boolean = false,
    serverName: String? = "Family",
    tools: ImmutableList<AgentRoomTool> = persistentListOf(),
) = AgentRoom(roomId, isDm, serverName, tools)

fun anAgentPage(
    detail: AgentDetail = anAgentDetail(),
    rooms: List<AgentRoom> = listOf(anAgentRoom()),
    verifications: List<AgentVerification>? = emptyList(),
) = AgentPage(detail, rooms.toImmutableList(), verifications?.toImmutableList())

fun anApproval(
    id: ApprovalId = AN_APPROVAL_ID,
    agentId: AgentId = AN_AGENT_ID,
    draftBody: String = "Draft",
    targetRoomId: String = "!room:spiral.md",
    state: ApprovalState = ApprovalState.Pending,
    context: ApprovalContext = ApprovalContext.Generic(null),
    escalationReason: String? = null,
    escalation: ApprovalEscalation = ApprovalEscalation.of(escalationReason, contextKind = null, hasVisitor = false),
    createdAt: Instant = AN_AGENTS_INSTANT,
    expiresAt: Instant? = null,
    decidedAt: Instant? = null,
    decidedBy: String? = null,
    messageDelivery: ApprovalMessageDelivery? = null,
) = Approval(
    id,
    agentId,
    draftBody,
    targetRoomId,
    state,
    context,
    escalationReason,
    escalation,
    createdAt,
    expiresAt,
    decidedAt,
    decidedBy,
    messageDelivery,
)

fun anAgentVerification(
    id: VerificationId = A_VERIFICATION_ID,
    agentId: AgentId = AN_AGENT_ID,
    state: AgentVerificationState = AgentVerificationState.Review(List(7) { SasEmoji("x", "Dog") }.toImmutableList()),
    requesterId: String = "@bob:spiral.md",
    requesterDeviceId: String? = "DEVICE",
    createdAt: Instant = AN_AGENTS_INSTANT,
) = AgentVerification(id, agentId, state, requesterId, requesterDeviceId, createdAt)

fun aVisitorMessage(
    id: String = "message",
    agentId: AgentId = AN_AGENT_ID,
    kind: VisitorMessageKind = VisitorMessageKind.Message,
    visitorId: String = "@bob:spiral.md",
    roomId: String = "!dm:spiral.md",
    body: String = "Hello",
    createdAt: Instant = AN_AGENTS_INSTANT,
) = VisitorMessage(id, agentId, kind, visitorId, roomId, body, createdAt)

fun aNeedsAction(
    items: List<NeedsActionItem> = emptyList(),
    visitors: List<VisitorMessage> = emptyList(),
) = NeedsAction(items.toImmutableList(), visitors.toImmutableList())

fun anActivityRow(
    id: String = "row",
    agentId: AgentId = AN_AGENT_ID,
    capability: String = "messenger.reply_in_room",
    policyReason: String = "owner_bypass",
    outcome: ActivityOutcome = ActivityOutcome.Executed,
    roomId: String? = null,
    approvalId: ApprovalId? = null,
    createdAt: Instant = AN_AGENTS_INSTANT,
) = ActivityRow(id, agentId, capability, policyReason, outcome, roomId, approvalId, createdAt)

fun aBlockedContact(
    contactId: String = "@bob:spiral.md",
    displayName: String? = "Bob",
    blockedAt: Instant = AN_AGENTS_INSTANT,
) = BlockedContact(contactId, displayName, blockedAt)

fun anAgentUsage(
    period: UsagePeriod = UsagePeriod.Week,
    startsAt: Instant = Instant.parse("2026-11-23T00:00:00Z"),
    resetsAt: Instant = Instant.parse("2026-11-30T00:00:00Z"),
    usedPercent: Double = 0.0,
    isLimitReached: Boolean = false,
    shares: List<UsageShare> = emptyList(),
    days: List<UsageDay> = emptyList(),
) = AgentUsage(period, startsAt, resetsAt, usedPercent, isLimitReached, shares.toImmutableList(), days.toImmutableList())

fun anEditSchema(
    displayName: TextBounds = TextBounds(1, 64),
    ownerDisplayName: TextBounds = TextBounds(1, 64),
    tone: TextBounds = TextBounds(1, 120),
    greeting: TextBounds = TextBounds(1, 500),
    visitorGreeting: TextBounds = TextBounds(1, 500),
) = EditSchema(displayName, ownerDisplayName, tone, greeting, visitorGreeting)
