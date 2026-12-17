/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl

import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.AgentActivityEntry
import io.element.android.libraries.agentplatform.api.model.AgentBlockedContactView
import io.element.android.libraries.agentplatform.api.model.AgentCardResponse
import io.element.android.libraries.agentplatform.api.model.AgentDetailResponse
import io.element.android.libraries.agentplatform.api.model.AgentPersonaResponse
import io.element.android.libraries.agentplatform.api.model.AgentSpaceDetailResponse
import io.element.android.libraries.agentplatform.api.model.AgentSpaceSummaryResponse
import io.element.android.libraries.agentplatform.api.model.ApprovalResponse
import io.element.android.libraries.agentplatform.api.model.ApprovalStateResponse
import io.element.android.libraries.agentplatform.api.model.EmojiResponse
import io.element.android.libraries.agentplatform.api.model.FlowIdResponse
import io.element.android.libraries.agentplatform.api.model.ListAgentSpacesResponse
import io.element.android.libraries.agentplatform.api.model.NeedsActionSection
import io.element.android.libraries.agentplatform.api.model.NotificationsResponse
import io.element.android.libraries.agentplatform.api.model.ProblemDetails
import io.element.android.libraries.agentplatform.api.model.VerificationApprovalResponse
import io.element.android.libraries.agentplatform.api.model.VisitorMessageResponse
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.time.Instant

internal const val AN_AGENT_ID = "01933f2a-7c2e-7b44-9a51-3f1e2d4c5b01"
internal const val A_SPACE_ID = "01933f2a-7c2e-7b44-9a51-000000000001"
internal const val ANOTHER_SPACE_ID = "01933f2a-7c2e-7b44-9a51-000000000002"
internal const val AN_APPROVAL_ID = "01933f2a-7c2e-7b44-9a51-00000000000a"
internal const val OWN_AGENT_MXID = "@assistant-ann:spiral.md"
internal const val ANOTHER_AGENT_MXID = "@assistant-bob:spiral.md"
internal val aTime = Instant.parse("2026-11-25T10:00:00Z")

internal fun <T> T.asSuccess() = AgentPlatformResult.Success(this)

internal fun httpFailure(status: Int, type: String? = null, detail: String? = null): AgentPlatformResult.Failure =
    AgentPlatformResult.Failure(AgentPlatformError.Http(status, ProblemDetails(type = type, status = status, detail = detail)))

internal fun networkFailure(mayHaveBeenSent: Boolean = false, causeName: String = "UnknownHostException") =
    AgentPlatformResult.Failure(AgentPlatformError.Network(causeName, mayHaveBeenSent))

internal fun aDirectory(
    vararg spaces: AgentSpaceSummaryResponse = arrayOf(aSpaceSummary()),
    provisioningStatus: String = "ready",
) = ListAgentSpacesResponse(provisioningStatus, spaces.toList())

internal fun aSpaceSummary(id: String = A_SPACE_ID, kind: String = "solo") = AgentSpaceSummaryResponse(
    agentCount = 1,
    kind = kind,
    name = "Personal",
    orgId = id,
)

internal fun aSpaceDetail(id: String = A_SPACE_ID, agents: List<AgentCardResponse> = listOf(aCardResponse())) = AgentSpaceDetailResponse(
    agents = agents,
    kind = "solo",
    name = "Personal",
    orgId = id,
    ownerUserId = "@ann:spiral.md",
)

internal fun aCardResponse(
    id: String = AN_AGENT_ID,
    userId: String = OWN_AGENT_MXID,
    displayName: String = "Ann's assistant",
    kind: String = "personal_assistant",
    lifecycleState: String = "active",
    visibility: String = "private",
    avatarMxc: String? = null,
    roomCount: Long = 2,
) = AgentCardResponse(
    activeToolCount = 1,
    agentId = id,
    displayName = displayName,
    kind = kind,
    lastActiveAt = aTime,
    lifecycleState = lifecycleState,
    matrixUserId = userId,
    paused = lifecycleState == "suspended",
    presence = "online",
    roomCount = roomCount,
    visibility = visibility,
    avatarMxc = avatarMxc,
)

