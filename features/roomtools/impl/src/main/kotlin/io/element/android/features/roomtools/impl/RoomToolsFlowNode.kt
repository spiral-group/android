/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl

import android.os.Parcelable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.bumble.appyx.core.lifecycle.subscribe
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.navmodel.backstack.operation.push
import com.bumble.appyx.navmodel.backstack.operation.replace
import com.bumble.appyx.navmodel.backstack.operation.singleTop
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.aiconsent.api.AiConsentEntryPoint
import io.element.android.features.roomtools.api.RoomToolsEntryPoint
import io.element.android.features.roomtools.api.RoomToolsTarget
import io.element.android.features.roomtools.api.words.kindTitleRes
import io.element.android.features.roomtools.impl.addagent.AddAgentNode
import io.element.android.features.roomtools.impl.common.ToolsRoom
import io.element.android.features.roomtools.impl.common.publishRoomAgents
import io.element.android.features.roomtools.impl.detail.ToolDetailNode
import io.element.android.features.roomtools.impl.form.FormEdit
import io.element.android.features.roomtools.impl.form.ToolFormNode
import io.element.android.features.roomtools.impl.kinds.ToolKindsNode
import io.element.android.features.roomtools.impl.pickers.LanguagePickerNode
import io.element.android.features.roomtools.impl.pickers.MemberPickerNode
import io.element.android.features.roomtools.impl.sheet.ToolsSheetNode
import io.element.android.features.spiralcall.api.CallTranslationToolEntryPoint
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.architecture.BackstackView
import io.element.android.libraries.architecture.BaseFlowNode
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.childNode
import io.element.android.libraries.architecture.createNode
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import kotlinx.coroutines.launch
import kotlinx.parcelize.Parcelize

/**
 * The chat's tools as a back stack over the room (W6 § 12: Element has no sheet with a stack of its own). Targets hold ids only; one whose
 * row isn't in the read any more pops itself.
 */
