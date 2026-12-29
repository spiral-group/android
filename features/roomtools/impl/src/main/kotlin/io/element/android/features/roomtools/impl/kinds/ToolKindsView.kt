/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.kinds

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
import io.element.android.features.roomtools.api.words.LONG_LANGUAGE_CODES
import io.element.android.features.roomtools.api.words.kindExplanation
import io.element.android.features.roomtools.api.words.kindIcon
import io.element.android.features.roomtools.api.words.kindTitle
import io.element.android.features.roomtools.api.words.languageName
import io.element.android.features.roomtools.impl.common.AfterPlaceholderDelay
import io.element.android.features.roomtools.impl.common.AgentJoiningLine
import io.element.android.features.roomtools.impl.common.PlaceholderBar
import io.element.android.features.roomtools.impl.common.PlaceholderListRow
import io.element.android.features.roomtools.impl.common.ToolsRoom
import io.element.android.features.roomtools.impl.common.agentName
import io.element.android.features.roomtools.impl.common.loadingSemantics
import io.element.android.features.roomtools.impl.common.silentPlaceholder
import io.element.android.features.roomtools.impl.sheet.RetryRow
import io.element.android.features.spiralcall.api.ListeningLanguage
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.RoomToolsRules
import io.element.android.libraries.agents.api.tools.ToolCatalog
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch

/** Add a tool (W6 § 4.3): what the agent's catalog offers here, and nothing else. */
@Immutable
data class ToolKindsState(
    val agentName: String?,
    val kinds: KindsContent,
    /** What the chat's calls are heard in now, on the call translation's row. */
    val listening: ListeningLine,
    val eventSink: (ToolKindsEvent) -> Unit,
)

/** The line under the call translation: what it does now, or what it would do. */
@Immutable
sealed interface ListeningLine {
    /** The chat or this phone isn't read yet: the line's place is held. */
    data object Reading : ListeningLine

    /** [language] null: off, or not to be told, and the row says what the tool does, as every other. */
    data class Known(val language: String?) : ListeningLine
}

@Immutable
sealed interface KindsContent {
    /** As many placeholder rows as there are kinds. */
    data object Loading : KindsContent

    /** The platform waits for the agent to join the chat (a just-added one): a line with a spinner in the placeholders' place. */
    data object Joining : KindsContent
    data object Failed : KindsContent

    /** Nothing offered is one row saying it doesn't work here. */
    data class Loaded(val text: ImmutableList<RoomToolKind>, val calls: ImmutableList<RoomToolKind>) : KindsContent
}

sealed interface ToolKindsEvent {
    data object Retry : ToolKindsEvent
    data class Pick(val kind: RoomToolKind) : ToolKindsEvent
}

@AssistedInject
class ToolKindsPresenter(
    @Assisted private val room: ToolsRoom,
    @Assisted private val agentId: AgentId,
    @Assisted private val onPick: (RoomToolKind) -> Unit,
    private val store: AgentsStore,
    private val rules: RoomToolsRules,
    private val listening: ListeningLanguage,
) : Presenter<ToolKindsState> {
    @AssistedFactory
    fun interface Factory {
        fun create(room: ToolsRoom, agentId: AgentId, onPick: (RoomToolKind) -> Unit): ToolKindsPresenter
    }

    @Composable
    override fun present(): ToolKindsState {
        val coroutineScope = rememberCoroutineScope()
        val resource = remember { AgentsResource.ToolsCatalog(agentId, room.roomId) }
        val catalog by store.collectShown(resource)
        val isJoining by remember { store.isWaitingForTheAgent(resource) }.collectAsState()
        val tools by store.collectShown(AgentsResource.RoomTools(room.roomId))
        val listeningLine by remember { listeningLines() }.collectAsState(ListeningLine.Reading)
        return ToolKindsState(
            agentName = store.agentName(agentId, tools),
            kinds = catalog.toKinds(rules, isJoining),
            listening = listeningLine,
            eventSink = { event ->
                when (event) {
                    ToolKindsEvent.Retry -> coroutineScope.launch { store.reread(resource) }
                    is ToolKindsEvent.Pick -> onPick(event.kind)
                }
            },
        )
    }

    /** Of the chat's read and the phone's word together, by Rust's rule; a phone that can't be read ends its flow, and says nothing. */
    private fun listeningLines(): Flow<ListeningLine> = combine(
        store.read(AgentsResource.RoomTools(room.roomId)),
        listening.follow(room.roomId).onCompletion { emit(null) },
    ) { tools, kept ->
        when (tools) {
            AgentsRead.Loading -> ListeningLine.Reading
            is AgentsRead.Failed -> ListeningLine.Known(null)
            is AgentsRead.Loaded -> rules.callTranslation(tools.value, agentId, kept).let { ListeningLine.Known(it.language.takeIf { _ -> it.isEnabled }) }
        }
    }
}

