/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.form

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.roomtools.api.words.kindTitle
import io.element.android.features.roomtools.api.words.languageName
import io.element.android.features.roomtools.api.words.writeErrorText
import io.element.android.features.roomtools.impl.common.AfterPlaceholderDelay
import io.element.android.features.roomtools.impl.common.loadingSemantics
import io.element.android.features.roomtools.impl.kinds.TitleWithSubtitle
import io.element.android.features.roomtools.impl.sheet.RetryRow
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolForm
import io.element.android.libraries.agents.api.tools.ToolFormScope
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListItemStyle
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.ListSupportingText
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.theme.components.rememberSpiralTextFieldState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

/** Element's preference list with Spiral's tokens: example, What, Who or the call's row, Turn off. */
@Composable
fun ToolFormView(
    state: ToolFormState,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { TitleWithSubtitle(kindTitle(state.kind), state.agentName) },
                navigationIcon = { BackButton(onClick = onBackClick) },
                actions = {
                    TextButton(
                        modifier = Modifier.testTag(TestTags.spiralRoomToolsConfirm),
                        text = stringResource(if (state.isEdit) CommonStrings.action_save else SpiralStrings.screen_arm_tool_confirm),
                        enabled = state.canSubmit,
                        showProgress = state.isWriting,
                        onClick = { state.eventSink(ToolFormEvent.Submit) },
                    )
                },
            )
        },
    ) { padding ->
        val form = state.form
        if (form == null && state.hasLoadFailed) {
            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                RetryRow(text = stringResource(SpiralStrings.screen_agent_sheet_load_failed), onRetry = { state.eventSink(ToolFormEvent.Retry) })
            }
            return@Scaffold
        }
        if (form == null) {
            // Seen only after the delay: the moment the agent's page takes to look its room up shows no spinner that flashes
            Column(modifier = Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
                AfterPlaceholderDelay(modifier = Modifier.loadingSemantics()) {
                    CircularProgressIndicator(modifier = Modifier.padding(24.dp))
                }
            }
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            ToolExample(form = form, languageCatalogName = state.languageCatalogName)
            What(state, form)
            if (state.choosesScope) Who(state, form) else CallAudience(form.kind)
            if (state.isEdit) {
                ListItem(
                    modifier = Modifier.testTag(TestTags.spiralRoomToolsTurnOff),
                    style = ListItemStyle.Destructive,
                    enabled = !state.isWriting,
                    onClick = { state.eventSink(ToolFormEvent.AskTurnOff) },
                ) {
                    Text(stringResource(SpiralStrings.screen_arm_tool_turn_off))
                }
            }
        }
    }
    if (state.isAskingTurnOff) {
        ConfirmationDialog(
            title = stringResource(SpiralStrings.screen_arm_tool_turn_off_confirm_title),
            content = stringResource(SpiralStrings.screen_arm_tool_turn_off_confirm_message),
            submitText = stringResource(SpiralStrings.screen_arm_tool_turn_off),
            destructiveSubmit = true,
            onSubmitClick = { state.eventSink(ToolFormEvent.ConfirmTurnOff) },
            onDismiss = { state.eventSink(ToolFormEvent.CancelTurnOff) },
        )
    }
    when (val alert = state.alert) {
        null -> Unit
        is FormAlert.Refused -> ErrorDialog(content = writeErrorText(alert.error), onSubmit = { state.eventSink(ToolFormEvent.DismissAlert) })
        FormAlert.CatalogFailed -> ErrorDialog(
            content = stringResource(CommonStrings.error_unknown),
            onSubmit = { state.eventSink(ToolFormEvent.DismissAlert) }
        )
    }
}

@Composable
private fun What(state: ToolFormState, form: ToolForm) {
    when {
        state.needsLanguage -> {
            ListSectionHeader(title = stringResource(SpiralStrings.screen_arm_tool_what_section_title))
            val locale = LocalConfiguration.current.locales[0]
            ListItem(
                supportingContent = {
                    Text(
                        form.language.takeIf { it.isNotBlank() }?.let { languageName(it, locale, state.languageCatalogName) }
                        ?: stringResource(SpiralStrings.screen_arm_tool_language_choose)
                    )
                },
                trailingContent = if (state.isLanguageLoading) ListItemContent.Custom { CircularProgressIndicator(modifier = Modifier.size(20.dp)) } else null,
                onClick = { state.eventSink(ToolFormEvent.OpenLanguage) },
            ) {
                Text(stringResource(SpiralStrings.screen_arm_tool_language_label))
            }
        }
        state.needsInstruction -> {
            ListSectionHeader(title = stringResource(SpiralStrings.screen_arm_tool_what_section_title))
            TextField(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                state = rememberSpiralTextFieldState(form.instruction) { state.eventSink(ToolFormEvent.SetInstruction(it)) },
                label = stringResource(SpiralStrings.screen_arm_tool_instruction_label),
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3),
            )
            ListSupportingText(text = stringResource(SpiralStrings.screen_arm_tool_instruction_footer))
        }
        else -> Unit
    }
}

@Composable
private fun Who(state: ToolFormState, form: ToolForm) {
    ListSectionHeader(title = stringResource(SpiralStrings.screen_arm_tool_who_section_title))
    state.offeredScopes.forEach { scope ->
        ListItem(
            leadingContent = ListItemContent.RadioButton(selected = scope == form.scope),
            onClick = { state.eventSink(ToolFormEvent.SetScope(scope)) },
        ) {
            Text(stringResource(scope.title()))
        }
    }
    if (state.showsMembers) {
        ListItem(
            supportingContent = {
                Text(state.memberNames.joinToString(", ").ifEmpty { stringResource(SpiralStrings.screen_arm_tool_members_none) })
            },
            onClick = { state.eventSink(ToolFormEvent.OpenMembers) },
        ) {
            Text(stringResource(SpiralStrings.screen_arm_tool_members_label))
        }
    }
}

