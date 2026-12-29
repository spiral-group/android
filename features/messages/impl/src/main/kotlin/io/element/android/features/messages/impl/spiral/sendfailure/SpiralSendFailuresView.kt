/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.sendfailure

import androidx.compose.runtime.Composable
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.ResolveVerifiedUserSendFailureView
import io.element.android.features.messages.impl.timeline.sendfailure.SendFailureDialogView

/** The dialog and the sheet [state] puts up. */
@Composable
fun SpiralSendFailuresView(state: SpiralSendFailuresState) {
    SendFailureDialogView(
        sendFailureDialogState = state.sendFailureDialogState,
        onDismiss = { state.eventSink(SpiralSendFailuresEvent.HideDialog) },
        onRetry = { state.eventSink(SpiralSendFailuresEvent.Retry(it)) },
        onRemoveMessage = { state.eventSink(SpiralSendFailuresEvent.Remove(it)) },
    )
    ResolveVerifiedUserSendFailureView(state = state.resolveState)
}
