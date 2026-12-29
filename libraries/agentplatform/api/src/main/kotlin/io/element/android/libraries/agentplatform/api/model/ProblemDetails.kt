/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api.model

import io.element.android.libraries.agentplatform.api.AgentPlatformProblemType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Instant

/**
 * The body of every error answer (RFC 7807, `application/problem+json`). Branch on [problemType]; [detail] is written for people
 * and must not be logged.
 *
 * Written by hand, with everything optional: an answer that carries only a `type` still says what went wrong.
 */
@Serializable
data class ProblemDetails(
    val type: String? = null,
    val title: String? = null,
    val status: Int? = null,
    val detail: String? = null,
    val instance: String? = null,
    /** With `/errors/lookup-batch-too-large`: the most hashes one lookup may carry. */
    @SerialName("max_batch")
    val maxBatch: Int? = null,
    /** With `/errors/voice-session-active`: the session to join. */
    @SerialName("existing_session_id")
    val existingSessionId: String? = null,
    /** With `/errors/translation-paused`: when the pause lifts. */
    @SerialName("pause_until")
    val pauseUntil: Instant? = null,
    /** With `/errors/translation-paused`: `translation_paused`, `ai_limit` or `call_cap`. */
    val reason: String? = null,
    /** With `/errors/recording-covered`: the assistant that records the call. */
    @SerialName("recording_agent")
    val recordingAgent: String? = null,
    /** With `/errors/recording-covered`: that assistant's owner. */
    @SerialName("recording_owner")
    val recordingOwner: String? = null,
    /** With `/errors/lookup-quota-reached`: how many hashes may still be sent today. */
    val remaining: Int? = null,
    /** With `/errors/lookup-quota-reached`: when the day's quota starts again (the next UTC midnight). */
    @SerialName("resets_at")
    val resetsAt: Instant? = null,
    /** With `/errors/translation-intent-unavailable`: `group`, `voice_room`, `owner_dm` or `visitor_dm`. */
    @SerialName("room_kind")
    val roomKind: String? = null,
    /** With `/errors/feed-rules-not-accepted`: the version of the rules to accept. */
    @SerialName("rules_version")
    val rulesVersion: String? = null,
) {
    val problemType: AgentPlatformProblemType? get() = type?.let(AgentPlatformProblemType::from)
}
