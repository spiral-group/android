/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.agent

import android.os.Parcelable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.navmodel.backstack.operation.push
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.aiconsent.api.AiConsentEntryPoint
import io.element.android.features.roomtools.api.AgentToolsTarget
import io.element.android.features.roomtools.api.words.kindTitleRes
import io.element.android.features.roomtools.impl.form.FormEdit
import io.element.android.features.roomtools.impl.form.ToolFormNode
import io.element.android.features.roomtools.impl.kinds.ToolKindsNode
import io.element.android.features.roomtools.impl.pickers.LanguagePickerNode
import io.element.android.features.roomtools.impl.pickers.MemberPickerNode
import io.element.android.features.spiralcall.api.CallTranslationToolEntryPoint
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.androidutils.toast.ToastHelper
import io.element.android.libraries.architecture.BackstackView
import io.element.android.libraries.architecture.BaseFlowNode
import io.element.android.libraries.architecture.childNode
import io.element.android.libraries.architecture.createNode
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.launch
import kotlinx.parcelize.Parcelize

/**
 * The agent's page's way into its tools in one chat (G3; iOS `AgentFlowCoordinator`): the kinds, then the form and what it opens over
 * itself, on the chat's id alone, so a chat the person isn't in works too. Only picking members needs the person in the chat; elsewhere
 * it says so. Done, the flow closes, and the page under it reads again.
 */
@ContributesNode(SessionScope::class)
@AssistedInject
class AgentToolsFlowNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    matrixClient: MatrixClient,
    private val aiConsentEntryPoint: AiConsentEntryPoint,
    private val callTranslationToolEntryPoint: CallTranslationToolEntryPoint,
    private val store: AgentsStore,
    private val toastHelper: ToastHelper,
) : BaseFlowNode<AgentToolsFlowNode.NavTarget>(
    backstack = BackStack(
        initialElement = plugins.filterIsInstance<AgentToolsTarget>().first().toNavTarget(),
        savedStateMap = buildContext.savedStateMap,
    ),
    buildContext = buildContext,
    plugins = plugins,
) {
    sealed interface NavTarget : Parcelable {
        @Parcelize
        data object Kinds : NavTarget

        /** [toolId] for an edit. */
        @Parcelize
        data class Form(val kind: RoomToolKind, val toolId: String?) : NavTarget

        /** The chat's call translation, a page of its own. */
        @Parcelize
        data object CallTranslation : NavTarget

        @Parcelize
        data class Language(val kind: RoomToolKind, val selected: String?) : NavTarget

        @Parcelize
        data class Members(val selected: List<String>) : NavTarget

        /** Over a form whose arm needs the person's AI consent. */
        @Parcelize
        data class AiConsent(val kind: RoomToolKind) : NavTarget
    }

    private val agentId: AgentId = inputs<AgentToolsTarget>().agentId
    private val room = AgentToolsRoom(matrixClient, inputs<AgentToolsTarget>().roomId)

    override fun onBuilt() {
        super.onBuilt()
        lifecycleScope.launch { room.run(store) }
    }

    override fun resolve(navTarget: NavTarget, buildContext: BuildContext): Node = when (navTarget) {
        NavTarget.Kinds -> createNode<ToolKindsNode>(
            buildContext,
            listOf(room.toolsRoom, ToolKindsNode.Inputs(agentId), ToolKindsNode.Callback { kind -> openForm(kind) }),
        )
        is NavTarget.Form -> createNode<ToolFormNode>(
            buildContext,
            listOf(room.toolsRoom, ToolFormNode.Inputs(agentId, navTarget.kind, navTarget.toolId), formCallback()),
        )
        NavTarget.CallTranslation -> callTranslationToolEntryPoint.createNode(
            parentNode = this,
            buildContext = buildContext,
            params = CallTranslationToolEntryPoint.Params(agentId, room.toolsRoom.roomId),
        )
        is NavTarget.Language -> createNode<LanguagePickerNode>(
            buildContext,
            listOf(
                room.toolsRoom,
                LanguagePickerNode.Inputs(agentId, navTarget.kind, navTarget.selected),
                LanguagePickerNode.Callback { code -> returnToForm(FormEdit.Language(code)) },
            ),
        )
        is NavTarget.Members -> createNode<MemberPickerNode>(
            buildContext,
            listOf(
                room.toolsRoom,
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

    private fun formCallback() = object : ToolFormNode.Callback {
        override fun openLanguage(agentId: AgentId, kind: RoomToolKind, selected: String?) = backstack.push(NavTarget.Language(kind, selected))

        override fun openMembers(agentId: AgentId, selected: List<String>) {
            lifecycleScope.launch { room.openMembers(toastHelper) { backstack.push(NavTarget.Members(selected)) } }
        }

        override fun askAiConsent(kind: RoomToolKind) = backstack.push(NavTarget.AiConsent(kind))

        // Back on the agent's page, which reads again
        override fun done() = navigateUp()
    }

    private fun openForm(kind: RoomToolKind) = backstack.push(formTarget(kind, toolId = null))

    /** A picker's answer, or the AI consent sheet's, goes into the form under it. */
    private fun returnToForm(edit: FormEdit) {
        val form = backstack.elements.value.map { it.key.navTarget }.lastOrNull { it is NavTarget.Form }
        (form?.let { childNode(it) } as? ToolFormNode)?.apply(edit)
        backstack.pop()
    }

    @Composable
    override fun View(modifier: Modifier) {
        BackstackView()
    }
}

internal fun AgentToolsTarget.toNavTarget(): AgentToolsFlowNode.NavTarget {
    val edit = edit ?: return AgentToolsFlowNode.NavTarget.Kinds
    return formTarget(edit.kind, edit.toolId)
}

/** What opens for a tool of [kind]: its form, or the call translation's own page. */
private fun formTarget(kind: RoomToolKind, toolId: String?): AgentToolsFlowNode.NavTarget = when (kind) {
    RoomToolKind.LiveTranslate -> AgentToolsFlowNode.NavTarget.CallTranslation
    else -> AgentToolsFlowNode.NavTarget.Form(kind, toolId)
}