internal fun AgentsRead<ToolCatalog>.toKinds(rules: RoomToolsRules, isJoining: Boolean = false): KindsContent = when (this) {
    AgentsRead.Loading -> if (isJoining) KindsContent.Joining else KindsContent.Loading
    is AgentsRead.Failed -> KindsContent.Failed
    is AgentsRead.Loaded -> rules.offer(value.availableToolKinds).let { KindsContent.Loaded(it.text.toImmutableList(), it.calls.toImmutableList()) }
}

@ContributesNode(SessionScope::class)
@AssistedInject
class ToolKindsNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: ToolKindsPresenter.Factory,
) : Node(buildContext, plugins = plugins) {
    data class Inputs(val agentId: AgentId) : NodeInputs

    fun interface Callback : Plugin {
        fun onPick(kind: RoomToolKind)
    }

    private val presenter = presenterFactory.create(inputs<ToolsRoom>(), inputs<Inputs>().agentId, callback<Callback>()::onPick)

    @Composable
    override fun View(modifier: Modifier) {
        ToolKindsView(state = presenter.present(), onBackClick = ::navigateUp, modifier = modifier)
    }
}

@Composable
fun ToolKindsView(state: ToolKindsState, onBackClick: () -> Unit, modifier: Modifier = Modifier) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { TitleWithSubtitle(stringResource(SpiralStrings.screen_agent_capabilities_title), state.agentName) },
                navigationIcon = { BackButton(onClick = onBackClick) },
            )
        },
    ) { padding ->
        val textTitle = stringResource(CommonStrings.common_text)
        val callsTitle = stringResource(SpiralStrings.screen_agent_usage_category_calls)
        val noneText = stringResource(SpiralStrings.screen_arm_tool_error_does_not_fire_here)
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (val kinds = state.kinds) {
                // The first section's header keeps its place while loading, joining or failed, so neither the kinds nor Retry move the rows
                KindsContent.Loading -> {
                    item(key = "header-place") { HeaderPlace(textTitle) }
                    item(key = "loading") {
                        AfterPlaceholderDelay(modifier = Modifier.loadingSemantics()) { KindPlaceholders() }
                    }
                }
                KindsContent.Joining -> {
                    item(key = "header-place") { HeaderPlace(textTitle) }
                    item(key = "joining") { AgentJoiningLine { KindPlaceholders() } }
                }
                KindsContent.Failed -> {
                    item(key = "header-place") { HeaderPlace(textTitle) }
                    item(key = "failed") {
                        RetryRow(text = stringResource(SpiralStrings.screen_add_tool_load_failed), onRetry = { state.eventSink(ToolKindsEvent.Retry) })
                    }
                }
                is KindsContent.Loaded -> if (kinds.text.isEmpty() && kinds.calls.isEmpty()) {
                    item(key = "none") {
                        ListItem { Text(text = noneText, color = ElementTheme.colors.textSecondary) }
                    }
                } else {
                    section("text", textTitle, kinds.text, state)
                    section("calls", callsTitle, kinds.calls, state)
                }
            }
        }
    }
}

private fun LazyListScope.section(key: String, title: String, kinds: List<RoomToolKind>, state: ToolKindsState) {
    if (kinds.isEmpty()) return
    item(key = "header-$key") { ListSectionHeader(title = title, hasDivider = key != "text") }
    items(kinds, key = { it.name }) { kind ->
        ListItem(
            modifier = Modifier.testTag(TestTags.spiralRoomToolsKind),
            leadingContent = ListItemContent.Icon(IconSource.Vector(kindIcon(kind))),
            supportingContent = {
                if (kind == RoomToolKind.LiveTranslate) ListeningLine(state.listening) else Text(kindExplanation(kind))
            },
            onClick = { state.eventSink(ToolKindsEvent.Pick(kind)) },
        ) {
            Text(kindTitle(kind))
        }
    }
}

