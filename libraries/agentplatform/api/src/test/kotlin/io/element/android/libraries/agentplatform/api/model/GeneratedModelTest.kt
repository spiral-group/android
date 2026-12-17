/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.time.Instant

class GeneratedModelTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `a known value of an open enum`() {
        val request = json.decodeFromString<AttachRequest>("""{"room_id":"!r","leave_policy":"stay"}""")
        assertThat(request.leavePolicy).isEqualTo(LeavePolicyJson.STAY)
        assertThat(request.leavePolicy!!.isKnown).isTrue()
    }

    @Test
    fun `an unknown value of an enum is kept`() {
        val text = """{"room_id":"!r","leave_policy":"after_lunch"}"""
        val request = json.decodeFromString<AttachRequest>(text)
        assertThat(request.leavePolicy).isEqualTo(LeavePolicyJson("after_lunch"))
        assertThat(request.leavePolicy!!.isKnown).isFalse()
        assertThat(json.encodeToString(request)).isEqualTo(text)
    }

    @Test
    fun `null and missing both read as null`() {
        val expected = AiConsentResponse(currentVersion = "1", granted = false)
        listOf(
            """{"current_version":"1","granted":false}""",
            """{"current_version":"1","granted":false,"decided_at":null,"decided_version":null}""",
        ).forEach { text ->
            assertThat(json.decodeFromString<AiConsentResponse>(text)).isEqualTo(expected)
        }
    }

    @Test
    fun `what is not set is not sent, and an empty text is`() {
        assertThat(json.encodeToString(EditAgentRequest())).isEqualTo("{}")
        assertThat(json.encodeToString(EditAgentRequest(displayName = "Nova", timezone = "")))
            .isEqualTo("""{"display_name":"Nova","timezone":""}""")
    }

    @Test
    fun `1_0_4 fields read from the wire, and a newer value is no error`() {
        val approval = """{"agent_id":"a","config_version_id":"c","context_snapshot":{},"created_at":"2026-11-29T10:00:00Z",
            |"draft_body":"Hi","id":"x","owner_user_id":"@o:s","state":{"status":"approved"},"target_room_id":"!r",
            |"tenant_id":"t","triggering_event_id":"${'$'}e","updated_at":"2026-11-29T10:00:00Z"""".trimMargin()
        assertThat(json.decodeFromString<ApprovalResponse>("$approval,\"delivery\":\"not_sent\"}").delivery).isEqualTo("not_sent")
        assertThat(json.decodeFromString<ApprovalResponse>("$approval,\"delivery\":\"bounced\"}").delivery).isEqualTo("bounced")
        assertThat(json.decodeFromString<ApprovalResponse>("$approval}").delivery).isNull()

        val invite = json.decodeFromString<OwnerDmInvite>("""{"room_id":"!dm","membership":"knock"}""")
        assertThat(invite.membership.isKnown).isFalse()
        assertThat(json.decodeFromString<OwnerDmInvite>("""{"room_id":"!dm","membership":"invite"}""").membership)
            .isEqualTo(OwnerDmMembership.INVITE)
    }

    @Test
    fun `owner_dm_reachable is required of an agent's detail`() {
        val detail = """{"active_tool_count":0,"agent_id":"a","config_version_id":"c","config_version_number":1,"display_name":"Ann",
            |"kind":"personal_assistant","lifecycle_state":"active","matrix_user_id":"@a:s","organization_id":"o","paused":false,
            |"room_count":0,"visibility":"public","owner_dm_room_id":null""".trimMargin()
        assertThat(json.decodeFromString<AgentDetailResponse>("$detail,\"owner_dm_reachable\":false}").ownerDmReachable).isFalse()
        assertThrows(SerializationException::class.java) { json.decodeFromString<AgentDetailResponse>("$detail}") }
    }

    @Test
    fun `owner_dm_room_id names the owner DM, null reads as none, and missing fails the decode`() {
        // API.md GET /agents/{id}/read-model: «string | null», «Always present, null when the agent has no owner DM yet»;
        // the spec marks it `required` (backend 16455e68), so a server that leaves it out is not read as "no owner DM"
        val detail = """{"active_tool_count":0,"agent_id":"a","config_version_id":"c","config_version_number":1,"display_name":"Ann",
            |"kind":"personal_assistant","lifecycle_state":"active","matrix_user_id":"@a:s","organization_id":"o","paused":false,
            |"room_count":0,"visibility":"public","owner_dm_reachable":true""".trimMargin()
        assertThat(json.decodeFromString<AgentDetailResponse>("$detail,\"owner_dm_room_id\":\"!abc123:agent-x.pp.ua\"}").ownerDmRoomId)
            .isEqualTo("!abc123:agent-x.pp.ua")
        assertThat(json.decodeFromString<AgentDetailResponse>("$detail,\"owner_dm_room_id\":null}").ownerDmRoomId).isNull()
        assertThrows(SerializationException::class.java) { json.decodeFromString<AgentDetailResponse>("$detail}") }
    }

    @Test
    fun `inherit is sent with the client's revision, and the panel after it reads`() {
        // API.md PUT /voice-sessions/{id}/controls/{control}: `inherit` is DELETE's clear plus the client's revision
        assertThat(json.encodeToString(SetControlRequest(state = "inherit", revision = 1))).isEqualTo("""{"state":"inherit","revision":1}""")
        assertThat(json.encodeToString(SetControlRequest(state = "disabled", revision = 0))).isEqualTo("""{"state":"disabled","revision":0}""")
        // After `inherit`: recording has no override (revision 0 again), translation is written as `inherit` at the next revision
        val panel = json.decodeFromString<SetControlResponse>(
            """{"status":"applied","action_log_id":"l","controls":{"session_id":"s","room_id":"!room:host",
            |"effective":{"source":"off","style":null,"for_language":null,"pocket":null,"lanes":[],"standby":false,"stopped_reason":null,
            |"syncing":false,"paused":false,"pause_until":null,"paused_reason":null,"category":null},
            |"call_artifacts":{"recording_enabled":false,"summary_enabled":false,"recording_delivery":null,"summary_delivery":null,
            |"recording_stopped":false,"recording_segment_count":0,"recording_segments_delivered":0,"recording_segments_failed":0,
            |"recording_segments_pending":0},
            |"conversation":{"active":false,"available":true,"revision":0},
            |"overrides":[{"control":"translation","state":"inherit","params":null,"revision":2,"updated_by":"@owner:host",
            |"updated_at":"2026-11-30T10:00:00Z"}]}}""".trimMargin()
        ).controls
        assertThat(panel.overrides.single { it.control == "translation" }.let { it.state to it.revision }).isEqualTo("inherit" to 2)
        assertThat(panel.overrides.none { it.control == "recording" }).isTrue()
        assertThat(panel.conversation.revision).isEqualTo(0)
    }

    @Test
    fun `an override's params are always present, null or not`() {
        // The spec marks `params` required and nullable: a server that leaves it out is not read as "no params"
        val override = """{"control":"translation","state":"inherit","revision":2,"updated_by":"@owner:host","updated_at":"2026-11-30T10:00:00Z""""
        assertThat(json.decodeFromString<SessionControlView>("$override,\"params\":null}").params).isNull()
        assertThrows(SerializationException::class.java) { json.decodeFromString<SessionControlView>("$override}") }
    }

    @Test
    fun `a missing required field is an error`() {
        assertThrows(SerializationException::class.java) { json.decodeFromString<AiConsentResponse>("""{"current_version":"1"}""") }
        assertThrows(SerializationException::class.java) { json.decodeFromString<AiConsentResponse>("""{"current_version":null,"granted":true}""") }
    }

    @Test
    fun `free-form JSON may be anything`() {
        val text = """{"agent_id":"a","agent_mxid":"@a:b","created_at":"2026-05-11T12:10:08Z","id":"i","leave_policy":"stay","mode_state":null,""" +
            """"room_id":"!r","state":"active","voice_mode":"x","was_room_member_before":false}"""
        assertThat(json.decodeFromString<VoiceSessionView>(text).modeState).isEqualTo(JsonNull)
    }

    @Test
    fun `a timestamp of any precision is echoed back as it came`() {
        listOf(
            "2026-05-11T12:10:08Z",
            "2026-05-11T12:10:08.123Z",
            "2026-05-11T12:10:08.866997Z",
            "2026-05-11T12:10:08.866997123Z",
        ).forEach { text ->
            val request = json.decodeFromString<FeedActivitySeenRequest>("""{"at":"$text"}""")
            assertThat(request.at).isEqualTo(Instant.parse(text))
            assertThat(json.encodeToString(request)).isEqualTo("""{"at":"$text"}""")
        }
        assertThat(json.decodeFromString<FeedActivitySeenRequest>("""{"at":"2026-05-11T14:10:08.5+02:00"}""").at)
            .isEqualTo(Instant.parse("2026-05-11T12:10:08.5Z"))
    }
}
