/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.api

import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.architecture.FeatureEntryPoint
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.flow.Flow

/**
 * A chat's «Call translation» (ADR-0094 D9, W8 § 11.5), one of the chat's tools with a page of its own: the language the person hears its
 * calls in, and whether their assistant translates when nobody does. Whether it is offered is the agent's catalogue's word.
 */
interface CallTranslationToolEntryPoint : FeatureEntryPoint {
    /** It navigates up when it is left. */
    fun createNode(parentNode: Node, buildContext: BuildContext, params: Params): Node

    /** For [agentId], one of the person's agents in [roomId]; one of theirs there that has the tool armed comes first. */
    data class Params(val agentId: AgentId, val roomId: RoomId) : NodeInputs
}

/** The language the person hears one chat's calls in, which only this phone keeps. */
fun interface ListeningLanguage {
    /** Each one kept; null while there is none. Nothing while it can't be read. */
    fun follow(roomId: RoomId): Flow<String?>
}
