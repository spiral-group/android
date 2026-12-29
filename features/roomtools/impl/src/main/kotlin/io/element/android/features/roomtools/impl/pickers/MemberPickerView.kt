/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.pickers

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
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
import io.element.android.features.roomtools.impl.common.ToolsRoom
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
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.theme.components.rememberSpiralTextFieldState
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.roomMembers
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

@Immutable
data class PickableMember(val userId: String, val name: String, val avatarUrl: String?)

/** Choose people (W6 § 4.6). */
@Immutable
data class MemberPickerState(
    /** Null until the first list with anyone in it. */
    val rows: ImmutableList<PickableMember>?,
    val hasMembers: Boolean,
    val query: String,
    /** In the order chosen; people who left stay chosen, with no row to untick. */
    val selected: ImmutableList<String>,
    val eventSink: (MemberPickerEvent) -> Unit,
)

sealed interface MemberPickerEvent {
    data class Search(val query: String) : MemberPickerEvent
    data class Toggle(val userId: String) : MemberPickerEvent
    data object Confirm : MemberPickerEvent
}

@AssistedInject
class MemberPickerPresenter(
    @Assisted private val room: ToolsRoom,
    @Assisted private val preselected: List<String>,
    @Assisted private val onDone: (List<String>) -> Unit,
) : Presenter<MemberPickerState> {
    @AssistedFactory
    fun interface Factory {
        fun create(room: ToolsRoom, preselected: List<String>, onDone: (List<String>) -> Unit): MemberPickerPresenter
    }

    @Composable
    override fun present(): MemberPickerState {
        val joined by room.joined.collectAsState()
        val membersState by room.members.collectAsState(room.currentMembers)
        var query by rememberSaveable { mutableStateOf("") }
        var selected by rememberSaveable { mutableStateOf<List<String>>(ArrayList(preselected)) }
        LaunchedEffect(joined) { joined?.updateMembers() }
        val members = joined?.let { room -> membersState.roomMembers()?.let { pickable(it, room.sessionId.value) } }?.takeIf { it.isNotEmpty() }
        return MemberPickerState(
            rows = members?.filter { matches(it, query) }?.toImmutableList(),
            hasMembers = members != null,
            query = query,
            selected = selected.toImmutableList(),
            eventSink = { event ->
                when (event) {
                    is MemberPickerEvent.Search -> query = event.query
                    is MemberPickerEvent.Toggle -> selected = if (event.userId in selected) selected - event.userId else selected + event.userId
                    MemberPickerEvent.Confirm -> if (selected.isNotEmpty()) onDone(selected)
                }
            },
        )
    }
}

/** Joined, invited or knocking; neither this agent nor any agent of this server. The owner is listed. */
internal fun pickable(members: List<RoomMember>, ownUserId: String): List<PickableMember> = members
    .filter { it.membership == RoomMembershipState.JOIN || it.membership == RoomMembershipState.INVITE || it.membership == RoomMembershipState.KNOCK }
    .filterNot { SpiralAgentId.isLocalAgent(it.userId.value, ownUserId) }
    .map { PickableMember(it.userId.value, it.displayName?.takeIf(String::isNotBlank) ?: it.userId.value.removePrefix("@"), it.avatarUrl) }
    .sortedBy { it.name.lowercase() }

internal fun matches(member: PickableMember, query: String): Boolean =
    query.isBlank() || member.name.contains(query.trim(), ignoreCase = true) || member.userId.contains(query.trim(), ignoreCase = true)

@ContributesNode(SessionScope::class)
@AssistedInject
class MemberPickerNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: MemberPickerPresenter.Factory,
) : Node(buildContext, plugins = plugins) {
    data class Inputs(val selected: List<String>) : NodeInputs

    fun interface Callback : Plugin {
        fun onMembers(userIds: List<String>)
    }

    private val presenter = presenterFactory.create(inputs<ToolsRoom>(), inputs<Inputs>().selected, callback<Callback>()::onMembers)

    @Composable
    override fun View(modifier: Modifier) {
        MemberPickerView(state = presenter.present(), onBackClick = ::navigateUp, modifier = modifier)
    }
}

@Composable
fun MemberPickerView(state: MemberPickerState, onBackClick: () -> Unit, modifier: Modifier = Modifier) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                titleStr = stringResource(SpiralStrings.screen_tool_member_picker_title),
                navigationIcon = { BackButton(onClick = onBackClick) },
                actions = {
                    TextButton(
                        text = if (state.selected.isEmpty()) {
                            stringResource(CommonStrings.action_confirm)
                        } else {
                            stringResource(SpiralStrings.screen_tool_member_picker_confirm_count, state.selected.size)
                        },
                        enabled = state.selected.isNotEmpty(),
                        onClick = { state.eventSink(MemberPickerEvent.Confirm) },
                    )
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TextField(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                state = rememberSpiralTextFieldState(state.query) { state.eventSink(MemberPickerEvent.Search(it)) },
                placeholder = stringResource(CommonStrings.action_search),
                lineLimits = TextFieldLineLimits.SingleLine,
            )
            val rows = state.rows
            when {
                rows == null -> CircularProgressIndicator(modifier = Modifier.padding(24.dp))
                rows.isEmpty() -> Column(modifier = Modifier.padding(16.dp)) {
                    if (state.query.isNotBlank()) Text(stringResource(CommonStrings.common_no_results), style = ElementTheme.typography.fontBodyLgMedium)
                    Text(stringResource(SpiralStrings.screen_tool_member_picker_empty), color = ElementTheme.colors.textSecondary)
                }
                else -> LazyColumn {
                    item(
                        key = "header"
                    ) { ListSectionHeader(title = stringResource(SpiralStrings.screen_tool_member_picker_section_title), hasDivider = false) }
                    items(rows, key = { it.userId }) { member ->
                        ListItem(
                            leadingContent = ListItemContent.Custom {
                                Avatar(AvatarData(member.userId, member.name, member.avatarUrl, AvatarSize.UserListItem), AvatarType.User)
                            },
                            trailingContent = ListItemContent.Checkbox(checked = member.userId in state.selected),
                            onClick = { state.eventSink(MemberPickerEvent.Toggle(member.userId)) },
                        ) {
                            Text(member.name)
                        }
                    }
                }
            }
        }
    }
}

class MemberPickerStatePreviewParam : PreviewParameterProvider<MemberPickerState> {
    private val people = persistentListOf(PickableMember("@alice:s", "Alice", null), PickableMember("@bob:s", "Bob", null))
    override val values = sequenceOf(
        MemberPickerState(people, true, "", persistentListOf("@bob:s"), {}),
        MemberPickerState(persistentListOf(), true, "zed", persistentListOf(), {}),
        MemberPickerState(null, false, "", persistentListOf(), {}),
    )
}

@PreviewsDayNight
@Composable
internal fun MemberPickerViewPreview(@PreviewParameter(MemberPickerStatePreviewParam::class) state: MemberPickerState) = ElementPreview {
    MemberPickerView(state = state, onBackClick = {})
}
