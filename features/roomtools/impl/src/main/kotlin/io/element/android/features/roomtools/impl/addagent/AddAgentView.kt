/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.addagent

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.roomtools.api.words.trailingText
import io.element.android.features.roomtools.impl.common.AfterPlaceholderDelay
import io.element.android.features.roomtools.impl.common.PlaceholderListRow
import io.element.android.features.roomtools.impl.common.loadingSemantics
import io.element.android.features.roomtools.impl.sheet.RetryRow
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentLifecycle
import io.element.android.libraries.agents.api.model.AgentSpaces
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.ListSupportingText
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.roomMembers
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch

@Immutable
data class AddAgentRow(
    val agentId: AgentId,
    val userId: UserId,
    val name: String,
    val avatarUrl: String?,
    /** Joined, invited, or in the room's read: not tappable. */
    val isInChat: Boolean,
)

@Immutable
data class AddAgentSection(val name: String, val rows: ImmutableList<AddAgentRow>)

@Immutable
sealed interface AddAgentContent {
    data object Loading : AddAgentContent

    /** A space with agents couldn't be read: never a shorter list. */
    data object Failed : AddAgentContent
    data object Empty : AddAgentContent
    data class Loaded(val sections: ImmutableList<AddAgentSection>) : AddAgentContent
}

/** Add an agent (W6 § 4.2). */
@Immutable
data class AddAgentState(
    val content: AddAgentContent,
    /** This opening's member read answered and the room read has an answer. Rows aren't dimmed meanwhile. */
    val canInvite: Boolean,
    val invitingAgentId: AgentId?,
    val hasFailed: Boolean,
    val eventSink: (AddAgentEvent) -> Unit,
)

sealed interface AddAgentEvent {
    data object Retry : AddAgentEvent
    data class Invite(val agentId: AgentId) : AddAgentEvent
    data object DismissFailure : AddAgentEvent
}

/**
 * The person invites one of their agents, and nothing else (ADR-0017): the invite, whose grant lets the agent keep its own state, is the
 * person's own client's, on their tap; the platform accepts as the agent. Nobody is joined from here.
 */
@AssistedInject
class AddAgentPresenter(
    @Assisted private val onInvited: (AgentId) -> Unit,
    private val room: JoinedRoom,
    private val store: AgentsStore,
) : Presenter<AddAgentState> {
    @AssistedFactory
    fun interface Factory {
        fun create(onInvited: (AgentId) -> Unit): AddAgentPresenter
    }

    @Composable
    override fun present(): AddAgentState {
        val coroutineScope = rememberCoroutineScope()
        val roomTools = remember { AgentsResource.RoomTools(room.roomId) }
        val spaces by store.collectShown(AgentsResource.Spaces)
        val tools by store.collectShown(roomTools)
        val members by room.membersStateFlow.collectAsState()
        var hasMembersAnswered by remember { mutableStateOf(false) }
        var inviting by remember { mutableStateOf<AgentId?>(null) }
        var hasFailed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            room.updateMembers()
            hasMembersAnswered = true
        }
        // A read held counts as an answer, also while it is read again
        val hasRoomAnswer = tools is AgentsRead.Loaded || tools is AgentsRead.Failed
        val content = content(spaces, tools.valueOrNull(), members)
        val canInvite = hasMembersAnswered && hasRoomAnswer && inviting == null

        fun invite(agentId: AgentId) {
            val row = (content as? AddAgentContent.Loaded)?.sections?.flatMap { it.rows }?.firstOrNull { it.agentId == agentId } ?: return
            // Read now, not as composed: a second tap before the next frame finds the first invite on its way
            if (!canInvite || inviting != null || row.isInChat) return
            inviting = agentId
            coroutineScope.launch {
                val result = room.inviteUserById(row.userId)
                inviting = null
                if (result.isSuccess) {
                    launch { store.reread(roomTools) }
                    onInvited(agentId)
                } else {
                    hasFailed = true
                }
            }
        }

        return AddAgentState(
            content = content,
            canInvite = canInvite,
            invitingAgentId = inviting,
            hasFailed = hasFailed,
            eventSink = { event ->
                when (event) {
                    AddAgentEvent.Retry -> coroutineScope.launch { store.reread(AgentsResource.Spaces) }
                    is AddAgentEvent.Invite -> invite(event.agentId)
                    AddAgentEvent.DismissFailure -> hasFailed = false
                }
            },
        )
    }
}

/** A failed room read falls back to the members (W6 § 4.2). */
internal fun content(spaces: AgentsRead<AgentSpaces>, tools: RoomToolsRead?, members: RoomMembersState): AddAgentContent {
    val held = when (spaces) {
        AgentsRead.Loading -> return AddAgentContent.Loading
        is AgentsRead.Failed -> return AddAgentContent.Failed
        is AgentsRead.Loaded -> spaces.value
    }
    if (held.spaces.any { it.id in held.failedSpaceIds && it.agents == null }) return AddAgentContent.Failed
    val inChat = members.roomMembers().orEmpty()
        .filter { it.membership == RoomMembershipState.JOIN || it.membership == RoomMembershipState.INVITE }
        .map { it.userId }
        .toSet() + tools?.agents?.mapNotNull { it.userId }.orEmpty()
    val sections = held.spaces.sortedByDescending { it.isPersonal }.mapNotNull { space ->
        val rows = space.agents.orEmpty()
            .filter { it.lifecycle != AgentLifecycle.Archived }
            .map { AddAgentRow(it.id, it.userId, it.displayName, it.avatarUrl, isInChat = it.userId in inChat) }
        rows.takeIf { it.isNotEmpty() }?.let { AddAgentSection(space.name, it.toImmutableList()) }
    }
    return if (sections.isEmpty()) AddAgentContent.Empty else AddAgentContent.Loaded(sections.toImmutableList())
}

