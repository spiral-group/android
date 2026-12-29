/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.agents.impl.common.AfterPlaceholderDelay
import io.element.android.features.agents.impl.common.AgentSettingsSection
import io.element.android.features.agents.impl.common.PlaceholderBar
import io.element.android.features.agents.impl.common.languageName
import io.element.android.features.agents.impl.common.loadingSemantics
import io.element.android.features.agents.impl.common.silentPlaceholder
import io.element.android.features.agents.impl.common.title
import io.element.android.libraries.agents.api.model.VisitorPolicy
import io.element.android.libraries.agents.api.model.VoiceLanguage
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.dialogs.SaveChangesDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.components.list.RadioButtonListItem
import io.element.android.libraries.designsystem.components.list.SwitchListItem
import io.element.android.libraries.designsystem.components.preferences.DropdownOption
import io.element.android.libraries.designsystem.modifiers.clearFocusOnTap
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.SpiralPreferenceDropdown
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.ListSupportingText
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.designsystem.theme.components.TextFieldValidity
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.theme.components.rememberSpiralTextFieldState
import io.element.android.libraries.designsystem.theme.placeholderBackground
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/** One of an agent's settings pages (W5 § 4.3). Choices apply at once; texts save with Save. */
@Composable
fun AgentSettingsView(
    state: AgentSettingsState,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    val snackbarHostState = rememberSnackbarHostState(snackbarMessage = state.snackbarMessage)
    BackHandler { state.eventSink(AgentSettingsEvent.Back) }
    Scaffold(
        modifier = modifier.clearFocusOnTap(focusManager),
        topBar = {
            TopAppBar(
                titleStr = stringResource(state.section.title()),
                navigationIcon = {
                    if (state.canSave) {
                        TextButton(text = stringResource(CommonStrings.action_cancel), onClick = { state.eventSink(AgentSettingsEvent.Back) })
                    } else {
                        BackButton(onClick = { state.eventSink(AgentSettingsEvent.Back) })
                    }
                },
                actions = {
                    if (state.hasText) {
                        TextButton(
                            text = stringResource(CommonStrings.action_save),
                            enabled = state.canSave,
                            onClick = {
                                focusManager.clearFocus()
                                state.eventSink(AgentSettingsEvent.Save)
                            },
                            modifier = Modifier.testTag(TestTags.spiralAgentSettingsSave),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState()),
        ) {
            if (state.isUnavailable) {
                FailureRow(onRetry = { state.eventSink(AgentSettingsEvent.Retry) })
            } else {
                when (state.section) {
                    AgentSettingsSection.People -> PeoplePage(state)
                    AgentSettingsSection.Character -> CharacterPage(state)
                    AgentSettingsSection.Calls -> LanguageSection(
                        language = state.language,
                        isFirst = true,
                        onSelect = { state.eventSink(AgentSettingsEvent.SetLanguage(it)) },
                    )
                }
                // Last, so that nothing moves: the values stay, and the store keeps trying
                if (state.areBoundsFailed) {
                    FailureRow(onRetry = { state.eventSink(AgentSettingsEvent.Retry) })
                }
            }
        }
    }
    SaveDialogs(state = state, onDone = onDone)
}

@Composable
private fun PeoplePage(state: AgentSettingsState) {
    val policy = state.policy
    if (policy != SettingSlot.Hidden) {
        ListSectionHeader(title = stringResource(SpiralStrings.screen_agent_settings_visitor_section), hasDivider = false)
        VisitorPolicy.entries.forEach { option ->
            RadioButtonListItem(
                headline = stringResource(option.title()),
                supportingText = stringResource(option.description()),
                // Unread: none is picked, and none takes a tap
                selected = (policy as? SettingSlot.Shown)?.value == option,
                enabled = (policy as? SettingSlot.Shown)?.isEnabled == true,
                onSelect = { state.eventSink(AgentSettingsEvent.SetPolicy(option)) },
            )
        }
    }
    state.texts[PersonaField.VisitorGreeting]?.let { text ->
        PersonaTextSection(
            field = PersonaField.VisitorGreeting,
            text = text,
            hasDivider = policy != SettingSlot.Hidden,
            isAnnounced = true,
            onChange = { state.eventSink(AgentSettingsEvent.TextChanged(PersonaField.VisitorGreeting, it)) },
        )
    }
    SearchSection(
        search = state.search,
        // The page's one «Loading…» is the text's, when there is one
        isAnnounced = state.texts.isEmpty(),
        onChange = { state.eventSink(AgentSettingsEvent.SetSearch(it)) },
    )
}

@Composable
private fun CharacterPage(state: AgentSettingsState) {
    state.texts[PersonaField.OwnerDisplayName]?.let { text ->
        PersonaTextSection(
            field = PersonaField.OwnerDisplayName,
            text = text,
            hasDivider = false,
            isAnnounced = true,
            onChange = { state.eventSink(AgentSettingsEvent.TextChanged(PersonaField.OwnerDisplayName, it)) },
        )
    }
    state.texts[PersonaField.Tone]?.let { tone ->
        ToneSection(
            tone = tone,
            savedTone = state.savedTone,
            isCustom = state.isToneCustom,
            isEnabled = tone.isEditable && !state.isWriting,
            onSelect = { state.eventSink(AgentSettingsEvent.SelectTone(it)) },
            onChange = { state.eventSink(AgentSettingsEvent.TextChanged(PersonaField.Tone, it)) },
        )
    }
    state.texts[PersonaField.Greeting]?.let { text ->
        PersonaTextSection(
            field = PersonaField.Greeting,
            text = text,
            hasDivider = true,
            isAnnounced = false,
            onChange = { state.eventSink(AgentSettingsEvent.TextChanged(PersonaField.Greeting, it)) },
        )
    }
}

/** The header names the field; under it the counter, which says when the text is why Save is off. */
@Composable
private fun PersonaTextSection(
    field: PersonaField,
    text: PersonaText,
    hasDivider: Boolean,
    onChange: (String) -> Unit,
    isAnnounced: Boolean,
) {
    ListSectionHeader(title = stringResource(field.title()), hasDivider = hasDivider)
    PersonaTextField(field = field, text = text, onChange = onChange, isAnnounced = isAnnounced)
}

/** Between two sections that have no title. */
@Composable
private fun SectionDivider() {
    HorizontalDivider(modifier = Modifier.padding(top = 16.dp))
}

@Composable
private fun PersonaTextField(
    field: PersonaField,
    text: PersonaText,
    onChange: (String) -> Unit,
    isAnnounced: Boolean,
) {
    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
        if (text.value == null) {
            // The field's frame, its text not read yet
            AfterPlaceholderDelay(modifier = if (isAnnounced) Modifier.loadingSemantics() else Modifier.silentPlaceholder()) {
                Box(contentAlignment = Alignment.CenterStart) {
                    TextField(state = rememberTextFieldState(), enabled = false, modifier = Modifier.fillMaxWidth())
                    PlaceholderBar(style = ElementTheme.typography.fontBodyLgRegular, width = 180.dp, modifier = Modifier.padding(start = 16.dp))
                }
            }
        } else {
            TextField(
                state = rememberSpiralTextFieldState(text.value, onChange),
                enabled = text.isEditable,
                // The header over it is drawn apart: an emptied field says its name with its placeholder, as text, so that a screen
                // reader still reads and selects the typed words (a description would replace them)
                placeholder = stringResource(field.title()),
                validity = if (text.issue != null) TextFieldValidity.Invalid else TextFieldValidity.None,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(field.testTag()),
            )
        }
        LimitFooter(text = text)
    }
}

/** Without its limit the counter is a slot: a made-up number is never read. */
@Composable
private fun LimitFooter(text: PersonaText) {
    val style = ElementTheme.typography.fontBodySmRegular
    val modifier = Modifier.padding(top = 4.dp, start = 16.dp, end = 16.dp)
    if (text.max == null || !text.isEditable) {
        PlaceholderBar(style = style, width = 48.dp, modifier = modifier.silentPlaceholder())
    } else {
        Text(
            text = when (text.issue) {
                PersonaIssue.Empty -> stringResource(SpiralStrings.screen_agent_edit_persona_empty)
                PersonaIssue.TooLong -> stringResource(SpiralStrings.screen_agent_edit_persona_too_long, text.count, text.max)
                null -> stringResource(SpiralStrings.screen_agent_edit_persona_counter, text.count, text.max)
            },
            style = style,
            color = if (text.issue == null) ElementTheme.colors.textSecondary else ElementTheme.colors.textCriticalPrimary,
            modifier = modifier,
        )
    }
}

/** A choice of four presets and «Your own», which opens the field; the wire takes the preset's words in the app's language. */
@Composable
private fun ToneSection(
    tone: PersonaText,
    savedTone: String?,
    isCustom: Boolean,
    isEnabled: Boolean,
    onSelect: (String?) -> Unit,
    onChange: (String) -> Unit,
) {
    val words = TonePreset.entries.associateWith { stringResource(it.words) }
    val options = remember(words) { (TonePreset.entries.map { ToneOption(it, words.getValue(it)) } + ToneOption(null, null)).toImmutableList() }
    val title = stringResource(SpiralStrings.screen_agent_edit_persona_tone)
    Column {
        SectionDivider()
        val value = tone.value
        if (value == null) {
            UnreadValueRow(title = title, isAnnounced = false)
        } else {
            val preset = if (isCustom) null else TonePreset.matching(savedTone ?: value, words::getValue)
            SpiralPreferenceDropdown(
                title = title,
                selectedOption = options.first { it.preset == preset },
                options = options,
                onSelectOption = { onSelect(it.words) },
                enabled = isEnabled,
                modifier = Modifier.testTag(TestTags.spiralAgentSettingsTone),
            )
            if (preset == null) {
                PersonaTextField(field = PersonaField.Tone, text = tone, onChange = onChange, isAnnounced = false)
            }
        }
    }
}

/** `null`: «Your own». */
private data class ToneOption(val preset: TonePreset?, val words: String?) : DropdownOption {
    @Composable
    override fun getText(): String = words ?: stringResource(SpiralStrings.screen_agent_edit_tone_custom)
}

@Composable
private fun SearchSection(
    search: SettingSlot<Boolean>,
    isAnnounced: Boolean,
    onChange: (Boolean) -> Unit,
) {
    if (search == SettingSlot.Hidden) return
    val title = stringResource(SpiralStrings.screen_agent_settings_show_in_search)
    SectionDivider()
    when (search) {
        is SettingSlot.Shown -> SwitchListItem(
            headline = title,
            value = search.value,
            onChange = onChange,
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Search())),
            enabled = search.isEnabled,
            modifier = Modifier.testTag(TestTags.spiralAgentSettingsSearch),
        )
        // Not known yet, so neither on nor off
        SettingSlot.Unread -> ListItem(
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Search())),
            trailingContent = ListItemContent.Custom {
                AfterPlaceholderDelay(modifier = if (isAnnounced) Modifier.loadingSemantics() else Modifier.silentPlaceholder()) {
                    Box(
                        modifier = Modifier
                            .size(width = 52.dp, height = 32.dp)
                            .background(ElementTheme.colors.placeholderBackground, CircleShape)
                    )
                }
            },
            enabled = false,
        ) {
            Text(title)
        }
    }
    ListSupportingText(text = stringResource(SpiralStrings.screen_agent_settings_show_in_search_footer))
}

