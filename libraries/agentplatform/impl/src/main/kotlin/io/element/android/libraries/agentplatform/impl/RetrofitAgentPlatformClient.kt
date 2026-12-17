/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl

import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.rest.AgentSpacesApi
import io.element.android.libraries.agentplatform.api.rest.AgentsApi
import io.element.android.libraries.agentplatform.api.rest.ApprovalsApi
import io.element.android.libraries.agentplatform.api.rest.CompaniesApi
import io.element.android.libraries.agentplatform.api.rest.FeedApi
import io.element.android.libraries.agentplatform.api.rest.MeApi
import io.element.android.libraries.agentplatform.api.rest.NotificationsApi
import io.element.android.libraries.agentplatform.api.rest.OutreachApi
import io.element.android.libraries.agentplatform.api.rest.SessionControlsApi
import io.element.android.libraries.agentplatform.api.rest.SyncApi
import io.element.android.libraries.agentplatform.api.rest.ToolsApi
import io.element.android.libraries.agentplatform.api.rest.UsersApi
import io.element.android.libraries.agentplatform.api.rest.VerificationsApi
import io.element.android.libraries.agentplatform.api.rest.VoiceSessionsApi
import io.element.android.libraries.agentplatform.api.rest.WaitlistApi
import retrofit2.Retrofit
import retrofit2.create

internal class RetrofitAgentPlatformClient(
    retrofit: Retrofit,
) : AgentPlatformClient {
    override val agentSpaces: AgentSpacesApi by lazy { retrofit.create() }
    override val agents: AgentsApi by lazy { retrofit.create() }
    override val approvals: ApprovalsApi by lazy { retrofit.create() }
    override val companies: CompaniesApi by lazy { retrofit.create() }
    override val feed: FeedApi by lazy { retrofit.create() }
    override val me: MeApi by lazy { retrofit.create() }
    override val notifications: NotificationsApi by lazy { retrofit.create() }
    override val outreach: OutreachApi by lazy { retrofit.create() }
    override val sessionControls: SessionControlsApi by lazy { retrofit.create() }
    override val sync: SyncApi by lazy { retrofit.create() }
    override val tools: ToolsApi by lazy { retrofit.create() }
    override val users: UsersApi by lazy { retrofit.create() }
    override val verifications: VerificationsApi by lazy { retrofit.create() }
    override val voiceSessions: VoiceSessionsApi by lazy { retrofit.create() }
    override val waitlist: WaitlistApi by lazy { retrofit.create() }
}
