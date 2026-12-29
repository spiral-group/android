/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.agentcenter

import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndTry
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndsClock
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndsSending
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndsStep
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndsStore
import io.element.android.libraries.matrix.api.spiral.agentcenter.SpiralOwedEnds
import io.element.android.libraries.matrix.impl.spiral.calls.toRustMs
import org.matrix.rustcomponents.sdk.SpiralOwedEndsClock
import org.matrix.rustcomponents.sdk.SpiralOwedEndsInterface
import org.matrix.rustcomponents.sdk.SpiralOwedEndsStep
import org.matrix.rustcomponents.sdk.SpiralOwedEndsStore
import org.matrix.rustcomponents.sdk.SpiralOwedEndsTry

/** Rust's `SpiralOwedEnds` with the app's types, case for case, and nothing else. */
internal class RustSpiralOwedEnds(
    private val ends: SpiralOwedEndsInterface,
    private val closeEnds: () -> Unit,
) : SpiralOwedEnds {
    override fun sending(sessionId: String, clock: OwedEndsClock): OwedEndsSending =
        ends.sending(sessionId, clock.toRust()).let { OwedEndsSending(it.ownTry.map(), it.step.map()) }

    override fun answered(endTry: OwedEndTry, status: Int, retryAfter: String?, clock: OwedEndsClock): OwedEndsStep =
        ends.answered(SpiralOwedEndsTry(endTry.sessionId, endTry.tryId.toULong()), status.toUShort(), retryAfter, clock.toRust()).map()

    override fun usedAgain(sessionId: String, clock: OwedEndsClock): OwedEndsStep = ends.usedAgain(sessionId, clock.toRust()).map()

    override fun wake(clock: OwedEndsClock): OwedEndsStep = ends.wake(clock.toRust()).map()

    override fun adding(clock: OwedEndsClock): OwedEndsStep = ends.adding(clock.toRust()).map()

    override fun added(status: Int, body: String, clock: OwedEndsClock): OwedEndsStep = ends.added(status.toUShort(), body, clock.toRust()).map()

    override fun look(clock: OwedEndsClock): OwedEndsStep = ends.look(clock.toRust()).map()

    override fun close() = closeEnds()
}

internal fun OwedEndsClock.toRust() = SpiralOwedEndsClock(nowMs = nowMs.toRustMs(), epochMs = epochMs)

internal fun SpiralOwedEndsStep.map() = OwedEndsStep(
    store = when (val store = store) {
        is SpiralOwedEndsStore.Write -> OwedEndsStore.Write(store.data)
        SpiralOwedEndsStore.Remove -> OwedEndsStore.Remove
        null -> null
    },
    sends = sends.map { it.map() },
    nextLookAtMs = nextLookAtMs?.toLong(),
)

private fun SpiralOwedEndsTry.map() = OwedEndTry(sessionId, tryId.toLong())