@Composable
private fun LanguageSection(
    language: SettingSlot<VoiceLanguage>,
    isFirst: Boolean,
    onSelect: (VoiceLanguage) -> Unit,
) {
    if (language == SettingSlot.Hidden) return
    val title = stringResource(SpiralStrings.screen_agent_edit_voice_language)
    if (!isFirst) SectionDivider()
    when (language) {
        is SettingSlot.Shown -> {
            val options = voiceLanguageOptions()
            SpiralPreferenceDropdown(
                title = title,
                selectedOption = options.first { it.language == language.value },
                options = options,
                onSelectOption = { onSelect(it.language) },
                enabled = language.isEnabled,
                icon = CompoundIcons.VoiceCall(),
                modifier = Modifier.testTag(TestTags.spiralAgentSettingsLanguage),
            )
        }
        SettingSlot.Unread -> UnreadValueRow(title = title, isAnnounced = true)
    }
    ListSupportingText(text = stringResource(SpiralStrings.screen_agent_edit_voice_language_footer))
}

/** Each language by its own name in the app's language, capitalised as a menu item: «Ukrainian», «Українська». */
@Composable
private fun voiceLanguageOptions(): ImmutableList<VoiceLanguageOption> {
    val appLocale = LocalConfiguration.current.locales[0]
    return remember(appLocale) {
        VoiceLanguage.entries.map { VoiceLanguageOption(it, languageName(it.tag(), appLocale)) }.toImmutableList()
    }
}