@ContributesNode(RoomScope::class)
@AssistedInject
class RoomToolsFlowNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val aiConsentEntryPoint: AiConsentEntryPoint,
    private val callTranslationToolEntryPoint: CallTranslationToolEntryPoint,
    private val room: JoinedRoom,
    private val store: AgentsStore,
) : BaseFlowNode<RoomToolsFlowNode.NavTarget>(
    backstack = BackStack(
        initialElement = plugins.filterIsInstance<RoomToolsTarget>().first().toNavTarget(),
        savedStateMap = buildContext.savedStateMap,
    ),
    buildContext = buildContext,
    plugins = plugins,
) {
    private val callback: RoomToolsEntryPoint.Callback = callback()
    private val toolsRoom = ToolsRoom.of(room)

    sealed interface NavTarget : Parcelable {
        @Parcelize
        data object Sheet : NavTarget

        @Parcelize
        data object AddAgent : NavTarget

        @Parcelize
        data class Kinds(val agentId: AgentId) : NavTarget

        /** [toolId] for an edit. */
        @Parcelize
        data class Form(val agentId: AgentId, val kind: RoomToolKind, val toolId: String?) : NavTarget

        /** The chat's call translation, a page of its own, for a new one and an edit alike: it reads which of the person's agents has it. */
        @Parcelize
        data class CallTranslation(val agentId: AgentId) : NavTarget

        @Parcelize
        data class Detail(val agentId: AgentId, val key: String) : NavTarget

        @Parcelize
        data class Language(val agentId: AgentId, val kind: RoomToolKind, val selected: String?) : NavTarget

        @Parcelize
        data class Members(val selected: List<String>) : NavTarget

        /** Over a form whose arm needs the person's AI consent (operator, 2026-12-03). */
        @Parcelize
        data class AiConsent(val kind: RoomToolKind) : NavTarget
    }

    override fun onBuilt() {
        super.onBuilt()
        // A just-added agent's join ends its catalog's wait on the platform; when the flow ends, what the room said of its agents goes too
        lifecycleScope.launch { publishRoomAgents(room, store) }
        lifecycle.subscribe(onDestroy = { store.roomAgentsUnwatched(room.roomId) })
    }

    override fun resolve(navTarget: NavTarget, buildContext: BuildContext): Node = when (navTarget) {
        NavTarget.Sheet -> createNode<ToolsSheetNode>(buildContext, listOf(sheetCallback()))
        // The invited agent's kinds take the picker's place
        NavTarget.AddAgent -> createNode<AddAgentNode>(buildContext, listOf(AddAgentNode.Callback { agentId -> backstack.replace(NavTarget.Kinds(agentId)) }))
        is NavTarget.Kinds -> createNode<ToolKindsNode>(
            buildContext,
            listOf(toolsRoom, ToolKindsNode.Inputs(navTarget.agentId), ToolKindsNode.Callback { kind -> openForm(navTarget.agentId, kind, toolId = null) }),
        )
        is NavTarget.Form -> formNode(navTarget, buildContext)
        is NavTarget.CallTranslation -> callTranslationToolEntryPoint.createNode(
            parentNode = this,
            buildContext = buildContext,
            params = CallTranslationToolEntryPoint.Params(navTarget.agentId, room.roomId),
        )
        is NavTarget.Detail -> createNode<ToolDetailNode>(
            buildContext,
            listOf(ToolDetailNode.Inputs(navTarget.agentId, navTarget.key), ToolDetailNode.Callback(::openProfile)),
        )
        is NavTarget.Language -> createNode<LanguagePickerNode>(
            buildContext,
            listOf(
                toolsRoom,
                LanguagePickerNode.Inputs(navTarget.agentId, navTarget.kind, navTarget.selected),
                LanguagePickerNode.Callback { code -> returnToForm(FormEdit.Language(code)) },
            ),
        )
        is NavTarget.Members -> createNode<MemberPickerNode>(
            buildContext,
            listOf(
                toolsRoom,
                MemberPickerNode.Inputs(navTarget.selected),
                MemberPickerNode.Callback { userIds -> returnToForm(FormEdit.Members(userIds)) },
            ),
        )
        is NavTarget.AiConsent -> aiConsentEntryPoint.createToolNode(
            parentNode = this,
            buildContext = buildContext,
            toolName = kindTitleRes(navTarget.kind),
            callback = { isAllowed -> returnToForm(FormEdit.AiConsent(isAllowed)) },
        )
    }

    private fun formNode(navTarget: NavTarget.Form, buildContext: BuildContext): Node {
        val callback = object : ToolFormNode.Callback {
            override fun openLanguage(agentId: AgentId, kind: RoomToolKind, selected: String?) = backstack.push(NavTarget.Language(agentId, kind, selected))

            override fun openMembers(agentId: AgentId, selected: List<String>) = backstack.push(NavTarget.Members(selected))

            override fun askAiConsent(kind: RoomToolKind) = backstack.push(NavTarget.AiConsent(kind))

            override fun done() = backToSheet()
        }
        return createNode<ToolFormNode>(buildContext, listOf(toolsRoom, ToolFormNode.Inputs(navTarget.agentId, navTarget.kind, navTarget.toolId), callback))
    }

    /** A picker's answer, or the AI consent sheet's, goes into the form under it. */
    private fun returnToForm(edit: FormEdit) {
        val form = backstack.elements.value.map { it.key.navTarget }.lastOrNull { it is NavTarget.Form }
        (form?.let { childNode(it) } as? ToolFormNode)?.apply(edit)
        backstack.pop()
    }

    /** Success of a form returns to the chat's tools, however deep, which read again; opened without them, the flow closes. */
    private fun backToSheet() {
        if (backstack.elements.value.any { it.key.navTarget == NavTarget.Sheet }) {
            backstack.singleTop(NavTarget.Sheet)
        } else {
            navigateUp()
        }
    }

    private fun sheetCallback() = object : ToolsSheetNode.Callback {
        override fun openForm(agentId: AgentId, kind: RoomToolKind, toolId: String?) = this@RoomToolsFlowNode.openForm(agentId, kind, toolId)

        override fun openKinds(agentId: AgentId) = backstack.push(NavTarget.Kinds(agentId))

        override fun openDetail(agentId: AgentId, key: String) = backstack.push(NavTarget.Detail(agentId, key))

        override fun openAddAgent() = backstack.push(NavTarget.AddAgent)

        override fun openProfile(userId: UserId) = this@RoomToolsFlowNode.openProfile(userId)
    }

    private fun openForm(agentId: AgentId, kind: RoomToolKind, toolId: String?) = backstack.push(formTarget(agentId, kind, toolId))

    private fun openProfile(userId: UserId) = callback.navigateToProfile(userId)

    @Composable
    override fun View(modifier: Modifier) {
        BackstackView()
    }
}

internal fun RoomToolsTarget.toNavTarget(): RoomToolsFlowNode.NavTarget = when (this) {
    RoomToolsTarget.Sheet -> RoomToolsFlowNode.NavTarget.Sheet
    is RoomToolsTarget.Kinds -> RoomToolsFlowNode.NavTarget.Kinds(agentId)
    is RoomToolsTarget.NewTool -> formTarget(agentId, kind, toolId = null)
}

/** What opens for a tool of [kind]: its form, or the call translation's own page. */
private fun formTarget(agentId: AgentId, kind: RoomToolKind, toolId: String?): RoomToolsFlowNode.NavTarget = when (kind) {
    RoomToolKind.LiveTranslate -> RoomToolsFlowNode.NavTarget.CallTranslation(agentId)
    else -> RoomToolsFlowNode.NavTarget.Form(agentId, kind, toolId)
}