@Composable
private fun CallAudience(kind: RoomToolKind) {
    ListItem(
        leadingContent = ListItemContent.Icon(io.element.android.libraries.designsystem.theme.components.IconSource.Vector(CompoundIcons.UserProfile())),
        supportingContent = { Text(stringResource(SpiralStrings.screen_arm_tool_call_audience_subtitle)) },
    ) {
        Text(stringResource(SpiralStrings.screen_arm_tool_call_audience_title))
    }
    when (kind) {
        RoomToolKind.CallSummary -> ListSupportingText(text = stringResource(SpiralStrings.screen_arm_tool_call_summary_disclosure))
        RoomToolKind.CallRecording -> ListSupportingText(text = stringResource(SpiralStrings.screen_arm_tool_call_recording_disclosure))
        else -> Unit
    }
}

private fun ToolFormScope.title(): Int = when (this) {
    ToolFormScope.Anyone -> SpiralStrings.screen_arm_tool_scope_anyone
    ToolFormScope.NonSelfNonOwner -> SpiralStrings.screen_arm_tool_scope_others
    ToolFormScope.OwnerOnly -> SpiralStrings.screen_arm_tool_scope_owner
    ToolFormScope.SpecificSenders -> SpiralStrings.screen_arm_tool_scope_specific
    ToolFormScope.EveryoneExcept -> SpiralStrings.screen_arm_tool_scope_except
}

/**
 * A message and the agent's answer to it, in the chat's style; never a sentence that isn't in the strings. One node for TalkBack, with
 * the hint outside the bubbles.
 */
@Composable
private fun ToolExample(form: ToolForm, languageCatalogName: String?) {
    val locale = LocalConfiguration.current.locales[0]
    val pair: Pair<String, String?> = when (form.kind) {
        RoomToolKind.Translate, RoomToolKind.LiveTranslate -> stringResource(SpiralStrings.screen_tool_example_greeting) to null
        RoomToolKind.Simplify -> stringResource(SpiralStrings.screen_tool_example_message) to stringResource(SpiralStrings.screen_tool_example_simplified)
        RoomToolKind.Correct -> stringResource(SpiralStrings.screen_tool_example_typos) to stringResource(SpiralStrings.screen_tool_example_corrected)
        RoomToolKind.Rephrase -> stringResource(SpiralStrings.screen_tool_example_message) to stringResource(SpiralStrings.screen_tool_example_rephrased)
        RoomToolKind.Summarize -> stringResource(SpiralStrings.screen_tool_example_message) to stringResource(SpiralStrings.screen_tool_example_summary)
        RoomToolKind.Custom -> stringResource(SpiralStrings.screen_tool_example_message) to stringResource(SpiralStrings.screen_tool_example_custom)
        RoomToolKind.CallSummary -> stringResource(SpiralStrings.screen_tool_example_call_summary) to null
        RoomToolKind.CallRecording -> "12:34" to null
    }
    val hint = when (form.kind) {
        RoomToolKind.Translate, RoomToolKind.LiveTranslate -> form.language.takeIf { it.isNotBlank() }
            ?.let { stringResource(SpiralStrings.screen_agent_tools_list_title_translate, languageName(it, locale, languageCatalogName)) }
            ?: stringResource(SpiralStrings.screen_arm_tool_language_choose)
        RoomToolKind.Rephrase -> stringResource(SpiralStrings.screen_tool_example_instruction_polite)
        RoomToolKind.Custom -> stringResource(SpiralStrings.screen_tool_example_instruction_todo)
        else -> null
    }
    val description = listOfNotNull(pair.first, hint, pair.second).joinToString("\n")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
            .clearAndSetSemantics { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Bubble(text = pair.first, isAgent = false, icon = if (form.kind == RoomToolKind.CallRecording) CompoundIcons.MicOn() else null)
        hint?.let { Text(text = it, style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary) }
        pair.second?.let { Bubble(text = it, isAgent = true, icon = null) }
        if (form.kind == RoomToolKind.CallSummary) {
            Bubble(
                text = stringResource(SpiralStrings.screen_tool_example_call_summary_decisions_title) + "\n• " +
                    stringResource(SpiralStrings.screen_tool_example_call_summary_decision) + "\n" +
                    stringResource(SpiralStrings.screen_tool_example_call_summary_action_items_title) + "\n• " +
                    stringResource(SpiralStrings.screen_tool_example_call_summary_action_item),
                isAgent = true,
                icon = CompoundIcons.Document(),
            )
        }
    }
}

@Composable
private fun Bubble(text: String, isAgent: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector?) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = if (isAgent) Arrangement.Start else Arrangement.End) {
        Row(
            modifier = Modifier
                .widthIn(max = 300.dp)
                .background(
                    color = if (isAgent) ElementTheme.colors.bgSubtleSecondary else ElementTheme.colors.bgActionPrimaryRest,
                    shape = RoundedCornerShape(SpiralRadius.bubble),
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            icon?.let {
                Icon(
                imageVector = it,
                contentDescription = null,
                tint = if (isAgent) ElementTheme.colors.iconSecondary else ElementTheme.colors.iconOnSolidPrimary
            )
            }
            Text(
                text = text,
                style = ElementTheme.typography.fontBodyMdRegular,
                color = if (isAgent) ElementTheme.colors.textPrimary else ElementTheme.colors.textOnSolidPrimary,
            )
        }
    }
}

@PreviewsDayNight
@Composable
internal fun ToolFormViewPreview(@PreviewParameter(ToolFormStatePreviewParam::class) state: ToolFormState) = ElementPreview {
    ToolFormView(state = state, onBackClick = {})
}