private data class VoiceLanguageOption(val language: VoiceLanguage, val name: String) : DropdownOption {
    @Composable
    override fun getText(): String = name
}

internal fun VoiceLanguage.tag(): String = when (this) {
    VoiceLanguage.Ukrainian -> "uk"
    VoiceLanguage.Russian -> "ru"
    VoiceLanguage.English -> "en"
}

/** A row whose value isn't read yet: the title, and a slot where the value will be. */
@Composable
private fun UnreadValueRow(title: String, isAnnounced: Boolean) {
    ListItem(
        trailingContent = ListItemContent.Custom {
            AfterPlaceholderDelay(modifier = if (isAnnounced) Modifier.loadingSemantics() else Modifier.silentPlaceholder()) {
                PlaceholderBar(style = ElementTheme.typography.fontBodyMdRegular, width = 96.dp)
            }
        },
        enabled = false,
    ) {
        Text(title)
    }
}

@Composable
private fun FailureRow(onRetry: () -> Unit) {
    ListItem(
        supportingContent = null,
        trailingContent = ListItemContent.Custom {
            TextButton(text = stringResource(CommonStrings.action_retry), onClick = onRetry)
        },
    ) {
        Text(
            text = stringResource(SpiralStrings.screen_agent_edit_load_failure),
            color = ElementTheme.colors.textCriticalPrimary,
        )
    }
}