@ContributesNode(RoomScope::class)
@AssistedInject
class AddAgentNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: AddAgentPresenter.Factory,
) : Node(buildContext, plugins = plugins) {
    fun interface Callback : Plugin {
        /** The agent is invited: its kinds take the picker's place. */
        fun onInvited(agentId: AgentId)
    }

    private val presenter = presenterFactory.create(callback<Callback>()::onInvited)

    @Composable
    override fun View(modifier: Modifier) {
        AddAgentView(state = presenter.present(), onBackClick = ::navigateUp, modifier = modifier)
    }
}

@Composable
fun AddAgentView(state: AddAgentState, onBackClick: () -> Unit, modifier: Modifier = Modifier) {
    Scaffold(
        modifier = modifier,
        topBar = { TopAppBar(titleStr = stringResource(SpiralStrings.screen_add_agent_title), navigationIcon = { BackButton(onClick = onBackClick) }) },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (val content = state.content) {
                AddAgentContent.Loading -> item(key = "loading") {
                    AfterPlaceholderDelay(modifier = Modifier.loadingSemantics()) {
                        Column { repeat(PLACEHOLDER_ROWS) { PlaceholderListRow(hasSupportingLine = false) } }
                    }
                }
                AddAgentContent.Failed -> item(key = "failed") {
                    RetryRow(text = stringResource(SpiralStrings.screen_add_agent_picker_load_failed), onRetry = { state.eventSink(AddAgentEvent.Retry) })
                }
                AddAgentContent.Empty -> item(key = "empty") {
                    Text(
                        modifier = Modifier.padding(16.dp),
                        text = stringResource(SpiralStrings.screen_add_agent_empty),
                        color = ElementTheme.colors.textSecondary
                    )
                }
                is AddAgentContent.Loaded -> content.sections.forEachIndexed { index, section ->
                    item(key = "header-$index") { ListSectionHeader(title = section.name, hasDivider = index > 0) }
                    items(section.rows, key = { it.agentId.value }) { row -> AgentRow(state, row) }
                    if (index == content.sections.lastIndex) {
                        item(key = "footer") { ListSupportingText(text = stringResource(SpiralStrings.screen_add_agent_footer)) }
                    }
                }
            }
        }
    }
    if (state.hasFailed) {
        ErrorDialog(
            content = stringResource(io.element.android.libraries.ui.strings.CommonStrings.error_unknown),
            onSubmit = { state.eventSink(AddAgentEvent.DismissFailure) }
        )
    }
}

@Composable
private fun AgentRow(state: AddAgentState, row: AddAgentRow) {
    val isInviting = state.invitingAgentId == row.agentId
    ListItem(
        modifier = Modifier.testTag(TestTags.spiralRoomToolsAgentRow),
        leadingContent = ListItemContent.Custom { Avatar(AvatarData(row.userId.value, row.name, row.avatarUrl, AvatarSize.UserListItem), AvatarType.User) },
        trailingContent = when {
            isInviting -> ListItemContent.Custom { CircularProgressIndicator(modifier = Modifier.size(24.dp)) }
            row.isInChat -> trailingText(stringResource(SpiralStrings.screen_add_agent_in_room_badge))
            else -> null
        },
        // While one is invited the others wait
        enabled = !row.isInChat && (state.invitingAgentId == null || isInviting),
        onClick = { state.eventSink(AddAgentEvent.Invite(row.agentId)) }.takeUnless { row.isInChat },
    ) {
        Text(row.name)
    }
}

private const val PLACEHOLDER_ROWS = 3

class AddAgentStatePreviewParam : PreviewParameterProvider<AddAgentState> {
    private fun row(id: String, name: String, inChat: Boolean = false) = AddAgentRow(AgentId.of(id), UserId("@assistant-$id:spiral.test"), name, null, inChat)
    private fun loaded() = AddAgentContent.Loaded(
        persistentListOf(
            AddAgentSection("Personal", persistentListOf(row("a", "Nova", inChat = true), row("b", "Atlas"))),
            AddAgentSection("Acme", persistentListOf(row("c", "Support"))),
        )
    )
    override val values = sequenceOf(
        AddAgentState(loaded(), canInvite = true, invitingAgentId = null, hasFailed = false, eventSink = {}),
        AddAgentState(loaded(), canInvite = false, invitingAgentId = AgentId.of("b"), hasFailed = false, eventSink = {}),
        AddAgentState(AddAgentContent.Loading, canInvite = false, invitingAgentId = null, hasFailed = false, eventSink = {}),
        AddAgentState(AddAgentContent.Failed, canInvite = false, invitingAgentId = null, hasFailed = false, eventSink = {}),
        AddAgentState(AddAgentContent.Empty, canInvite = false, invitingAgentId = null, hasFailed = false, eventSink = {}),
    )
}

@PreviewsDayNight
@Composable
internal fun AddAgentViewPreview(@PreviewParameter(AddAgentStatePreviewParam::class) state: AddAgentState) = ElementPreview {
    AddAgentView(state = state, onBackClick = {})
}
