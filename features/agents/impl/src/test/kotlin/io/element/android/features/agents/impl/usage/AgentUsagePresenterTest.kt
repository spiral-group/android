/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.usage

import androidx.lifecycle.Lifecycle
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.rules.LimitPage
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentUsage
import io.element.android.libraries.architecture.AsyncData
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Instant

class AgentUsagePresenterTest {
    private val store = FakeAgentsStore()
    private val clock = FakeSystemClock(epochMillisResult = Instant.parse("2026-11-25T10:00:00Z").toEpochMilliseconds())

    @Test
    fun `the agent's use is shown while the page is, and worked out into the page`() = runTest {
        createAgentUsagePresenter().testOnScreen {
            assertThat(awaitLast().usage).isInstanceOf(AsyncData.Loading::class.java)
            assertThat(store.shown).containsExactly(AgentsResource.Usage(AN_AGENT_ID))
            val usage = anAgentUsage(usedPercent = 90.0)
            store.givenLoaded(AgentsResource.Usage(AN_AGENT_ID), usage)
            assertThat(awaitLast().usage).isEqualTo(AsyncData.Success(UsagePage(usage, LimitPage.of(usage))))
        }
    }

    @Test
    fun `a read that failed with nothing held offers Retry, which reads it again`() = runTest {
        store.givenRead(AgentsResource.Usage(AN_AGENT_ID), AgentsRead.Failed(AgentsError.Server(500)))
        createAgentUsagePresenter().testOnScreen {
            val failed = awaitLast()
            assertThat(failed.usage).isInstanceOf(AsyncData.Failure::class.java)
            failed.eventSink(AgentUsageEvent.Retry)
            awaitLast()
            assertThat(store.reread).containsExactly(AgentsResource.Usage(AN_AGENT_ID))
        }
    }

    @Test
    fun `the lines are worded from the clock, which moves while the page is open`() = runTest {
        createAgentUsagePresenter().testOnScreen {
            assertThat(awaitLast().now).isEqualTo(Instant.parse("2026-11-25T10:00:00Z"))
            clock.epochMillisResult = Instant.parse("2026-11-25T10:01:00Z").toEpochMilliseconds()
            delay(31_000)
            assertThat(awaitLast().now).isEqualTo(Instant.parse("2026-11-25T10:01:00Z"))
        }
    }

    private var last: AgentUsageState? = null

    private suspend fun AgentUsagePresenter.testOnScreen(block: suspend TurbineTestContext<AgentUsageState>.() -> Unit) {
        last = null
        testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED), block)
    }

    private suspend fun TurbineTestContext<AgentUsageState>.awaitLast(): AgentUsageState {
        delay(100)
        val state = try {
            expectMostRecentItem()
        } catch (_: AssertionError) {
            checkNotNull(last)
        }
        last = state
        return state
    }

    private fun createAgentUsagePresenter() = AgentUsagePresenter(
        agentId = AN_AGENT_ID,
        store = store,
        systemClock = clock,
    )
}
