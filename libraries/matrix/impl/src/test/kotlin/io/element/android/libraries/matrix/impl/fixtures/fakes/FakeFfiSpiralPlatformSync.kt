/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.fixtures.fakes

import org.matrix.rustcomponents.sdk.NoHandle
import org.matrix.rustcomponents.sdk.SpiralAgentsCore
import org.matrix.rustcomponents.sdk.SpiralFeedCore
import org.matrix.rustcomponents.sdk.SpiralPlatformSync

/** Records what it is told in [calls], in order, beside whatever else the test records there (the logout request). */
class FakeFfiSpiralPlatformSync(
    private val calls: MutableList<String> = mutableListOf(),
    private val feed: SpiralFeedCore = FakeFfiSpiralFeedCore(),
    private val agents: SpiralAgentsCore = FakeFfiSpiralAgentsCore(),
) : SpiralPlatformSync(NoHandle) {
    override fun start(inBackground: Boolean) {
        calls += if (inBackground) "start(background)" else "start"
    }

    override fun stop() {
        calls += "stop"
    }

    override fun setForeground(foreground: Boolean) {
        calls += "foreground($foreground)"
    }

    override fun setLanguage(language: String?) {
        calls += "language($language)"
    }

    override fun retryNow() {
        calls += "retry"
    }

    override fun feed(): SpiralFeedCore = feed

    override fun agents(): SpiralAgentsCore = agents

    override fun destroy() {
        calls += "destroy"
    }
}
