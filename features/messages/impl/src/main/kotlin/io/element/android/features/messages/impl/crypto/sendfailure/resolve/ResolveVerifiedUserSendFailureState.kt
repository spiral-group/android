/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.crypto.sendfailure.resolve

import io.element.android.features.messages.impl.crypto.sendfailure.VerifiedUserSendFailure
import io.element.android.libraries.architecture.AsyncAction

data class ResolveVerifiedUserSendFailureState(
    val verifiedUserSendFailure: VerifiedUserSendFailure,
    val resolveAction: AsyncAction<Unit>,
    val retryAction: AsyncAction<Unit>,
    val eventSink: (ResolveVerifiedUserSendFailureEvent) -> Unit,
    // AGENT-PLATFORM (1.0.5): the third way out, dropping a refused edit, removal or reaction, where there is one
    val canDiscard: Boolean,
    val discardAction: AsyncAction<Unit>,
) {
    // AGENT-PLATFORM (1.0.5): an answer that failed, which the sheet says
    val hasFailed: Boolean get() = listOf(resolveAction, retryAction, discardAction).any { it is AsyncAction.Failure }
}
