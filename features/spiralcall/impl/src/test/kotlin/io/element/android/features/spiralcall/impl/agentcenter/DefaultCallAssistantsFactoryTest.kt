/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.impl.chattool.CallTranslationReaders
import io.element.android.features.spiralcall.impl.chattool.FakeListeningLanguages
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeToolsApi
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.tools.CallTranslationTool
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.spiral.agentcenter.FakeSpiralAgentCenters
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallAgents
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

/** What a call's assistants are given of the chat's «Call translation». */
@OptIn(ExperimentalCoroutinesApi::class)
class DefaultCallAssistantsFactoryTest {
    private var tool = CallTranslationTool(
        isEnabled = true,
        language = "uk",
        translatesIfNobodyDoes = false,
        toolId = null,
        agentId = null,
        isEditable = true,
    )
    private var isRoomRead = true
    private val askedFor = mutableListOf<Pair<AgentId?, String?>>()
    private val host = FakeCallAssistantsHost()

    @Test
    fun `the language the chat keeps is heard, read for the assistant picked in it and with what the phone keeps`() = runTest {
        assertThat(call().refreshTranslationFacts()).isTrue()
        runCurrent()
        assertThat(host.waitedFor).containsExactly("uk")
        assertThat(askedFor).containsExactly(AgentId.of("mine") to "pl")
    }

    @Test
    fun `off is an answer, whatever language it carries`() = runTest {
        tool = tool.copy(isEnabled = false)
        assertThat(call().refreshTranslationFacts()).isTrue()
        runCurrent()
        assertThat(host.waitedFor).isEmpty()
    }

    @Test
    fun `a chat that couldn't be read isn't off, and is asked again`() = runTest {
        val call = call()
        isRoomRead = false
        assertThat(call.refreshTranslationFacts()).isFalse()
        isRoomRead = true
        assertThat(call.refreshTranslationFacts()).isTrue()
        runCurrent()
        assertThat(host.waitedFor).containsExactly("uk")
    }

    private fun TestScope.call(): AgentCenterCall {
        lateinit var call: AgentCenterCall
        val rules = FakeRoomToolsRules(
            parseRoomToolsResult = { RoomToolsRead(A_ROOM_ID, persistentListOf()) },
            callTranslationResult = { _, agentId, language ->
                askedFor += agentId to language
                tool
            },
        )
        val offline = AgentPlatformResult.Failure(AgentPlatformError.Network("IOException", mayHaveBeenSent = false))
        val tools = FakeToolsApi(getRoomToolsResult = { if (isRoomRead) AgentPlatformResult.Success("the room".toResponseBody()) else offline })
        val factory = DefaultCallAssistantsFactory(
            agentCenters = { _, _, made ->
                call = made
                FakeAgentCenter()
            },
            centers = FakeSpiralAgentCenters(),
            rules = FakeSpiralCallAgents(),
            picks = { _, _ -> FakePickedAssistant("mine") },
            callTranslations = CallTranslationReaders(
                { FakeAgentPlatformClient(tools = tools) },
                rules,
                FakeListeningLanguages("pl"),
                testCoroutineDispatchers(),
            ),
            neighbours = FakeNeighbourLanguages(),
        )
        factory.of(FakeMatrixClient(), A_ROOM_ID, isWithAssistants = false)(host, backgroundScope).start()
        return call
    }
}
