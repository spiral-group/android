/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.poll.api.spiral

import androidx.compose.runtime.Composable
import io.element.android.features.poll.api.pollcontent.PollContentView
import io.element.android.features.poll.api.pollcontent.aPollContentState
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight

/** The person's own poll while their end is on its way (1.0.5): End waits, as on iOS, until the poll shows it ended. */
@Composable
private fun SpiralPollEnding() = PollContentView(
    state = aPollContentState(isMine = true, isPollEditable = false, isEnding = true),
    onSendPollResponse = { _, _ -> },
    onEditPoll = {},
    onEndPoll = {},
)

@PreviewsDayNight
@Composable
internal fun SpiralPollEndingPreview() = ElementPreview { SpiralPollEnding() }
