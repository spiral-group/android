/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.chattool

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeToolsApi
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.RoomToolsAgent
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.tools.CallTranslationTool
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

/** The chat and the phone read together: what each contributes, and that neither one's silence is «off». */
class CallTranslationReaderTest {
    private val languages = FakeListeningLanguages("pl")
    private var answer: () -> AgentPlatformResult<ResponseBody> = { AgentPlatformResult.Success("the room".toResponseBody()) }
    private val askedRooms = mutableListOf<String>()

    @Test
    fun `Rust is asked with the room, the assistant and the phone's language, and its agent is named by the room`() = runTest {
        val read = checkNotNull(reader().read(FIRST))
        // Rust found it on the other one of mine
        assertThat(read.tool.language).isEqualTo("agent-1 pl")
        assertThat(read.agentName).isEqualTo("Juno")
        assertThat(askedRooms).containsExactly(A_ROOM_ID.value)
    }

    @Test
    fun `a phone that can't be read is no answer, and the chat isn't even asked`() = runTest {
        languages.isBroken = true
        assertThat(reader().read(FIRST)).isNull()
        assertThat(reader().facts()).isEqualTo(CallTranslationReader.Facts(room = null, listenLanguage = null))
        assertThat(askedRooms).isEmpty()
    }

    @Test
    fun `a body that isn't the room's read is no answer, nor is a refused or a lost request`() = runTest {
        answer = { AgentPlatformResult.Success("<html>a proxy's</html>".toResponseBody()) }
        assertThat(reader().read(FIRST)).isNull()
        answer = { AgentPlatformResult.Failure(AgentPlatformError.Http(500)) }
        assertThat(reader().read(FIRST)).isNull()
        answer = { AgentPlatformResult.Failure(AgentPlatformError.Network("IOException", mayHaveBeenSent = true)) }
        assertThat(reader().read(FIRST)).isNull()
        // What the phone keeps is still told, for a store to say to Rust beside the room it has no word of
        assertThat(reader().facts()).isEqualTo(CallTranslationReader.Facts(room = null, listenLanguage = "pl"))
    }

    private fun TestScope.reader() = CallTranslationReader(
        sessionId = A_SESSION_ID,
        roomId = A_ROOM_ID,
        client = FakeAgentPlatformClient(
            tools = FakeToolsApi(getRoomToolsResult = {
                askedRooms += it
                answer()
            })
        ),
        rules = FakeRoomToolsRules(
            parseRoomToolsResult = { body -> ROOM.takeIf { body == "the room" } },
            callTranslationResult = { _, agentId, language ->
                CallTranslationTool(true, "${agentId?.value} $language", translatesIfNobodyDoes = true, toolId = "t", agentId = SECOND, isEditable = true)
            },
        ),
        languages = languages,
        dispatchers = testCoroutineDispatchers(),
    )

    private companion object {
        val FIRST = AgentId.of("agent-1")
        val SECOND = AgentId.of("agent-2")
        val ROOM = RoomToolsRead(
            A_ROOM_ID,
            persistentListOf(
                RoomToolsAgent(FIRST, "@assistant-1:spiral.test", "Nova", null, isMine = true, tools = persistentListOf()),
                RoomToolsAgent(SECOND, "@assistant-2:spiral.test", "Juno", null, isMine = true, tools = persistentListOf()),
            ),
        )
    }
}
