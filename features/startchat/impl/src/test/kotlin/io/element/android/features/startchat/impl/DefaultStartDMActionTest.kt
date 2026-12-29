/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalCoroutinesApi::class) // AGENT-PLATFORM

package io.element.android.features.startchat.impl

import androidx.compose.runtime.mutableStateOf
import com.google.common.truth.Truth.assertThat
import im.vector.app.features.analytics.plan.CreatedRoom
import io.element.android.features.enterprise.api.SessionEnterpriseService
import io.element.android.features.enterprise.test.FakeSessionEnterpriseService
import io.element.android.features.startchat.api.AgentChatNotGivenBackException // AGENT-PLATFORM
import io.element.android.features.startchat.api.ConfirmingStartDmWithMatrixUser
import io.element.android.libraries.agents.api.AgentsResource // AGENT-PLATFORM
import io.element.android.libraries.agents.api.OwnerDmMembership // AGENT-PLATFORM
import io.element.android.libraries.agents.api.OwnerDmReinvite // AGENT-PLATFORM
import io.element.android.libraries.agents.api.OwnerDmReinviteResult // AGENT-PLATFORM
import io.element.android.libraries.agents.api.model.AgentOwnership // AGENT-PLATFORM
import io.element.android.libraries.agents.test.AN_AGENT_ID // AGENT-PLATFORM
import io.element.android.libraries.agents.test.FakeAgentsStore // AGENT-PLATFORM
import io.element.android.libraries.agents.test.FakeOwnerDmReinvite // AGENT-PLATFORM
import io.element.android.libraries.agents.test.anAgentCard // AGENT-PLATFORM
import io.element.android.libraries.agents.test.anAgentDetail // AGENT-PLATFORM
import io.element.android.libraries.agents.test.anAgentPage // AGENT-PLATFORM
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.encryption.identity.IdentityState
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.encryption.FakeEncryptionService
import io.element.android.libraries.matrix.ui.components.aMatrixUser
import io.element.android.libraries.spiral.strings.SpiralStrings // AGENT-PLATFORM
import io.element.android.services.analytics.api.AnalyticsService
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import kotlinx.coroutines.ExperimentalCoroutinesApi // AGENT-PLATFORM
import kotlinx.coroutines.awaitCancellation // AGENT-PLATFORM
import kotlinx.coroutines.delay // AGENT-PLATFORM
import kotlinx.coroutines.test.currentTime // AGENT-PLATFORM
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource // AGENT-PLATFORM
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds // AGENT-PLATFORM
import kotlin.time.TimeSource // AGENT-PLATFORM
import im.vector.app.features.analytics.plan.CreatedRoom.JoinRule as AnalyticsJoinRule

