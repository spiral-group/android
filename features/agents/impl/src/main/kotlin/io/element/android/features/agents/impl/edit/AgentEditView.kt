/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.edit

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.dialogs.SaveChangesDialog
import io.element.android.libraries.designsystem.modifiers.clearFocusOnTap
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.theme.components.rememberSpiralTextFieldState
import io.element.android.libraries.matrix.ui.components.AvatarActionBottomSheet
import io.element.android.libraries.matrix.ui.components.AvatarPickerState
import io.element.android.libraries.matrix.ui.components.AvatarPickerView
import io.element.android.libraries.permissions.api.PermissionsView
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

/** The agent's picture and name (W5 § 4.2). Cancel takes Back's place while there is something to save. */
@Composable
fun AgentEditView(
    state: AgentEditState,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    var isAvatarSheetVisible by remember { mutableStateOf(false) }
    BackHandler { state.eventSink(AgentEditEvent.Back) }
    Scaffold(
        modifier = modifier.clearFocusOnTap(focusManager),
        topBar = {
            TopAppBar(
                titleStr = stringResource(SpiralStrings.screen_agent_edit_title),
                navigationIcon = {
                    if (state.canSave) {
                        TextButton(text = stringResource(CommonStrings.action_cancel), onClick = { state.eventSink(AgentEditEvent.Back) })
                    } else {
                        BackButton(onClick = { state.eventSink(AgentEditEvent.Back) })
                    }
                },
                actions = {
                    TextButton(
                        text = stringResource(CommonStrings.action_save),
                        enabled = state.canSave,
                        onClick = {
                            focusManager.clearFocus()
                            state.eventSink(AgentEditEvent.Save)
                        },
                        modifier = Modifier.testTag(TestTags.spiralAgentEditSave),
                    )
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(horizontal = 16.dp)
                .imePadding()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(modifier = Modifier.height(24.dp))
            AvatarPickerView(
                state = AvatarPickerState.Selected(
                    avatarData = AvatarData(id = state.avatarId, name = state.name, url = state.avatarUrl, size = AvatarSize.EditRoomDetails),
                    type = AvatarType.User,
                ),
                onClick = {
                    focusManager.clearFocus()
                    isAvatarSheetVisible = true
                },
            )
            state.userId?.let {
                Text(
                    text = it.value,
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            Spacer(modifier = Modifier.height(32.dp))
            TextField(
                label = stringResource(SpiralStrings.screen_agent_edit_display_name_section),
                state = rememberSpiralTextFieldState(state.name) { state.eventSink(AgentEditEvent.NameChanged(it)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                // Closed until the bounds are known: a name can't be checked without them
                enabled = state.nameBounds is AsyncData.Success,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(TestTags.spiralAgentEditName),
            )
            if (state.nameBounds is AsyncData.Failure) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(SpiralStrings.screen_agent_edit_load_failure),
                        style = ElementTheme.typography.fontBodyMdRegular,
                        color = ElementTheme.colors.textCriticalPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(text = stringResource(CommonStrings.action_retry), onClick = { state.eventSink(AgentEditEvent.RetryBounds) })
                }
            }
        }
    }
    AvatarActionBottomSheet(
        actions = state.avatarActions,
        isVisible = isAvatarSheetVisible,
        onDismiss = { isAvatarSheetVisible = false },
        onSelectAction = { state.eventSink(AgentEditEvent.HandleAvatarAction(it)) },
    )
    SaveDialogs(state = state, onDone = onDone)
    PermissionsView(state = state.cameraPermissionState)
}

@Composable
private fun SaveDialogs(state: AgentEditState, onDone: () -> Unit) {
    when (val save = state.save) {
        AsyncAction.Uninitialized -> Unit
        AsyncAction.Loading -> ProgressDialog()
        is AsyncAction.Confirming -> SaveChangesDialog(
            onSaveClick = { state.eventSink(AgentEditEvent.Save) },
            onDiscardClick = { state.eventSink(AgentEditEvent.Back) },
            onDismiss = { state.eventSink(AgentEditEvent.ClearError) },
        )
        is AsyncAction.Failure -> {
            val reason = (save.error as? AgentEditFailure)?.reason ?: AgentEditFailure.Reason.Save
            val refusal = reason.refusal()
            val failure = stringResource(
                if (reason == AgentEditFailure.Reason.AvatarUpload) SpiralStrings.screen_agent_edit_avatar_failure else SpiralStrings.screen_agent_edit_failure
            )
            ErrorDialog(
                // A refusal says why under the failure; any other failure is the failure alone
                title = refusal?.let { failure },
                content = refusal?.let { stringResource(it) } ?: failure,
                submitText = stringResource(CommonStrings.action_ok),
                onSubmit = { state.eventSink(AgentEditEvent.ClearError) },
            )
        }
        is AsyncAction.Success -> {
            val latestOnDone by rememberUpdatedState(onDone)
            LaunchedEffect(Unit) { latestOnDone() }
        }
    }
}

private fun AgentEditFailure.Reason.refusal(): Int? = when (this) {
    AgentEditFailure.Reason.NameReserved -> SpiralStrings.error_agent_name_reserved
    AgentEditFailure.Reason.NameInvalidCharacters -> SpiralStrings.error_agent_name_invalid_characters
    AgentEditFailure.Reason.NameUnchecked -> SpiralStrings.error_agent_name_unchecked
    AgentEditFailure.Reason.AvatarUpload, AgentEditFailure.Reason.Save -> null
}

@PreviewsDayNight
@Composable
internal fun AgentEditViewPreview(@PreviewParameter(AgentEditStatePreviewParam::class) state: AgentEditState) = ElementPreview {
    AgentEditView(state = state, onDone = {})
}
