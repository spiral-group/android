/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.mapping

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.model.AgentEditSchemaResponse
import io.element.android.libraries.agentplatform.api.model.AgentRoomEntryResponse
import io.element.android.libraries.agentplatform.api.model.AgentRoomToolResponse
import io.element.android.libraries.agentplatform.api.model.AgentUsageResponse
import io.element.android.libraries.agentplatform.api.model.ApprovalStateResponse
import io.element.android.libraries.agentplatform.api.model.UsageCurrentCategoryResponse
import io.element.android.libraries.agentplatform.api.model.UsageCurrentResponse
import io.element.android.libraries.agentplatform.api.model.UsageDayResponse
import io.element.android.libraries.agents.api.model.ActivityOutcome
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.AgentLifecycle
import io.element.android.libraries.agents.api.model.AgentRoomTool
import io.element.android.libraries.agents.api.model.AgentVerificationState
import io.element.android.libraries.agents.api.model.ApprovalState
import io.element.android.libraries.agents.api.model.NeedsActionItem
import io.element.android.libraries.agents.api.model.TextBounds
import io.element.android.libraries.agents.api.model.UsageCategory
import io.element.android.libraries.agents.api.model.UsagePause
import io.element.android.libraries.agents.api.model.UsagePeriod
import io.element.android.libraries.agents.api.model.UsageShare
import io.element.android.libraries.agents.api.model.VisitorMessageKind
import io.element.android.libraries.agents.api.model.VisitorPolicy
import io.element.android.libraries.agents.api.model.VoiceLanguage
import io.element.android.libraries.agents.api.rules.ApprovalContext
import io.element.android.libraries.agents.api.rules.ApprovalEscalation
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolMoment
import io.element.android.libraries.agents.impl.AN_AGENT_ID
import io.element.android.libraries.agents.impl.aBlockedContactResponse
import io.element.android.libraries.agents.impl.aCardResponse
import io.element.android.libraries.agents.impl.aDetailResponse
import io.element.android.libraries.agents.impl.aTime
import io.element.android.libraries.agents.impl.aVerificationResponse
import io.element.android.libraries.agents.impl.aVisitorMessageResponse
import io.element.android.libraries.agents.impl.anActivityEntry
import io.element.android.libraries.agents.impl.anApprovalResponse
import io.element.android.libraries.agents.impl.someNotifications
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import org.junit.Test
import kotlin.time.Duration.Companion.hours

class AgentsMappingTest {
    @Test
    fun `values newer than this build are unknown, and fail nothing`() {
        val card = checkNotNull(aCardResponse(kind = "sales", lifecycleState = "dreaming", visibility = "friends").toCard())
        assertThat(card.kind).isEqualTo(AgentKind.Other)
        assertThat(card.lifecycle).isEqualTo(AgentLifecycle.Other)
        assertThat(card.isShownInSearch).isNull()

        val detail = checkNotNull(aDetailResponse(visitorPolicy = "shout", voiceLanguage = "xx").toDetail())
        assertThat(detail.visitorPolicy).isNull()
        assertThat(detail.voiceLanguage).isNull()
        assertThat(detail.persona?.tone).isEqualTo("Calm")

        assertThat(anApprovalResponse(state = ApprovalStateResponse.Unknown("snoozed")).toApproval().state).isEqualTo(ApprovalState.Unknown("snoozed"))
        assertThat(aVerificationResponse(state = "made_up").toVerification().state).isEqualTo(AgentVerificationState.Unknown)
        assertThat(anActivityEntry("r", outcome = "made_up").toRow().outcome).isEqualTo(ActivityOutcome.Other)
        val visitors = someNotifications(visitors = listOf(aVisitorMessageResponse(kind = "made_up"))).toNeedsAction().visitors
        assertThat(visitors.single().kind).isEqualTo(VisitorMessageKind.Other)
    }

