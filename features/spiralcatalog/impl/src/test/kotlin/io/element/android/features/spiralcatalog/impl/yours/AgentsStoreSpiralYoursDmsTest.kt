/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.yours

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.agents.test.anAgentDetail
import io.element.android.libraries.agents.test.anAgentPage
import io.element.android.libraries.agents.test.anAgentSpace
import io.element.android.libraries.agents.test.someAgentSpaces
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * I7 row 22, the DMs «Yours» reads (§ 1.5): the DM of each of the person's own agents, as their read models name it, the way I6's «Change»
 * reads them. A read that fails is a failure, so «Yours» shows Failed and Retry, never «nothing yet».
 */
class AgentsStoreSpiralYoursDmsTest {
    private val ann = anAgentCard(id = AgentId.of("01933f2a-7c2e-7b44-9a51-3f1e2d4c5b01"), userId = UserId("@assistant-ann:server.org"))
    private val bob = anAgentCard(id = AgentId.of("01933f2a-7c2e-7b44-9a51-3f1e2d4c5b02"), userId = UserId("@assistant-bob:server.org"))
    private val company = anAgentCard(id = AgentId.of("01933f2a-7c2e-7b44-9a51-3f1e2d4c5b03"), userId = UserId("@assistant-co:server.org"))
    private val annDm = RoomId("!ann-dm:server.org")
    private val companyDm = RoomId("!co-dm:server.org")

    @Test
    fun `the DMs are those of the person's own agents that have one`() = runTest {
        val store = FakeAgentsStore()
        store.givenLoaded(
            AgentsResource.Spaces,
            someAgentSpaces(listOf(anAgentSpace(agents = listOf(ann, bob)), anAgentSpace(id = "work", isPersonal = false, agents = listOf(company)))),
        )
        store.givenLoaded(AgentsResource.Agent(ann.id), anAgentPage(anAgentDetail(id = ann.id, userId = ann.userId, ownerDmRoomId = annDm)))
        store.givenLoaded(AgentsResource.Agent(bob.id), anAgentPage(anAgentDetail(id = bob.id, userId = bob.userId, ownerDmRoomId = null)))
        store.givenLoaded(AgentsResource.Agent(company.id), anAgentPage(anAgentDetail(id = company.id, userId = company.userId, ownerDmRoomId = companyDm)))

        assertThat(AgentsStoreSpiralYoursDms(store).read().getOrThrow()).containsExactly(annDm)
    }

    @Test
    fun `agents that can't be read are a failure, never no DMs`() = runTest {
        val store = FakeAgentsStore()
        store.givenRead(AgentsResource.Spaces, AgentsRead.Failed(AgentsError.Transport))

        assertThat(AgentsStoreSpiralYoursDms(store).read().isFailure).isTrue()
    }
}