class DefaultStartDMActionTest {
    @Test
    fun `when dm is found, assert state is updated with given room id`() = runTest {
        val matrixClient = FakeMatrixClient().apply {
            givenFindDmResult(Result.success(A_ROOM_ID))
        }
        val analyticsService = FakeAnalyticsService()
        val action = createStartDMAction(matrixClient, analyticsService)
        val state = mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized)
        action.execute(aMatrixUser(), true, state)
        assertThat(state.value).isEqualTo(AsyncAction.Success(A_ROOM_ID))
        assertThat(analyticsService.capturedEvents).isEmpty()
    }

    @Test
    fun `when finding the dm fails, assert state is updated with given error`() = runTest {
        val matrixClient = FakeMatrixClient().apply {
            givenFindDmResult(Result.failure(AN_EXCEPTION))
        }
        val analyticsService = FakeAnalyticsService()
        val action = createStartDMAction(matrixClient, analyticsService)
        val state = mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized)
        action.execute(aMatrixUser(), true, state)
        assertThat(state.value).isEqualTo(AsyncAction.Failure(AN_EXCEPTION))
        assertThat(analyticsService.capturedEvents).isEmpty()
    }

    @Test
    fun `when dm is not found, assert dm is created, state is updated with given room id and analytics get called`() = runTest {
        val matrixClient = FakeMatrixClient().apply {
            givenFindDmResult(Result.success(null))
            givenCreateDmResult(Result.success(A_ROOM_ID))
        }
        val analyticsService = FakeAnalyticsService()
        val action = createStartDMAction(matrixClient, analyticsService)
        val state = mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized)
        action.execute(aMatrixUser(), true, state)
        assertThat(state.value).isEqualTo(AsyncAction.Success(A_ROOM_ID))
        assertThat(analyticsService.capturedEvents).containsExactly(CreatedRoom(isDM = true, joinRule = AnalyticsJoinRule.Invite))
    }

    @Test
    fun `when dm is not found, and createIfDmDoesNotExist is false, assert dm is not created and state is updated to confirmation state`() = runTest {
        val encryptionService = FakeEncryptionService(
            getUserIdentityResult = { Result.success(null) }
        )
        val matrixClient = FakeMatrixClient(
            encryptionService = encryptionService
        ).apply {
            givenFindDmResult(Result.success(null))
            givenCreateDmResult(Result.success(A_ROOM_ID))
        }
        val analyticsService = FakeAnalyticsService()
        val action = createStartDMAction(matrixClient, analyticsService)
        val state = mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized)
        val matrixUser = aMatrixUser()
        action.execute(matrixUser, false, state)
        assertThat(state.value).isEqualTo(ConfirmingStartDmWithMatrixUser(matrixUser, isUserIdentityUnknown = true))
        assertThat(analyticsService.capturedEvents).isEmpty()
    }

    @Test
    fun `when dm creation fails, assert state is updated with given error`() = runTest {
        val matrixClient = FakeMatrixClient().apply {
            givenFindDmResult(Result.success(null))
            givenCreateDmResult(Result.failure(AN_EXCEPTION))
        }
        val analyticsService = FakeAnalyticsService()
        val action = createStartDMAction(matrixClient, analyticsService)
        val state = mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized)
        action.execute(aMatrixUser(), true, state)
        assertThat(state.value).isEqualTo(AsyncAction.Failure(AN_EXCEPTION))
        assertThat(analyticsService.capturedEvents).isEmpty()
    }

    @Test
    fun `when user identity fetched and identity unknown`() = runTest {
        val getUserIdentityResult = lambdaRecorder<UserId, Result<IdentityState?>> { _ -> Result.success(null) }
        val encryptionService = FakeEncryptionService(getUserIdentityResult = getUserIdentityResult)
        val matrixClient = FakeMatrixClient(encryptionService = encryptionService).apply {
            givenFindDmResult(Result.success(null))
        }

        val action = createStartDMAction(
            matrixClient = matrixClient,
        )
        val state = mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized)

        action.execute(aMatrixUser(), false, state)

        getUserIdentityResult.assertions().isCalledOnce()
        assertThat(state.value).isEqualTo(ConfirmingStartDmWithMatrixUser(aMatrixUser(), isUserIdentityUnknown = true))
    }

    @Test
    fun `when SessionEnterpriseService disables encryption the DM is created without encryption`() = runTest {
        val createDmLambda = lambdaRecorder<UserId, Boolean, Result<RoomId>> { _, _ -> Result.success(A_ROOM_ID) }
        val matrixClient = FakeMatrixClient().apply {
            givenFindDmResult(Result.success(null))
            createDmResult = createDmLambda
        }

        val action = createStartDMAction(
            matrixClient = matrixClient,
            sessionEnterpriseService = FakeSessionEnterpriseService(isEncryptionDisabledResult = { true })
        )
        val state = mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized)

        val matrixUser = aMatrixUser()
        action.execute(matrixUser = matrixUser, createIfDmDoesNotExist = true, actionState = state)

        createDmLambda.assertions().isCalledOnce().with(
            value(matrixUser.userId),
            // isEncrypted should be false because encryption is disabled
            value(false),
        )

        assertThat(state.value).isEqualTo(AsyncAction.Success(A_ROOM_ID))
    }

    @Test // AGENT-PLATFORM
    fun `an agent's chat is found, or never created`() = runTest {
        val agent = aMatrixUser(id = "@assistant-ann:spiral.md")
        for ((chat, expected) in listOf(
            AgentChat.Found(A_ROOM_ID) to AsyncAction.Success(A_ROOM_ID),
            AgentChat.NeverCreated to null,
        )) {
            val matrixClient = FakeMatrixClient().apply {
                givenFindDmResult(Result.success(null))
                createDmResult = { _, _ -> error("An agent's chat is never created") }
            }
            val state = mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized)
            createStartDMAction(matrixClient, agentChats = { _, _ -> chat }).execute(agent, createIfDmDoesNotExist = true, actionState = state)
            if (expected != null) {
                assertThat(state.value).isEqualTo(expected)
            } else {
                assertThat((state.value as AsyncAction.Failure).error).isInstanceOf(AgentChatNotCreatedException::class.java)
            }
        }
    }

    @Test // AGENT-PLATFORM
    fun `the person's own agent without its chat has the platform give it back, and creates none`() = runTest {
        val agent = aMatrixUser(id = "@assistant-ann:spiral.md")
        val matrixClient = FakeMatrixClient().apply { createDmResult = { _, _ -> error("An agent's chat is never created") } }
        val reinvite = FakeOwnerDmReinvite(result = { OwnerDmReinviteResult.Room(A_ROOM_ID, OwnerDmMembership.Invited) })
        val state = mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized)
        createStartDMAction(matrixClient, agentChats = { _, _ -> AgentChat.Own(AN_AGENT_ID) }, ownerDmReinvite = reinvite)
            .execute(agent, createIfDmDoesNotExist = false, actionState = state)
        assertThat(reinvite.asked).containsExactly(AN_AGENT_ID)
        // Message opens the room, which has to be on the device: the invite is waited for
        assertThat(reinvite.waitsForAnInvite).containsExactly(true)
        assertThat(state.value).isEqualTo(AsyncAction.Success(A_ROOM_ID))
    }

    @Test // AGENT-PLATFORM
    fun `an own agent's chat the platform didn't give back fails with iOS's words`() = runTest {
        val words = SpiralStrings.screen_feed_author_chat_agent_paused
        val state = mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized)
        createStartDMAction(
            agentChats = { _, _ -> AgentChat.Own(AN_AGENT_ID) },
            ownerDmReinvite = FakeOwnerDmReinvite(result = { OwnerDmReinviteResult.Failed(words, canRetry = false) }),
        ).execute(aMatrixUser(id = "@assistant-ann:spiral.md"), createIfDmDoesNotExist = false, actionState = state)
        val error = (state.value as AsyncAction.Failure).error
        assertThat((error as AgentChatNotGivenBackException).messageResId).isEqualTo(words)
        assertThat(error.canRetry).isFalse()
    }

    @Test // AGENT-PLATFORM
    fun `a profile's Message to the person's own agent that can't reach them opens the chat the platform gives back, not another one`() =
        runTest {
            val agent = aMatrixUser(id = "@assistant-ann:spiral.md")
            val ownerDm = RoomId("!owner-dm:spiral.md")
            val matrixClient = FakeMatrixClient().apply {
                // Another DM with the agent the person is joined to
                givenFindDmResult(Result.success(A_ROOM_ID))
                createDmResult = { _, _ -> error("An agent's chat is never created") }
            }
            val reinvite = FakeOwnerDmReinvite(result = { OwnerDmReinviteResult.Room(ownerDm, OwnerDmMembership.Invited) })
            val state = mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized)
            createStartDMAction(matrixClient, agentChats = DefaultAgentChats(matrixClient, anUnreachableOwnAgent(agent.userId)), ownerDmReinvite = reinvite)
                .execute(agent, createIfDmDoesNotExist = true, actionState = state)
            assertThat(reinvite.asked).containsExactly(AN_AGENT_ID)
            assertThat(state.value).isEqualTo(AsyncAction.Success(ownerDm))
        }

    @Test // AGENT-PLATFORM
    fun `a failed re-invite of the person's own agent that can't reach them opens nothing, and says whether to retry`() = runTest {
        val agent = aMatrixUser(id = "@assistant-ann:spiral.md")
        val words = SpiralStrings.screen_feed_author_chat_failed
        val matrixClient = FakeMatrixClient().apply { givenFindDmResult(Result.success(A_ROOM_ID)) }
        val state = mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized)
        createStartDMAction(
            matrixClient,
            agentChats = DefaultAgentChats(matrixClient, anUnreachableOwnAgent(agent.userId)),
            ownerDmReinvite = FakeOwnerDmReinvite(result = { OwnerDmReinviteResult.Failed(words, canRetry = true) }),
        ).execute(agent, createIfDmDoesNotExist = true, actionState = state)
        val error = (state.value as AsyncAction.Failure).error
        assertThat((error as AgentChatNotGivenBackException).messageResId).isEqualTo(words)
        assertThat(error.canRetry).isTrue()
    }

    @Test // AGENT-PLATFORM
    fun `Message on an agent has one 15 second deadline for all its waits and the re-invite, then says the chat couldn't open`() = runTest {
        val shares = mutableListOf<Long>()
        val state = mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized)
        val reinvite = FakeOwnerDmReinvite(result = { awaitCancellation() })
        createStartDMAction(
            agentChats = { _, deadline ->
                // A stage gets half the time left
                shares += deadline.stageWait.inWholeMilliseconds
                delay(deadline.stageWait)
                shares += deadline.stageWait.inWholeMilliseconds
                AgentChat.Own(AN_AGENT_ID)
            },
            ownerDmReinvite = reinvite,
            timeSource = testTimeSource,
        ).execute(aMatrixUser(id = "@assistant-ann:spiral.md"), createIfDmDoesNotExist = true, actionState = state)
        assertThat(shares).containsExactly(7_500L, 3_750L).inOrder()
        assertThat(currentTime).isEqualTo(15_000)
        assertThat(reinvite.asked).containsExactly(AN_AGENT_ID)
        // The re-invite's room wait is its share too, so that one that succeeds in time opens its room
        assertThat(reinvite.roomWaits).containsExactly(3_750.milliseconds)
        val error = (state.value as AsyncAction.Failure).error as AgentChatNotGivenBackException
        assertThat(error.messageResId).isEqualTo(SpiralStrings.screen_feed_author_chat_failed)
        assertThat(error.canRetry).isTrue()
    }

    private fun anUnreachableOwnAgent(userId: UserId) = FakeAgentsStore().apply {
        givenOwnership(userId, AgentOwnership.Own(anAgentCard(userId = userId)))
        givenLoaded(AgentsResource.Agent(AN_AGENT_ID), anAgentPage(detail = anAgentDetail(isOwnerDmReachable = false)))
    }

    @Test // AGENT-PLATFORM
    fun `someone else's agent is messaged as a person is`() = runTest {
        val matrixClient = FakeMatrixClient().apply {
            givenFindDmResult(Result.success(null))
            givenCreateDmResult(Result.success(A_ROOM_ID))
        }
        val state = mutableStateOf<AsyncAction<RoomId>>(AsyncAction.Uninitialized)
        createStartDMAction(matrixClient, agentChats = { _, _ -> AgentChat.NotOurs })
            .execute(aMatrixUser(id = "@agent-bob:other.org"), createIfDmDoesNotExist = true, actionState = state)
        assertThat(state.value).isEqualTo(AsyncAction.Success(A_ROOM_ID))
    }

    private fun createStartDMAction(
        matrixClient: MatrixClient = FakeMatrixClient(),
        analyticsService: AnalyticsService = FakeAnalyticsService(),
        sessionEnterpriseService: SessionEnterpriseService = FakeSessionEnterpriseService(isEncryptionDisabledResult = { false }),
        agentChats: AgentChats = AgentChats { _, _ -> error("Not an agent") }, // AGENT-PLATFORM
        ownerDmReinvite: OwnerDmReinvite = FakeOwnerDmReinvite(), // AGENT-PLATFORM
        timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic, // AGENT-PLATFORM
    ): DefaultStartDMAction {
        return DefaultStartDMAction(
            matrixClient = matrixClient,
            analyticsService = analyticsService,
            sessionEnterpriseService = sessionEnterpriseService,
            agentChatLookup = DefaultAgentChatLookup(agentChats, ownerDmReinvite, timeSource), // AGENT-PLATFORM
        )
    }
}
