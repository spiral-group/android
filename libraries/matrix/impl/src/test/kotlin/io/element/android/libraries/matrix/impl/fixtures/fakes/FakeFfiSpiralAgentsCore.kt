/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.fixtures.fakes

import org.matrix.rustcomponents.sdk.NoHandle
import org.matrix.rustcomponents.sdk.SpiralAgentsAnswerWriter
import org.matrix.rustcomponents.sdk.SpiralAgentsCore
import org.matrix.rustcomponents.sdk.SpiralAgentsOutcome
import org.matrix.rustcomponents.sdk.SpiralAgentsResource
import org.matrix.rustcomponents.sdk.SpiralReadState
import org.matrix.rustcomponents.sdk.SpiralVerdict

/** Records the steps it is asked for in [calls]; a finish writes [verdict] through its writer. */
class FakeFfiSpiralAgentsCore(
    val calls: MutableList<String> = mutableListOf(),
    var verdict: SpiralVerdict = SpiralVerdict(write = true, writeNeedsAction = false, gone = false),
    var readState: SpiralReadState = SpiralReadState.Loading,
) : SpiralAgentsCore(NoHandle) {
    override fun forget() {
        calls += "forget"
    }

    override fun finish(ticket: ULong, outcome: SpiralAgentsOutcome, hasNeedsAction: Boolean, writer: SpiralAgentsAnswerWriter) {
        calls += "finish($ticket, $outcome, $hasNeedsAction)"
        writer.write(verdict)
    }

    override fun retryDue(ticket: ULong) {
        calls += "retryDue($ticket)"
    }

    override fun show(resource: SpiralAgentsResource, owner: ULong) {
        calls += "show($resource, $owner)"
    }

    override fun readState(resource: SpiralAgentsResource): SpiralReadState = readState
}
