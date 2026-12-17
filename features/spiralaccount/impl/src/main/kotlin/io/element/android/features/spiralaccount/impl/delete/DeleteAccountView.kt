/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.delete

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.dialogs.TextFieldDialog
import io.element.android.libraries.designsystem.components.visuallist.VisualList
import io.element.android.libraries.designsystem.components.visuallist.VisualListItemData
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.spiralReadableWidth
import io.element.android.libraries.designsystem.text.buildAnnotatedStringWithStyledPart
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.persistentListOf

/**
 * Delete account (W10 § 8.9): what it does, in Spiral's words, and one destructive button at the bottom. No erase switch and no password:
 * a Spiral account always erases. Element's layout (`AccountDeactivationView`).
 */
@Composable
fun DeleteAccountView(
    state: DeleteAccountState,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // The request is away: nothing leaves this page until it answers
    BackHandler(enabled = state.isDeleting) {}
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                navigationIcon = { BackButton(onClick = onBackClick, enabled = !state.isDeleting) },
                titleStr = stringResource(SpiralStrings.spiral_screen_deactivate_account_title),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .spiralReadableWidth()
                    .padding(vertical = 16.dp, horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Consequences()
            }
            Button(
                text = stringResource(CommonStrings.action_delete_account),
                destructive = true,
                showProgress = state.isDeleting,
                enabled = !state.isDeleting,
                modifier = Modifier
                    .spiralReadableWidth()
                    .fillMaxWidth()
                    .padding(16.dp)
                    .testTag(TestTags.spiralDeleteAccountButton),
                onClick = { state.eventSink(DeleteAccountEvent.Delete) },
            )
        }
    }
    Dialogs(state)
}

@Composable
private fun Consequences() {
    Text(
        text = buildAnnotatedStringWithStyledPart(
            SpiralStrings.screen_deactivate_account_spiral_description,
            SpiralStrings.screen_deactivate_account_spiral_description_bold_part,
            color = ElementTheme.colors.textSecondary,
            bold = true,
            underline = false,
        ),
        style = ElementTheme.typography.fontBodyMdRegular,
        color = ElementTheme.colors.textSecondary,
    )
    val erased = CompoundIcons.Close()
    VisualList(
        items = persistentListOf(
            VisualListItemData(
                message = buildAnnotatedStringWithStyledPart(
                    SpiralStrings.screen_deactivate_account_spiral_list_item_1,
                    SpiralStrings.screen_deactivate_account_spiral_list_item_1_bold_part,
                    color = ElementTheme.colors.textSecondary,
                    bold = true,
                    underline = false,
                ),
                iconComposable = { ItemIcon(erased, ElementTheme.colors.iconCriticalPrimary) },
            ),
            VisualListItemData(
                message = stringResource(SpiralStrings.screen_deactivate_account_spiral_list_item_2),
                iconComposable = { ItemIcon(erased, ElementTheme.colors.iconCriticalPrimary) },
            ),
            VisualListItemData(
                message = stringResource(SpiralStrings.screen_deactivate_account_spiral_list_item_3),
                iconComposable = { ItemIcon(erased, ElementTheme.colors.iconCriticalPrimary) },
            ),
            VisualListItemData(
                message = stringResource(SpiralStrings.screen_deactivate_account_spiral_list_item_assistant),
                iconComposable = { ItemIcon(erased, ElementTheme.colors.iconCriticalPrimary) },
            ),
            VisualListItemData(
                message = stringResource(SpiralStrings.screen_deactivate_account_spiral_list_item_messages),
                iconComposable = { ItemIcon(CompoundIcons.Check(), ElementTheme.colors.iconSuccessPrimary) },
            ),
        ),
        textStyle = ElementTheme.typography.fontBodyMdRegular,
        textColor = ElementTheme.colors.textSecondary,
        iconTint = ElementTheme.colors.iconSuccessPrimary,
        backgroundColor = Color.Transparent,
    )
}

@Composable
private fun ItemIcon(icon: ImageVector, tint: Color) {
    Icon(modifier = Modifier.size(20.dp), imageVector = icon, contentDescription = null, tint = tint)
}

