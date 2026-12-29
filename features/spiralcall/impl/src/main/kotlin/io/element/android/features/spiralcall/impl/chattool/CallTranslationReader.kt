/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.chattool

import dev.zacsweers.metro.Inject
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformClientFactory
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.tools.CallTranslationTool
import io.element.android.libraries.agents.api.tools.RoomToolsRules
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.withContext
import timber.log.Timber

/** A chat's call translation as it was read, with the name the room's read has for its agent. */
data class ChatCallTranslation(val tool: CallTranslationTool, val agentName: String?)

/** Reads the call translation of a chat: the call's start and the chat's tools alike. */
@Inject
class CallTranslationReaders(
    private val platformClientFactory: AgentPlatformClientFactory,
    private val rules: RoomToolsRules,
    private val languages: ListeningLanguages,
    private val dispatchers: CoroutineDispatchers,
) {
    fun of(matrixClient: MatrixClient, roomId: RoomId) =
        CallTranslationReader(matrixClient.sessionId, roomId, platformClientFactory.create(matrixClient), rules, languages, dispatchers)
}

/**
 * What a chat's call translation is, read of the room and of this phone together (W8 § 11.5); what they come to is the SDK's to say. Either
 * one that couldn't be read is no answer: never «none».
 */
class CallTranslationReader(
    private val sessionId: SessionId,
    private val roomId: RoomId,
    private val client: AgentPlatformClient,
    private val rules: RoomToolsRules,
    private val languages: ListeningLanguages,
    private val dispatchers: CoroutineDispatchers,
) {
    /** [room] is null when either one couldn't be read. */
    data class Facts(val room: RoomToolsRead?, val listenLanguage: String?)

    /** The room now, by a request of its own: what the Agents tab holds of it may be from before. */
    suspend fun facts(): Facts {
        val kept = languages.read(sessionId, roomId)
        return Facts(room = if (kept.isSuccess) room() else null, listenLanguage = kept.getOrNull())
    }

    /** For [agentId], or whichever of the person's agents in the chat has it; null when it couldn't be read. */
    suspend fun read(agentId: AgentId?): ChatCallTranslation? {
        val facts = facts()
        val room = facts.room ?: return null
        val tool = rules.callTranslation(room, agentId, facts.listenLanguage)
        return ChatCallTranslation(tool, agentName = tool.agentId?.let(room::agent)?.displayName)
    }

    private suspend fun room(): RoomToolsRead? = when (val answer = client.tools.getRoomTools(roomId.value)) {
        is AgentPlatformResult.Success -> answer.value.use { body -> withContext(dispatchers.io) { runCatchingExceptions { body.string() } } }
            .getOrNull()
            ?.let(rules::parseRoomTools)
        is AgentPlatformResult.Failure -> null
    }.also { if (it == null) Timber.w("The chat's tools couldn't be read for its call translation") }
}