@Composable
private fun SaveDialogs(state: AgentSettingsState, onDone: () -> Unit) {
    when (state.save) {
        AsyncAction.Uninitialized -> Unit
        AsyncAction.Loading -> ProgressDialog()
        is AsyncAction.Confirming -> SaveChangesDialog(
            onSaveClick = { state.eventSink(AgentSettingsEvent.Save) },
            onDiscardClick = { state.eventSink(AgentSettingsEvent.Back) },
            onDismiss = { state.eventSink(AgentSettingsEvent.ClearError) },
        )
        // Never the server's own words (W5 § 1.1)
        is AsyncAction.Failure -> ErrorDialog(
            content = stringResource(SpiralStrings.screen_agent_edit_failure),
            submitText = stringResource(CommonStrings.action_ok),
            onSubmit = { state.eventSink(AgentSettingsEvent.ClearError) },
        )
        is AsyncAction.Success -> {
            val latestOnDone by rememberUpdatedState(onDone)
            LaunchedEffect(Unit) { latestOnDone() }
        }
    }
}

private fun PersonaField.testTag() = when (this) {
    PersonaField.OwnerDisplayName -> TestTags.spiralAgentSettingsOwnerName
    PersonaField.Tone -> TestTags.spiralAgentSettingsToneText
    PersonaField.Greeting -> TestTags.spiralAgentSettingsGreeting
    PersonaField.VisitorGreeting -> TestTags.spiralAgentSettingsVisitorGreeting
}

private fun PersonaField.title(): Int = when (this) {
    PersonaField.OwnerDisplayName -> SpiralStrings.screen_agent_edit_persona_owner_name
    PersonaField.Tone -> SpiralStrings.screen_agent_edit_persona_tone
    PersonaField.Greeting -> SpiralStrings.screen_agent_edit_persona_greeting
    PersonaField.VisitorGreeting -> SpiralStrings.screen_agent_edit_persona_visitor_greeting
}

private fun VisitorPolicy.title(): Int = when (this) {
    VisitorPolicy.AskFirst -> SpiralStrings.screen_agent_settings_visitor_ask_first
    VisitorPolicy.Reply -> SpiralStrings.screen_agent_settings_visitor_reply
    VisitorPolicy.Off -> SpiralStrings.screen_agent_settings_visitor_off
}

private fun VisitorPolicy.description(): Int = when (this) {
    VisitorPolicy.AskFirst -> SpiralStrings.screen_agent_settings_visitor_ask_first_description
    VisitorPolicy.Reply -> SpiralStrings.screen_agent_settings_visitor_reply_description
    VisitorPolicy.Off -> SpiralStrings.screen_agent_settings_visitor_off_description
}

@PreviewsDayNight
@Composable
internal fun AgentSettingsViewPreview(@PreviewParameter(AgentSettingsStatePreviewParam::class) state: AgentSettingsState) = ElementPreview {
    AgentSettingsView(state = state, onDone = {})
}
