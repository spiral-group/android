/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformTokenProvider
import io.element.android.libraries.androidutils.json.DefaultJsonProvider
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * The platform stops sending `verifications` in what waits and in what an erasure removed. Each answer is read without the key, and with it from a
 * server that still sends it.
 */
class NoVerificationsWireTest {
    private val server = MockWebServer()

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun `what waits is read, its approvals with it`() = runBlocking<Unit> {
        for (verifications in listOf("", ""","verifications":[]""", ""","verifications":[$VERIFICATION]""")) {
            server.enqueue(json("""{"activity":[],"needs_action":{"approvals":[$APPROVAL]$verifications},"unseen_count":1,"visitor_messages":[]}"""))
            val result = client().notifications.getNotifications()
            assertWithMessage("«$verifications»").that(result).isInstanceOf(AgentPlatformResult.Success::class.java)
            assertThat((result as AgentPlatformResult.Success).value.needsAction.approvals.map { it.id }).containsExactly("ap1")
        }
    }

    @Test
    fun `the counts of a contact's erasure are read`() = runBlocking<Unit> {
        for (verifications in listOf("", ""","verifications":2""")) {
            server.enqueue(
                json(
                    """{"contact_mxid":"@bob:spiral.md","deleted_count":3,"status":"purged","erased":${contactCounts(verifications)}}""",
                )
            )
            val result = client().me.deleteMeMemory(contactMxid = "@bob:spiral.md")
            assertWithMessage("«$verifications»").that(result).isInstanceOf(AgentPlatformResult.Success::class.java)
            assertThat((result as AgentPlatformResult.Success).value.erased.memoryEntries).isEqualTo(3)
        }
    }

    /** The answer the person's own deletion waits for: unread, the account would be gone and the app would say it failed. */
    @Test
    fun `the counts of the account's deletion are read`() = runBlocking<Unit> {
        for (verifications in listOf("", ""","verifications":2""")) {
            server.enqueue(json("""{"status":"purged","counts":{$PURGE_COUNTS,"as_contact":${contactCounts(verifications)}}}"""))
            val result = client().me.deleteMe()
            assertWithMessage("«$verifications»").that(result).isInstanceOf(AgentPlatformResult.Success::class.java)
            assertThat((result as AgentPlatformResult.Success).value.counts.asContact.memoryEntries).isEqualTo(3)
        }
    }

    /** A server from before the phone numbers doesn't count them; Google may review the app against such a one. */
    @Test
    fun `the counts of the account's deletion are read without the phone numbers`() = runBlocking<Unit> {
        val counts = PURGE_COUNTS.replace(""""phone_numbers":0,""", "")
        assertThat(counts).isNotEqualTo(PURGE_COUNTS)
        server.enqueue(json("""{"status":"purged","counts":{$counts,"as_contact":${contactCounts("")}}}"""))
        assertThat(client().me.deleteMe()).isInstanceOf(AgentPlatformResult.Success::class.java)
    }

    private fun contactCounts(verifications: String) =
        """{"action_log_entries_scrubbed":0,"approvals":0,"invite_redemptions_scrubbed":0,"key_relay_rows":0,"memory_entries":3,"outreach_targets":0,
        |"relationships":0,"session_controls_scrubbed":0,"tool_scopes_rewritten":0,"tools_turned_off":0,"transcript_lines":0$verifications}""".trimMargin()

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun client() = DefaultAgentPlatformClientFactory(
        okHttpClient = { OkHttpClient() },
        jsonProvider = DefaultJsonProvider(),
        sessionStore = InMemorySessionStore(),
    ).create(baseUrl = server.url("/"), tokenProvider = FakeAgentPlatformTokenProvider())
}

private const val APPROVAL = """{"agent_id":"a","config_version_id":"c","context_snapshot":{},"created_at":"2026-12-22T10:00:00Z",
    "draft_body":"Hi","id":"ap1","owner_user_id":"@o:s","state":{"status":"pending"},"target_room_id":"!r","tenant_id":"t",
    "triggering_event_id":"e","updated_at":"2026-12-22T10:00:00Z"}"""

private const val PURGE_COUNTS = """"action_log_entries":0,"agents":1,"agents_deactivated":1,"ai_consent_decisions":1,"approvals":0,
    "bridge_logins_ended":0,"bridges_failed":0,"gdpr_audit_rows":0,"identity_erased":true,"login_links_deleted":0,"mas_deactivated":true,
    "notification_read_markers":0,"organization_memberships":0,"phone_numbers":0,"push_devices":1,"queue_jobs_erased":0,"recording_publications":0,
    "recordings_queued":0,"voice_consent_log":0,"voice_sessions":0,"voice_summaries":0,"voice_transcripts":0"""

private const val VERIFICATION = """{"agent_id":"a","created_at":"2026-12-22T10:00:00Z","deadline_at":"2026-12-22T10:10:00Z",
    "flow_id":{"kind":"to_device","transaction_id":"t"},"id":"v1","owner_user_id":"@o:s","requester_user_id":"@b:s","state":"pending_owner"}"""
