/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.api

import com.bumble.appyx.core.node.Node
import kotlinx.coroutines.flow.Flow

/**
 * AGENT-PLATFORM (1.0.5, iOS `75c427dfeb`): whether the flow [SessionVerificationEntryPoint] made is on a step a route from outside waits
 * for: the recovery key or the reset, where the person types or notes something down. Its chooser and a verification with another device
 * hold nothing, and close with the chat a route replaces.
 */
fun interface SessionVerificationKeptStep {
    fun isOnKeptStep(node: Node): Flow<Boolean>
}