/** The call translation's line, in the place of the longer of its two whichever it says, so that nothing under it moves once it is known. */
@Composable
private fun ListeningLine(line: ListeningLine) {
    val explanation = kindExplanation(RoomToolKind.LiveTranslate)
    Box {
        val place = Modifier.alpha(0f).silentPlaceholder()
        Text(text = explanation, modifier = place)
        LONG_LANGUAGE_CODES.forEach { Text(text = listeningText(it), modifier = place) }
        when (line) {
            ListeningLine.Reading -> AfterPlaceholderDelay(modifier = Modifier.loadingSemantics()) {
                PlaceholderBar(style = ElementTheme.typography.fontBodyMdRegular, width = 160.dp)
            }
            is ListeningLine.Known -> Text(line.language?.let { listeningText(it) } ?: explanation)
        }
    }
}

/** «In this chat's calls you listen in Ukrainian»: what the call translation does now, in the place of what it would do. */
@Composable
@ReadOnlyComposable
private fun listeningText(language: String): String {
    val name = languageName(language, LocalConfiguration.current.locales[0], isInSentence = true)
    return stringResource(SpiralStrings.screen_native_call_translation_tool_summary, name)
}

@Composable
private fun KindPlaceholders() {
    Column { repeat(RoomToolKind.entries.size) { PlaceholderListRow() } }
}

/** The kinds' first header's place: never drawn, never read. */
@Composable
private fun HeaderPlace(title: String) {
    ListSectionHeader(title = title, hasDivider = false, modifier = Modifier.alpha(0f).silentPlaceholder())
}

/**
 * A screen's title, and under it whose it is. The second line keeps its place while the name is unknown, so the title never moves when it
 * comes (iOS knows the name as the screen opens).
 */
@Composable
internal fun TitleWithSubtitle(title: String, subtitle: String?) {
    Column {
        Text(text = title, style = ElementTheme.typography.fontBodyLgMedium, modifier = Modifier.semantics { heading() })
        Text(
            text = subtitle ?: " ",
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
            maxLines = 1,
            modifier = if (subtitle == null) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier,
        )
    }
}

class ToolKindsStatePreviewParam : PreviewParameterProvider<ToolKindsState> {
    override val values = sequenceOf(
        aToolKindsState(ALL_KINDS),
        aToolKindsState(KindsContent.Loaded(persistentListOf(), persistentListOf())),
        aToolKindsState(KindsContent.Loading),
        aToolKindsState(KindsContent.Failed),
        aToolKindsState(KindsContent.Joining),
        aToolKindsState(ALL_KINDS.copy(text = persistentListOf(RoomToolKind.Translate)), listening = ListeningLine.Known("uk")),
        aToolKindsState(ALL_KINDS.copy(text = persistentListOf(RoomToolKind.Translate)), listening = ListeningLine.Reading),
    )
}

private val ALL_KINDS = KindsContent.Loaded(
    text = persistentListOf(
        RoomToolKind.Translate,
        RoomToolKind.Simplify,
        RoomToolKind.Correct,
        RoomToolKind.Rephrase,
        RoomToolKind.Summarize,
        RoomToolKind.Custom,
    ),
    calls = persistentListOf(RoomToolKind.LiveTranslate, RoomToolKind.CallSummary, RoomToolKind.CallRecording),
)

private fun aToolKindsState(kinds: KindsContent, listening: ListeningLine = ListeningLine.Known(null)) =
    ToolKindsState(agentName = "Nova", kinds = kinds, listening = listening, eventSink = {})

@PreviewsDayNight
@Composable
internal fun ToolKindsViewPreview(@PreviewParameter(ToolKindsStatePreviewParam::class) state: ToolKindsState) = ElementPreview {
    ToolKindsView(state = state, onBackClick = {})
}
