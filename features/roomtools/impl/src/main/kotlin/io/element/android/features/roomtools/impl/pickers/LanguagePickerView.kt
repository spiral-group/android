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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.roomtools.api.words.languageName
import io.element.android.features.roomtools.impl.common.ToolsRoom
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.CatalogLanguage
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.theme.components.rememberSpiralTextFieldState
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiraltools.language.LanguageCodes
import io.element.android.libraries.spiraltools.language.LanguageSearch
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import java.text.Collator
import java.util.Locale

@Immutable
data class LanguageRow(val code: String, val name: String)

/** Language (W6 § 4.7): only the catalog's, single choice, a tap chooses and returns. */
@Immutable
data class LanguagePickerState(
    val query: String,
    val selected: String?,
    /** Without a search: at most five, then the rest. With one: [all] alone, no headers. */
    val suggested: ImmutableList<LanguageRow>,
    val all: ImmutableList<LanguageRow>,
    val eventSink: (LanguagePickerEvent) -> Unit,
)

sealed interface LanguagePickerEvent {
    data class Search(val query: String) : LanguagePickerEvent
    data class Pick(val code: String) : LanguagePickerEvent
}

@AssistedInject
class LanguagePickerPresenter(
    @Assisted private val room: ToolsRoom,
    @Assisted private val agentId: AgentId,
    @Assisted private val kind: RoomToolKind,
    @Assisted private val selected: String?,
    @Assisted private val onPick: (String) -> Unit,
    private val store: AgentsStore,
) : Presenter<LanguagePickerState> {
    @AssistedFactory
    fun interface Factory {
        fun create(room: ToolsRoom, agentId: AgentId, kind: RoomToolKind, selected: String?, onPick: (String) -> Unit): LanguagePickerPresenter
    }

    @Composable
    override fun present(): LanguagePickerState {
        val catalog by store.collectShown(remember { AgentsResource.ToolsCatalog(agentId, room.roomId) })
        val locale = LocalConfiguration.current.locales[0]
        var query by rememberSaveable { mutableStateOf("") }
        val languages = catalog.valueOrNull()?.languages(kind).orEmpty()
        val phone = remember { LocaleListCompat.getAdjustedDefault().toLanguageTags().split(',').filter { it.isNotBlank() } }
        val lists = remember(languages, query, locale) { lists(languages, query, selected, phone, locale) }
        return LanguagePickerState(
            query = query,
            selected = selected,
            suggested = lists.first,
            all = lists.second,
            eventSink = { event ->
                when (event) {
                    is LanguagePickerEvent.Search -> query = event.query
                    is LanguagePickerEvent.Pick -> onPick(event.code)
                }
            },
        )
    }
}

/** Sorted by the name shown, collated in the app's language; the codes go back as the catalog has them. */
internal fun lists(
    languages: List<CatalogLanguage>,
    query: String,
    selected: String?,
    phone: List<String>,
    locale: Locale,
): Pair<ImmutableList<LanguageRow>, ImmutableList<LanguageRow>> {
    val collator = Collator.getInstance(locale)
    val rows = languages.map { LanguageRow(it.code, languageName(it.code, locale, it.displayName)) }.sortedWith(compareBy(collator) { it.name })
    if (query.isNotBlank()) {
        val found = rows.filter { row ->
            val native = Locale.forLanguageTag(row.code).let { it.getDisplayName(it) }
            LanguageSearch.matches(query, row.code, row.name, native)
        }
        return persistentListOf<LanguageRow>() to found.toImmutableList()
    }
    // Keyboards' languages aren't read: a normal app may not see them without a <queries> entry
    val suggestedCodes = LanguageCodes.suggested(selected, phone, keyboards = emptyList(), catalog = languages.map { it.code }, limit = SUGGESTED)
    val suggested = suggestedCodes.mapNotNull { code -> rows.find { it.code == code } }
    return suggested.toImmutableList() to rows.filterNot { it in suggested }.toImmutableList()
}

private const val SUGGESTED = 5

@ContributesNode(SessionScope::class)
@AssistedInject
class LanguagePickerNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: LanguagePickerPresenter.Factory,
) : Node(buildContext, plugins = plugins) {
    data class Inputs(val agentId: AgentId, val kind: RoomToolKind, val selected: String?) : NodeInputs

    fun interface Callback : Plugin {
        fun onLanguage(code: String)
    }

    private val presenter = inputs<Inputs>().let {
        presenterFactory.create(inputs<ToolsRoom>(), it.agentId, it.kind, it.selected, callback<Callback>()::onLanguage)
    }

    @Composable
    override fun View(modifier: Modifier) {
        LanguagePickerView(state = presenter.present(), onBackClick = ::navigateUp, modifier = modifier)
    }
}

@Composable
fun LanguagePickerView(state: LanguagePickerState, onBackClick: () -> Unit, modifier: Modifier = Modifier) {
    Scaffold(
        modifier = modifier,
        topBar = { TopAppBar(titleStr = stringResource(SpiralStrings.screen_language_picker_title), navigationIcon = { BackButton(onClick = onBackClick) }) },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TextField(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                state = rememberSpiralTextFieldState(state.query) { state.eventSink(LanguagePickerEvent.Search(it)) },
                placeholder = stringResource(CommonStrings.action_search),
                lineLimits = TextFieldLineLimits.SingleLine,
            )
            if (state.suggested.isEmpty() && state.all.isEmpty()) {
                Text(
                    modifier = Modifier.padding(16.dp),
                    text = stringResource(SpiralStrings.screen_language_picker_empty),
                    color = ElementTheme.colors.textSecondary,
                )
            }
            val hasHeaders = state.query.isBlank()
            val suggestedTitle = stringResource(SpiralStrings.screen_language_picker_suggested_section).takeIf { hasHeaders }
            val allTitle = stringResource(SpiralStrings.screen_language_picker_all_section).takeIf { hasHeaders }
            LazyColumn {
                section("suggested", suggestedTitle, state.suggested, state)
                section("all", allTitle, state.all, state)
            }
        }
    }
}

private fun LazyListScope.section(key: String, title: String?, rows: List<LanguageRow>, state: LanguagePickerState) {
    if (rows.isEmpty()) return
    title?.let { item(key = "header-$key") { ListSectionHeader(title = it, hasDivider = key != "suggested") } }
    items(rows, key = { "$key-${it.code}" }) { row ->
        ListItem(
            leadingContent = ListItemContent.RadioButton(selected = row.code == state.selected),
            onClick = { state.eventSink(LanguagePickerEvent.Pick(row.code)) },
        ) {
            Text(row.name)
        }
    }
}

class LanguagePickerStatePreviewParam : PreviewParameterProvider<LanguagePickerState> {
    override val values = sequenceOf(
        LanguagePickerState(
            "",
            "uk",
            persistentListOf(LanguageRow("uk", "Ukrainian"), LanguageRow("en", "English")),
            persistentListOf(LanguageRow("de", "German")),
            {}
        ),
        LanguagePickerState("zz", null, persistentListOf(), persistentListOf(), {}),
    )
}

@PreviewsDayNight
@Composable
internal fun LanguagePickerViewPreview(@PreviewParameter(LanguagePickerStatePreviewParam::class) state: LanguagePickerState) = ElementPreview {
    LanguagePickerView(state = state, onBackClick = {})
}
