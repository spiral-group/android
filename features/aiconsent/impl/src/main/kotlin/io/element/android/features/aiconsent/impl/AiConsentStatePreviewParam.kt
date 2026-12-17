/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.aiconsent.impl

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.spiral.strings.SpiralStrings

internal class AiConsentStatePreviewParam : PreviewParameterProvider<AiConsentState> {
    override val values: Sequence<AiConsentState>
        get() = sequenceOf(
            anAiConsentState(),
            anAiConsentState(submit = AsyncAction.Loading),
            anAiConsentState(submit = AsyncAction.Failure(IllegalStateException("offline"))),
            anAiConsentState(isAnswered = true),
            anAiConsentState(toolName = SpiralStrings.screen_arm_tool_kind_simplify),
        )
}

internal fun anAiConsentState(
    toolName: Int? = null,
    submit: AsyncAction<Unit> = AsyncAction.Uninitialized,
    isAnswered: Boolean = false,
    eventSink: (AiConsentEvent) -> Unit = {},
) = AiConsentState(
    toolName = toolName,
    submit = submit,
    isAnswered = isAnswered,
    eventSink = eventSink,
)
