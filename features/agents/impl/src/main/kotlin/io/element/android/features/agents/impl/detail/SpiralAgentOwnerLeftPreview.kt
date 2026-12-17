/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.detail

import androidx.compose.runtime.Composable
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight

/**
 * The agent's page when its person left their chat with it: the banner that points at Message (iOS 1.0.4). The operator approved this
 * look (2026-11-29, «Погоджую»), so its references are recorded; the page's other states are not.
 */
@PreviewsDayNight
@Composable
internal fun SpiralAgentOwnerLeftPreview() = ElementPreview {
    SpiralAgentOwnerLeft()
}

@Composable
private fun SpiralAgentOwnerLeft() = AgentDetailView(state = anAgentDetailState(isOwnerDmUnreachable = true), onOpen = {}, onBackClick = {})
