/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api

import io.element.android.libraries.agentplatform.api.model.AgentCardResponse

/** Of a personal space's agents, the person's assistants, whatever their state. */
val AgentCardResponse.isOwnAssistant: Boolean get() = kind == "personal_assistant"

/**
 * Whose they are doesn't hang on whether a screen can draw them: read of the answer itself, by whoever asked for it. As they are: what an ID
 * is, is Rust's to say.
 */
fun List<AgentCardResponse>.ownAssistantIds(): List<String> = filter { it.isOwnAssistant }.map { it.matrixUserId }
