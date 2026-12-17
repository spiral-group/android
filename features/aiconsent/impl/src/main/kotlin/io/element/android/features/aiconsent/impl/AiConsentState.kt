/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.aiconsent.impl

import androidx.annotation.StringRes
import io.element.android.libraries.architecture.AsyncAction

data class AiConsentState(
    /** Over a room tool's arm, the tool's name for the line on top; null in the first run. */
    @StringRes val toolName: Int?,
    val submit: AsyncAction<Unit>,
    /** The answer was taken: the page stays until the next one comes, and nothing on it answers again. */
    val isAnswered: Boolean,
    val eventSink: (AiConsentEvent) -> Unit,
) {
    val areButtonsEnabled: Boolean get() = !submit.isLoading() && !isAnswered
}

sealed interface AiConsentEvent {
    data object Allow : AiConsentEvent
    data object NotNow : AiConsentEvent
    data object DismissError : AiConsentEvent
}