internal fun aDetailResponse(
    displayName: String = "Ann's assistant",
    userId: String = OWN_AGENT_MXID,
    visitorPolicy: String = "ask_first",
    voiceLanguage: String? = "uk",
    avatarMxc: String? = "",
    ownerDmReachable: Boolean = true,
    ownerDmRoomId: String? = null,
) = AgentDetailResponse(
    activeToolCount = 1,
    agentId = AN_AGENT_ID.uppercase(),
    configVersionId = "c",
    configVersionNumber = 1,
    displayName = displayName,
    kind = "personal_assistant",
    lifecycleState = "active",
    matrixUserId = userId,
    organizationId = A_SPACE_ID,
    ownerDmReachable = ownerDmReachable,
    ownerDmRoomId = ownerDmRoomId,
    paused = false,
    roomCount = 2,
    visibility = "public",
    avatarMxc = avatarMxc,
    persona = AgentPersonaResponse("Hello", "Ann", "Calm", "Good day", visitorPolicy),
    voiceLanguage = voiceLanguage,
)

internal fun anApprovalResponse(
    id: String = AN_APPROVAL_ID,
    state: ApprovalStateResponse = ApprovalStateResponse.Pending,
    contextSnapshot: JsonElement = JsonObject(emptyMap()),
    escalationReason: String? = null,
    decidedBy: String? = null,
    delivery: String? = null,
    createdAt: Instant = aTime,
) = ApprovalResponse(
    agentId = AN_AGENT_ID,
    configVersionId = "c",
    contextSnapshot = contextSnapshot,
    createdAt = createdAt,
    draftBody = "Draft",
    id = id,
    ownerUserId = "@ann:spiral.md",
    state = state,
    targetRoomId = "!room:spiral.md",
    tenantId = "t",
    triggeringEventId = "\$event",
    updatedAt = createdAt,
    decidedBy = decidedBy,
    escalationReason = escalationReason,
    delivery = delivery,
)

internal fun aVerificationResponse(
    id: String = "V1",
    state: String = "pending_owner",
    emojiCount: Int? = 7,
    cancelCode: String? = null,
    createdAt: Instant = aTime,
) = VerificationApprovalResponse(
    agentId = AN_AGENT_ID,
    createdAt = createdAt,
    deadlineAt = createdAt,
    flowId = FlowIdResponse(kind = "to_device"),
    id = id,
    ownerUserId = "@ann:spiral.md",
    requesterUserId = "@bob:spiral.md",
    state = state,
    cancelCode = cancelCode,
    emojis = emojiCount?.let { count -> List(count) { EmojiResponse("Dog", "x$it") } },
    requesterDeviceId = "DEVICE",
)

internal fun aVisitorMessageResponse(id: String = "m1", kind: String = "message") = VisitorMessageResponse(
    agentId = AN_AGENT_ID,
    body = "Hello",
    createdAt = aTime,
    id = id,
    kind = kind,
    roomId = "!dm:spiral.md",
    visitorMxid = "@bob:spiral.md",
)

internal fun anActivityEntry(id: String, outcome: String = "executed") = AgentActivityEntry(
    agentId = AN_AGENT_ID,
    capabilityName = "messenger.reply_in_room",
    createdAt = aTime,
    id = id,
    inputRedacted = JsonObject(emptyMap()),
    outcome = outcome,
    policyDecision = "allowed_direct",
    policyReason = "owner_bypass",
    reasoningSummary = "internal",
    stepIndex = 0,
)

internal fun someNotifications(
    approvals: List<ApprovalResponse> = emptyList(),
    verifications: List<VerificationApprovalResponse> = emptyList(),
    visitors: List<VisitorMessageResponse> = emptyList(),
    activity: List<AgentActivityEntry> = emptyList(),
    nextCursor: String? = null,
    unseenCount: Long = 0,
) = NotificationsResponse(
    activity = activity,
    needsAction = NeedsActionSection(approvals, verifications),
    unseenCount = unseenCount,
    visitorMessages = visitors,
    nextActivityCursor = nextCursor,
)

internal fun aBlockedContactResponse(userId: String) = AgentBlockedContactView(blockedAt = aTime, contactMxid = userId, displayName = null)
