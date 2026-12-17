/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.detail

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.roomtools.api.words.kindExplanation
import io.element.android.features.roomtools.api.words.kindIcon
import io.element.android.features.roomtools.api.words.momentText
import io.element.android.features.roomtools.api.words.toolLabelText
import io.element.android.features.roomtools.api.words.trailingText
import io.element.android.features.roomtools.impl.common.RoomPeople
import io.element.android.features.roomtools.impl.sheet.AgentHeader
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.RoomToolsAgent
import io.element.android.libraries.agents.api.tools.RoomTool
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.RoomToolsRules
import io.element.android.libraries.agents.api.tools.ToolAppliesToViewer
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolMoment
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListSupportingText
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.spiral.strings.SpiralStrings

/**
 * Someone else's tool (W6 § 4.5), from the slice everyone may see. It has no field for an id, params or a scope, so none of them can reach
 * this screen, whatever a read carried.
 */
@Immutable
data class ToolDetail(
    val label: ToolLabel,
    val kind: RoomToolKind?,
    /** Null for a trigger newer than this build: no row. */
    val moment: ToolMoment?,
    val appliesToViewer: ToolAppliesToViewer,
    val agent: AgentHeader,
    val ownerName: String?,
) {
    companion object {
        internal fun of(tool: RoomTool, agent: RoomToolsAgent, people: RoomPeople, rules: RoomToolsRules) = ToolDetail(
            label = rules.publicLabel(tool.kind, tool.targetLanguage),
            kind = tool.toolKind,
            moment = tool.moment,
            appliesToViewer = tool.appliesToViewer,
            agent = AgentHeader(agent.agentId, agent.matrixUserId, agent.displayName, people.avatarUrl(agent.userId)),
            ownerName = agent.ownerMatrixUserId?.let(people::name),
        )
    }
}

@AssistedInject
class ToolDetailPresenter(
    @Assisted private val agentId: AgentId,
    @Assisted private val key: String,
    @Assisted private val onGone: () -> Unit,
    private val room: JoinedRoom,
    private val store: AgentsStore,
    private val rules: RoomToolsRules,
) : Presenter<ToolDetail?> {
    @AssistedFactory
    fun interface Factory {
        fun create(agentId: AgentId, key: String, onGone: () -> Unit): ToolDetailPresenter
    }

    @Composable
    override fun present(): ToolDetail? {
        val read by store.collectShown(remember { AgentsResource.RoomTools(room.roomId) })
        val members by room.membersStateFlow.collectAsState()
        val loaded = read as? AgentsRead.Loaded ?: return null
        val agent = loaded.value.agent(agentId)
        val tool = loaded.value.tool(agentId, key)
        if (agent == null || tool == null) {
            // Turned off meanwhile, or a target that outlived its row (process death)
            LaunchedEffect(Unit) { onGone() }
            return null
        }
        return ToolDetail.of(tool, agent, RoomPeople.of(members), rules)
    }
}

@ContributesNode(RoomScope::class)
@AssistedInject
class ToolDetailNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: ToolDetailPresenter.Factory,
) : Node(buildContext, plugins = plugins) {
    data class Inputs(val agentId: AgentId, val key: String) : NodeInputs

    fun interface Callback : Plugin {
        fun openProfile(userId: UserId)
    }

    private val callback: Callback = callback()
    private val presenter = inputs<Inputs>().let { presenterFactory.create(it.agentId, it.key, ::navigateUp) }

    @Composable
    override fun View(modifier: Modifier) {
        ToolDetailView(detail = presenter.present(), onBackClick = ::navigateUp, onAgentClick = callback::openProfile, modifier = modifier)
    }
}

@Composable
fun ToolDetailView(
    detail: ToolDetail?,
    onBackClick: () -> Unit,
    onAgentClick: (UserId) -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(titleStr = stringResource(SpiralStrings.screen_agent_tools_list_title_unknown), navigationIcon = { BackButton(onClick = onBackClick) })
        },
    ) { padding ->
        if (detail == null) return@Scaffold
        Column(modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            ListItem(
                leadingContent = ListItemContent.Icon(IconSource.Vector(kindIcon(detail.kind))),
                supportingContent = detail.kind?.let { { Text(kindExplanation(it)) } },
            ) {
                Text(toolLabelText(detail.label))
            }
            ListItem(
                leadingContent = ListItemContent.Custom {
                    Avatar(AvatarData(detail.agent.matrixUserId, detail.agent.name, detail.agent.avatarUrl, AvatarSize.UserListItem), AvatarType.User)
                },
                supportingContent = detail.ownerName?.let { { Text(stringResource(SpiralStrings.screen_chat_tools_other_agent_owner, it)) } },
                // An agent whose id isn't a Matrix id has no profile to open
                onClick = detail.agent.userId?.let { userId -> { onAgentClick(userId) } },
            ) {
                Text(detail.agent.name)
            }
            detail.moment?.let { moment ->
                ListItem(trailingContent = trailingText(momentText(moment))) { Text(stringResource(SpiralStrings.screen_tool_detail_when)) }
            }
            yourMessagesText(detail.appliesToViewer)?.let { text ->
                ListItem(trailingContent = trailingText(text)) { Text(stringResource(SpiralStrings.screen_tool_detail_your_messages)) }
            }
            ListSupportingText(text = stringResource(SpiralStrings.screen_tool_detail_footer))
        }
    }
}

/** A call tool has no sender, so no row. */
@Composable
private fun yourMessagesText(applies: ToolAppliesToViewer): String? = when (applies) {
    ToolAppliesToViewer.Yes -> stringResource(SpiralStrings.screen_tool_detail_your_messages_processed)
    ToolAppliesToViewer.No -> stringResource(SpiralStrings.screen_tool_detail_your_messages_not_processed)
    ToolAppliesToViewer.Unknown -> stringResource(SpiralStrings.screen_tool_detail_your_messages_unknown)
    ToolAppliesToViewer.NotApplicable -> null
}

class ToolDetailPreviewParam : PreviewParameterProvider<ToolDetail> {
    private val agent = AgentHeader(AgentId.of("c"), "@assistant-juno:spiral.test", "Juno", null)
    override val values = sequenceOf(
        ToolDetail(ToolLabel(RoomToolKind.Translate, language = "uk"), RoomToolKind.Translate, ToolMoment.Messages, ToolAppliesToViewer.Yes, agent, "Alice"),
        ToolDetail(ToolLabel(RoomToolKind.CallSummary), RoomToolKind.CallSummary, ToolMoment.Calls, ToolAppliesToViewer.NotApplicable, agent, null),
        ToolDetail(ToolLabel(null), null, null, ToolAppliesToViewer.Unknown, agent, "Alice"),
    )
}

@PreviewsDayNight
@Composable
internal fun ToolDetailViewPreview(@PreviewParameter(ToolDetailPreviewParam::class) detail: ToolDetail) = ElementPreview {
    ToolDetailView(detail = detail, onBackClick = {}, onAgentClick = {})
}
