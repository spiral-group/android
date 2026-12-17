/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.utils

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.theme.components.SimpleAlertDialogContent
import io.element.android.libraries.designsystem.theme.components.Text

/**
 * Element's confirmation dialog whose confirming tap is protected (security baseline F13): its own buttons take no modifier, so its
 * content drops an obscured touch, and the reason shows inside the dialog under its words, above the buttons; its place is held, so the
 * buttons never move.
 */
@Composable
fun ObscuredTouchConfirmationDialog(
    content: String,
    submitText: String,
    cancelText: String,
    onSubmitClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    notice: ObscuredTouchNotice = rememberObscuredTouchNotice(),
) {
    BasicAlertDialog(modifier = modifier.dropObscuredTouches(notice), onDismissRequest = onDismiss) {
        ObscuredTouchConfirmationDialogContent(
            content = content,
            submitText = submitText,
            cancelText = cancelText,
            onSubmitClick = onSubmitClick,
            onCancelClick = onDismiss,
            title = title,
            notice = notice,
        )
    }
}

@Composable
internal fun ObscuredTouchConfirmationDialogContent(
    content: String,
    submitText: String,
    cancelText: String,
    onSubmitClick: () -> Unit,
    onCancelClick: () -> Unit,
    title: String?,
    notice: ObscuredTouchNotice,
) {
    SimpleAlertDialogContent(
        title = title,
        submitText = submitText,
        onSubmitClick = onSubmitClick,
        cancelText = cancelText,
        onCancelClick = onCancelClick,
    ) {
        // One scrolling column at a large font: the words are never cut by the reason's held place, and as the reason shows it is brought
        // into view; the dialog's height doesn't change, so its buttons don't move
        val messageInView = remember { BringIntoViewRequester() }
        LaunchedEffect(notice.isShown) {
            if (notice.isShown) messageInView.bringIntoView()
        }
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
            Text(text = content, style = ElementTheme.typography.fontBodyMdRegular)
            ObscuredTouchMessage(
                notice = notice,
                modifier = Modifier.bringIntoViewRequester(messageInView),
                padding = PaddingValues(top = 12.dp),
            )
        }
    }
}
