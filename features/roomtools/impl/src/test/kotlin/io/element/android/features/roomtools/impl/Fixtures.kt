/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl

import androidx.lifecycle.Lifecycle
import app.cash.turbine.TurbineTestContext
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.RoomToolsAgent
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.CatalogLanguage
import io.element.android.libraries.agents.api.tools.RoomTool
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolAppliesToViewer
import io.element.android.libraries.agents.api.tools.ToolCatalog
import io.element.android.libraries.agents.api.tools.ToolMoment
import io.element.android.libraries.agents.api.tools.ToolParams
import io.element.android.libraries.agents.api.tools.ToolTrigger
import io.element.android.libraries.agents.api.tools.kind
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay

val AN_AGENT = AgentId.of("agent-1")
val AN_AGENT_USER = UserId("@assistant-nova:matrix.org")
val ANOTHER_AGENT = AgentId.of("agent-2")
val ANOTHER_AGENT_USER = UserId("@agent-juno:matrix.org")

fun anOwnTool(id: String, params: ToolParams, trigger: ToolTrigger = ToolTrigger.OnMessage(AudienceScope.Anyone)) = RoomTool(
    rowKey = id,
    id = id,
    kind = params.kind?.let(FakeRoomToolsRules::wireOf) ?: (params as ToolParams.Unknown).wireKind,
    triggerKind = if (trigger is ToolTrigger.OnVoiceCall) "on_voice_call" else "on_message",
    targetLanguage = (params as? ToolParams.Translate)?.targetLanguage ?: (params as? ToolParams.LiveTranslate)?.language,
    params = params,
    trigger = trigger,
    appliesToViewer = ToolAppliesToViewer.Yes,
    toolKind = params.kind,
    moment = if (trigger is ToolTrigger.OnVoiceCall) ToolMoment.Calls else ToolMoment.Messages,
)

/** As the safe slice has it: no id, no params, no trigger. [rowKey] is its place in the read. */
fun anOthersTool(kind: RoomToolKind?, wire: String = kind?.let(
    FakeRoomToolsRules::wireOf
) ?: "teleport", moment: ToolMoment? = ToolMoment.Messages, language: String? = null, rowKey: String = "$wire.0") =
    RoomTool(rowKey, null, wire, if (moment == ToolMoment.Calls) "on_voice_call" else "on_message", language, null, null, ToolAppliesToViewer.No, kind, moment)

fun anAgent(
    agentId: AgentId = AN_AGENT,
    matrixUserId: String = AN_AGENT_USER.value,
    name: String = "Nova",
    isMine: Boolean = true,
    owner: String? = null,
    tools: List<RoomTool> = emptyList(),
) = RoomToolsAgent(agentId, matrixUserId, name, owner, isMine, tools.toImmutableList())

fun aRead(vararg agents: RoomToolsAgent) = RoomToolsRead(A_ROOM_ID, agents.toList().toImmutableList())

fun aCatalog(vararg kinds: String, languages: List<String> = listOf("uk", "pt-BR"), aiConsentKinds: Set<RoomToolKind> = emptySet()) =
    ToolCatalog(kinds.toList(), languages.map { CatalogLanguage(it, it) }, languages.map { CatalogLanguage(it, it) }, aiConsentKinds)

/** A presenter on a started screen; [awaitLast] is its state once things settled. */
class OnScreen<S> {
    private var last: S? = null

    suspend fun test(presenter: Presenter<S>, block: suspend TurbineTestContext<S>.(OnScreen<S>) -> Unit) {
        last = null
        presenter.testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED)) { block(this@OnScreen) }
    }

    suspend fun awaitLast(context: TurbineTestContext<S>): S {
        delay(100)
        val state = try {
            context.expectMostRecentItem()
        } catch (_: AssertionError) {
            checkNotNull(last)
        }
        last = state
        return state
    }
}
