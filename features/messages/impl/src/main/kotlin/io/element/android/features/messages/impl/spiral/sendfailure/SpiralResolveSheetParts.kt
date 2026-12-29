/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.sendfailure

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.ResolveVerifiedUserSendFailureEvent
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.ResolveVerifiedUserSendFailureState
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.ResolveVerifiedUserSendFailureView
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.aChangedIdentitySendFailure
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.aResolveVerifiedUserSendFailureState
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.anUnsignedDeviceSendFailure
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * The resolve sheet's third way out (1.0.5; iOS's Discard on `ResolveVerifiedUserSendFailureScreen`), between Retry and «Cancel for
 * now»: it drops a refused edit, removal or reaction, which otherwise blocks the room. Only where the sheet's resolver offers it.
 */
@Composable
internal fun SpiralDiscardButton(state: ResolveVerifiedUserSendFailureState) {
    if (!state.canDiscard) return
    TextButton(
        modifier = Modifier.fillMaxWidth(),
        text = stringResource(CommonStrings.action_discard),
        showProgress = state.discardAction.isLoading(),
        destructive = true,
        onClick = { state.eventSink(ResolveVerifiedUserSendFailureEvent.Discard) },
    )
}

/** An answer of the sheet that failed says so (iOS's failure indicator); the sheet stays, for another try. */
@Composable
internal fun SpiralResolveFailure(state: ResolveVerifiedUserSendFailureState) {
    if (!state.hasFailed) return
    ErrorDialog(
        content = stringResource(CommonStrings.error_unknown),
        onSubmit = { state.eventSink(ResolveVerifiedUserSendFailureEvent.ClearFailure) },
    )
}

internal class SpiralResolveVerifiedUserSendFailureStatePreviewParam : PreviewParameterProvider<ResolveVerifiedUserSendFailureState> {
    override val values = sequenceOf(
        // A refused edit, removal or reaction: Discard
        aResolveVerifiedUserSendFailureState(verifiedUserSendFailure = anUnsignedDeviceSendFailure()).copy(canDiscard = true),
        // Being discarded
        aResolveVerifiedUserSendFailureState(verifiedUserSendFailure = aChangedIdentitySendFailure())
            .copy(canDiscard = true, discardAction = AsyncAction.Loading),
        // An answer that failed
        aResolveVerifiedUserSendFailureState(verifiedUserSendFailure = anUnsignedDeviceSendFailure())
            .copy(canDiscard = true, discardAction = AsyncAction.Failure(IllegalStateException("Discard failed"))),
    )
}

@PreviewsDayNight
@Composable
internal fun SpiralResolveSheetPreview(
    @PreviewParameter(SpiralResolveVerifiedUserSendFailureStatePreviewParam::class) state: ResolveVerifiedUserSendFailureState,
) = ElementPreview {
    ResolveVerifiedUserSendFailureView(state)
}
