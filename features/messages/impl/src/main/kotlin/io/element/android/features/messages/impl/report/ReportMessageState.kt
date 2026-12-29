/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.report

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Immutable
import io.element.android.libraries.architecture.AsyncAction

@Immutable
data class ReportMessageState(
    val reason: TextFieldState,
    val blockUser: Boolean,
    // AGENT-PLATFORM: W10 § 7.4, the person's own agents aren't blocked; `null` while whose the sender is is read
    val offersBlockUser: Boolean?,
    val result: AsyncAction<Unit>,
    val eventSink: (ReportMessageEvent) -> Unit
)
