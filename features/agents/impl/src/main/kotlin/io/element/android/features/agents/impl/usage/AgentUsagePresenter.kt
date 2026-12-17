/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.usage

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentUsage
import io.element.android.libraries.agents.api.rules.LimitPage
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.architecture.Presenter
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@AssistedInject
class AgentUsagePresenter(
    @Assisted private val agentId: AgentId,
    private val store: AgentsStore,
    private val systemClock: SystemClock,
) : Presenter<AgentUsageState> {
    @AssistedFactory
    fun interface Factory {
        fun create(agentId: AgentId): AgentUsagePresenter
    }

    @Composable
    override fun present(): AgentUsageState {
        val coroutineScope = rememberCoroutineScope()
        val resource = remember { AgentsResource.Usage(agentId) }
        val read by store.collectShown(resource)
        val line by store.syncLine.collectAsState()
        // "Today" turns into a date while the page is open
        val now by produceState(initialValue = now()) {
            while (true) {
                delay(NOW_TICK)
                value = now()
            }
        }
        val usage = remember(read) { read.toUsage() }

        fun handleEvent(event: AgentUsageEvent) {
            when (event) {
                AgentUsageEvent.Retry -> coroutineScope.launch { store.reread(resource) }
            }
        }

        return AgentUsageState(
            usage = usage,
            now = now,
            line = line,
            eventSink = ::handleEvent,
        )
    }

    private fun now(): Instant = Instant.fromEpochMilliseconds(systemClock.epochMillis())
}

private fun AgentsRead<AgentUsage>.toUsage(): AsyncData<UsagePage> = when (this) {
    AgentsRead.Loading -> AsyncData.Loading()
    // Only when nothing is held: a failed reread keeps the page
    is AgentsRead.Failed -> AsyncData.Failure(IllegalStateException("The agent's AI use couldn't be read"))
    is AgentsRead.Loaded -> AsyncData.Success(UsagePage(value, LimitPage.of(value)))
}

private val NOW_TICK = 30.seconds