    @Test
    fun `values this build knows`() {
        val detail = checkNotNull(aDetailResponse().toDetail())
        assertThat(detail.id).isEqualTo(AgentId.of(AN_AGENT_ID))
        assertThat(detail.kind).isEqualTo(AgentKind.PersonalAssistant)
        assertThat(detail.visitorPolicy).isEqualTo(VisitorPolicy.AskFirst)
        assertThat(detail.voiceLanguage).isEqualTo(VoiceLanguage.Ukrainian)
        assertThat(detail.isShownInSearch).isTrue()
        // The platform's "" is no avatar.
        assertThat(detail.avatarUrl).isNull()
        assertThat(aCardResponse(avatarMxc = "").toCard()?.avatarUrl).isNull()
        assertThat(aCardResponse(avatarMxc = "mxc://s/a").toCard()?.avatarUrl).isEqualTo("mxc://s/a")
        assertThat(aDetailResponse(voiceLanguage = null).toDetail()?.voiceLanguage).isNull()
    }

    @Test
    fun `the owner DM the detail names is its room, and none when null or not a room id`() {
        assertThat(aDetailResponse(ownerDmRoomId = "!abc123:agent-x.pp.ua").toDetail()?.ownerDmRoomId).isEqualTo(RoomId("!abc123:agent-x.pp.ua"))
        assertThat(aDetailResponse(ownerDmRoomId = null).toDetail()?.ownerDmRoomId).isNull()
        // A value this build can't read names no room: Message then opens what the device holds
        assertThat(aDetailResponse(ownerDmRoomId = "owner-dm").toDetail()?.ownerDmRoomId).isNull()
    }

    @Test
    fun `a row whose Matrix id isn't one is left out`() {
        assertThat(aCardResponse(userId = "assistant").toCard()).isNull()
        assertThat(aDetailResponse(userId = "").toDetail()).isNull()
        assertThat(AgentRoomEntryResponse(emptyList(), "dm", "room").toRoom(FakeRoomToolsRules())).isNull()
    }

    @Test
    fun `an agent page's tool is read by the SDK's rules, kind, moment and audience`() {
        val tool = AgentRoomToolResponse(
            audience = "specific_senders",
            audienceMembers = listOf("@b:spiral.md"),
            paramsSummary = "never shown",
            targetLanguages = listOf("uk"),
            toolId = "T1",
            toolKind = "translate",
            triggerKind = "on_voice_call",
            triggerSummary = "never shown",
        )
        val room = AgentRoomEntryResponse(
            listOf(tool, tool.copy(toolKind = "teleport", triggerKind = "on_dream")),
            "group",
            "!r:spiral.md"
        ).toRoom(FakeRoomToolsRules())

        assertThat(room?.tools).containsExactly(
            AgentRoomTool("t1", RoomToolKind.Translate, ToolMoment.Calls, AudienceScope.SpecificSenders(listOf("@b:spiral.md")), persistentListOf("uk")),
            AgentRoomTool("t1", null, null, AudienceScope.SpecificSenders(listOf("@b:spiral.md")), persistentListOf("uk")),
        ).inOrder()
    }

    @Test
    fun `a blocked person is listed whatever their id is`() {
        assertThat(aBlockedContactResponse("bob").toBlockedContact().contactId).isEqualTo("bob")
    }

    @Test
    fun `an approval's card and its reason`() {
        val approval = anApprovalResponse(
            id = "AP1",
            contextSnapshot = Json.parseToJsonElement("""{"visitor_mxid":"@bob:spiral.md"}"""),
            escalationReason = "",
        ).toApproval()
        assertThat(approval.id.value).isEqualTo("ap1")
        assertThat(approval.context).isEqualTo(ApprovalContext.FirstContact("@bob:spiral.md"))
        assertThat(approval.escalationReason).isNull()
        assertThat(approval.escalation).isEqualTo(ApprovalEscalation.FirstContact)
        assertThat(anApprovalResponse(contextSnapshot = JsonNull).toApproval().context).isEqualTo(ApprovalContext.Generic(null))
        assertThat(anApprovalResponse(state = ApprovalStateResponse.Edited("new")).toApproval().state).isEqualTo(ApprovalState.Edited("new"))
    }

