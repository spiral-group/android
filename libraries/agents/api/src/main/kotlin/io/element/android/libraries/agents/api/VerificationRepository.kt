/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api

import io.element.android.libraries.agents.api.model.AgentVerification
import io.element.android.libraries.agents.api.model.VerificationId

interface VerificationRepository {
    suspend fun fetch(id: VerificationId): AgentsResult<AgentVerification>

    /** Says the owner compared the emojis. Only for a tap on that, with the seven on screen. */
    suspend fun confirm(id: VerificationId): AgentsResult<AgentVerification>

    suspend fun reject(id: VerificationId): AgentsResult<AgentVerification>
}
