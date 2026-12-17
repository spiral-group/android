/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.approval

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.PreviewParameter
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight

/**
 * The closed approval card alone: how it ended and what the platform says of its message (iOS 1.0.4). The operator approved this look
 * (2026-11-29, «Погоджую»), so its references are recorded; the card's other states are not.
 */
@PreviewsDayNight
@Composable
internal fun SpiralApprovalClosedPreview(@PreviewParameter(ApprovalStateClosedPreviewParam::class) state: ApprovalState) = ElementPreview {
    SpiralApprovalClosed(state)
}

@Composable
private fun SpiralApprovalClosed(state: ApprovalState) = ApprovalView(state = state, onBackClick = {})