@Composable
private fun Dialogs(state: DeleteAccountState) {
    val dismiss = { state.eventSink(DeleteAccountEvent.Dismiss) }
    when {
        state.isDeleting -> ProgressDialog(text = stringResource(CommonStrings.common_please_wait))
        state.failure != null -> ErrorDialog(
            title = stringResource(CommonStrings.error_unknown),
            content = stringResource(
                when (state.failure) {
                    DeletionFailure.Offline -> SpiralStrings.screen_deactivate_account_spiral_offline
                    DeletionFailure.Refused -> SpiralStrings.screen_deactivate_account_spiral_failed
                }
            ),
            onSubmit = dismiss,
        )
        else -> when (val dialog = state.dialog) {
            DeleteAccountDialog.None -> Unit
            DeleteAccountDialog.Confirm -> ConfirmationDialog(
                title = stringResource(SpiralStrings.spiral_screen_deactivate_account_title),
                content = stringResource(SpiralStrings.screen_deactivate_account_spiral_confirm),
                submitText = stringResource(SpiralStrings.screen_deactivate_account_spiral_delete),
                destructiveSubmit = true,
                onSubmitClick = { state.eventSink(DeleteAccountEvent.Confirm) },
                onDismiss = dismiss,
            )
            is DeleteAccountDialog.TypeHandle -> TextFieldDialog(
                title = stringResource(SpiralStrings.spiral_screen_deactivate_account_title),
                content = stringResource(SpiralStrings.screen_deactivate_account_spiral_handle_prompt, dialog.handle),
                value = null,
                placeholder = stringResource(SpiralStrings.screen_deactivate_account_spiral_handle_placeholder),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Done,
                ),
                submitText = stringResource(SpiralStrings.screen_deactivate_account_spiral_delete),
                destructiveSubmit = true,
                onSubmit = { state.eventSink(DeleteAccountEvent.SubmitHandle(it)) },
                onDismissRequest = dismiss,
            )
            DeleteAccountDialog.HandleMismatch -> ErrorDialog(
                title = stringResource(SpiralStrings.spiral_screen_deactivate_account_title),
                content = stringResource(SpiralStrings.screen_deactivate_account_spiral_handle_mismatch),
                onSubmit = dismiss,
            )
        }
    }
}

internal class DeleteAccountStatePreviewParam : PreviewParameterProvider<DeleteAccountState> {
    override val values = sequenceOf(
        aDeleteAccountState(),
        aDeleteAccountState(dialog = DeleteAccountDialog.Confirm),
        aDeleteAccountState(dialog = DeleteAccountDialog.HandleMismatch),
        aDeleteAccountState(isDeleting = true),
        aDeleteAccountState(failure = DeletionFailure.Refused),
        aDeleteAccountState(failure = DeletionFailure.Offline),
    )
}

internal fun aDeleteAccountState(
    dialog: DeleteAccountDialog = DeleteAccountDialog.None,
    isDeleting: Boolean = false,
    failure: DeletionFailure? = null,
) = DeleteAccountState(dialog = dialog, isDeleting = isDeleting, failure = failure, eventSink = {})

@PreviewsDayNight
@Composable
internal fun DeleteAccountViewPreview(@PreviewParameter(DeleteAccountStatePreviewParam::class) state: DeleteAccountState) = ElementPreview {
    DeleteAccountView(state = state, onBackClick = {})
}

/**
 * The typed handle's dialog on its own: the accessibility check's test window never settles on upstream's `ListDialog` (its measure
 * loops in Robolectric), so this state is drawn here, outside the recorded previews that the check reads.
 */
@Composable
private fun DeleteAccountHandleDialog(handle: String) {
    DeleteAccountView(state = aDeleteAccountState(dialog = DeleteAccountDialog.TypeHandle(handle)), onBackClick = {})
}

@PreviewsDayNight
@Composable
internal fun DeleteAccountHandleDialogPreview() = ElementPreview {
    DeleteAccountHandleDialog("@alice")
}
