/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.platform

import io.element.android.libraries.agents.api.core.AgentsCore
import io.element.android.libraries.agents.api.core.AgentsCoreRead
import io.element.android.libraries.agents.api.core.AgentsCoreView
import io.element.android.libraries.agents.api.core.AgentsResourceKey
import io.element.android.libraries.agents.api.core.AgentsRetryTicket
import io.element.android.libraries.agents.api.core.AgentsTicket
import io.element.android.libraries.agents.api.core.FailureCode
import io.element.android.libraries.agents.api.core.OwnEditVerdict
import io.element.android.libraries.agents.api.core.ReadOutcome
import io.element.android.libraries.agents.api.core.ReadVerdict
import io.element.android.libraries.platformsync.api.SyncLine
import org.matrix.rustcomponents.sdk.SpiralAgentsAnswerWriter
import org.matrix.rustcomponents.sdk.SpiralAgentsCoreInterface
import org.matrix.rustcomponents.sdk.SpiralAgentsListener
import org.matrix.rustcomponents.sdk.SpiralAgentsViewValue
import org.matrix.rustcomponents.sdk.SpiralConsentWriter
import org.matrix.rustcomponents.sdk.SpiralOwnEdit
import org.matrix.rustcomponents.sdk.SpiralOwnEditWriter
import org.matrix.rustcomponents.sdk.SpiralReadState
import org.matrix.rustcomponents.sdk.SpiralVerdict
import timber.log.Timber

/**
 * The Agents tab's core is the SDK's (R1): each call is one step of it. Its read and retry tickets are `u64` there and [AgentsTicket] and
 * [AgentsRetryTicket] here, never mixed. A writer runs inside the step, so it must not throw: a failure is logged and the step goes on.
 */
internal class RustAgentsCore(
    private val core: SpiralAgentsCoreInterface,
) : AgentsCore {
    override fun status(): SyncLine? = core.status()?.toLine()

    override fun watch(view: AgentsCoreView, onChange: () -> Unit): AutoCloseable {
        val listener = object : SpiralAgentsListener {
            override fun onUpdate(value: SpiralAgentsViewValue) = onChange()
        }
        return core.subscribe(view.toSpiral(), listener).closing()
    }

    override fun read(resource: AgentsResourceKey): AgentsCoreRead = when (core.readState(resource.toSpiral())) {
        SpiralReadState.Loading -> AgentsCoreRead.Loading
        SpiralReadState.Loaded -> AgentsCoreRead.Loaded
        is SpiralReadState.Failed -> AgentsCoreRead.Failed
    }

    override fun failure(resource: AgentsResourceKey): FailureCode? = core.failure(resource.toSpiral())?.let(::FailureCode)

    override fun isReading(resource: AgentsResourceKey): Boolean = core.isReading(resource.toSpiral())

    override fun isStale(resource: AgentsResourceKey): Boolean = core.isStale(resource.toSpiral())

    override fun show(resource: AgentsResourceKey, owner: Long) = core.show(resource.toSpiral(), owner.toULong())

    override fun stopShowing(resource: AgentsResourceKey, owner: Long) = core.stopShowing(resource.toSpiral(), owner.toULong())

    override fun refresh(resource: AgentsResourceKey) = core.refresh(resource.toSpiral())

    override fun reread(resource: AgentsResourceKey) = core.reread(resource.toSpiral())

    override fun setRows(resource: AgentsResourceKey, rows: Int) = core.setRows(resource.toSpiral(), rows.coerceAtLeast(0).toUInt())

    override fun ownEdit(agentId: String, hasCard: Boolean, write: (OwnEditVerdict) -> Unit) {
        val writer = object : SpiralOwnEditWriter {
            override fun write(edit: SpiralOwnEdit) = inStep { write(OwnEditVerdict(writeAgent = edit.writeAgent, writeCard = edit.writeCard)) }
        }
        core.ownEdit(agentId, hasCard, writer)
    }

    override fun consentWritten(write: () -> Unit) {
        val writer = object : SpiralConsentWriter {
            override fun write() = inStep(write)
        }
        core.consentWritten(writer)
    }

    override fun consentWriteFailed() = core.consentWriteFailed()

    override fun finish(ticket: AgentsTicket, outcome: ReadOutcome, hasNeedsAction: Boolean, write: (ReadVerdict) -> Unit) {
        val writer = object : SpiralAgentsAnswerWriter {
            override fun write(verdict: SpiralVerdict) = inStep {
                write(ReadVerdict(write = verdict.write, writeNeedsAction = verdict.writeNeedsAction, isGone = verdict.gone))
            }
        }
        core.finish(ticket.value.toULong(), outcome.toSpiral(), hasNeedsAction, writer)
    }

    override fun retryDue(ticket: AgentsRetryTicket) = core.retryDue(ticket.value.toULong())

    private inline fun inStep(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            // The class only: a message can quote what was read.
            Timber.tag("SpiralPlatform").e("A write inside the Agents tab's step broke: ${e.javaClass.simpleName}")
        }
    }
}