    @Test
    fun `only seven emojis are compared`() {
        assertThat(aVerificationResponse(emojiCount = 7).toVerification().state).isInstanceOf(AgentVerificationState.Review::class.java)
        for (count in listOf(null, 0, 6, 8)) {
            assertThat(aVerificationResponse(emojiCount = count).toVerification().state).isEqualTo(AgentVerificationState.Waiting)
        }
        assertThat(aVerificationResponse(state = "pending_dh_exchange").toVerification().state).isEqualTo(AgentVerificationState.Waiting)
        assertThat(aVerificationResponse(state = "cancelled", cancelCode = "m.user").toVerification().state)
            .isEqualTo(AgentVerificationState.Cancelled("m.user"))
        assertThat(aVerificationResponse(state = "confirmed").toVerification().state.isTerminal).isTrue()
        assertThat(aVerificationResponse(state = "awaiting_remote_done").toVerification().state.isTerminal).isFalse()
    }

    @Test
    fun `what waits is newest first, and a hub's page and a badge's read of one moment are one value`() {
        val approval = anApprovalResponse(createdAt = aTime)
        val verification = aVerificationResponse(createdAt = aTime + 1.hours)
        val visitor = aVisitorMessageResponse()
        val hub = someNotifications(
            approvals = listOf(approval),
            verifications = listOf(verification),
            visitors = listOf(visitor),
            activity = listOf(anActivityEntry("row")),
            nextCursor = "next",
            unseenCount = 4,
        ).toNeedsAction()
        val badge = someNotifications(listOf(approval), listOf(verification), listOf(visitor)).toNeedsAction()
        assertThat(hub).isEqualTo(badge)
        assertThat(hub.items.map { it is NeedsActionItem.VerificationRequest }).containsExactly(true, false).inOrder()
    }

    @Test
    fun `an edit schema's lengths, and the defaults`() {
        val read = AgentEditSchemaResponse(
            agentId = AN_AGENT_ID,
            kind = "personal_assistant",
            profileSchema = Json.parseToJsonElement("""{"properties":{"display_name":{"minLength":2,"maxLength":40}}}"""),
            personaSchema = Json.parseToJsonElement("""{"properties":{"tone":{"minLength":0,"maxLength":90},"greeting":{"maxLength":"many"}}}"""),
        ).toEditSchema()
        assertThat(read.displayName).isEqualTo(TextBounds(2, 40))
        assertThat(read.tone).isEqualTo(TextBounds(1, 90))
        assertThat(read.greeting).isEqualTo(TextBounds(1, 500))
        assertThat(read.ownerDisplayName).isEqualTo(TextBounds(1, 64))

        val empty = AgentEditSchemaResponse(AN_AGENT_ID, "sales", JsonNull).toEditSchema()
        assertThat(empty.displayName).isEqualTo(TextBounds(1, 64))
        assertThat(empty.visitorGreeting).isEqualTo(TextBounds(1, 500))
        assertThat(empty.tone).isEqualTo(TextBounds(1, 120))
    }

    @Test
    fun `usage with a period and a category newer than this build`() {
        val usage = AgentUsageResponse(
            current = UsageCurrentResponse(
                categories = listOf(
                    UsageCurrentCategoryResponse("dreams", paused = true, usedPercent = 1.0),
                    UsageCurrentCategoryResponse("calls", paused = false, usedPercent = 2.0, pauseUntil = aTime),
                ),
                limitReached = true,
                period = "month",
                resetsAt = aTime,
                startsAt = aTime,
                usedPercent = 3.0,
            ),
            days = listOf(UsageDayResponse(emptyList(), "2026-11-24", 1.0), UsageDayResponse(emptyList(), "yesterday", 1.0)),
        ).toUsage()
        assertThat(usage.period).isEqualTo(UsagePeriod.Other)
        assertThat(usage.shares).containsExactly(
            UsageShare(UsageCategory.Other, 1.0, UsagePause(null)),
            UsageShare(UsageCategory.Calls, 2.0, null),
        ).inOrder()
        assertThat(usage.days).hasSize(1)
    }
}
