/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.verification

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import kotlinx.collections.immutable.persistentListOf

/** The ten rows of W5 § 6, in iOS's order, then the alert and a request without a device. */
internal class VerificationStatePreviewParam : PreviewParameterProvider<VerificationState> {
    private val emojis = persistentListOf(
        VerificationEmoji("🐶", null, "Dog"),
        VerificationEmoji("🐱", null, "Cat"),
        VerificationEmoji("🦁", null, "Lion"),
        VerificationEmoji("🐎", null, "Horse"),
        VerificationEmoji("🦄", null, "Unicorn"),
        VerificationEmoji("🐷", null, "Pig"),
        VerificationEmoji("🐘", null, "Elephant"),
    )

    override val values = sequenceOf(
        aVerificationState(VerificationStep.Loading, requester = null),
        aVerificationState(VerificationStep.Waiting),
        aVerificationState(VerificationStep.Review(emojis)),
        aVerificationState(VerificationStep.Confirming(emojis)),
        aVerificationState(VerificationStep.Rejecting(emojis)),
        aVerificationState(VerificationStep.AwaitingRemote),
        aVerificationState(VerificationStep.Confirmed),
        aVerificationState(VerificationStep.Rejected),
        aVerificationState(VerificationStep.Cancelled(hasCode = true)),
        aVerificationState(VerificationStep.Cancelled(hasCode = false)),
        aVerificationState(VerificationStep.Failed, requester = null),
        aVerificationState(VerificationStep.Review(emojis), alert = VerificationAlert.ConfirmFailed),
        aVerificationState(VerificationStep.Waiting, requester = VerificationRequester("@alice:spiral.md", deviceId = null), isRefreshing = true),
    )
}

internal fun aVerificationState(
    step: VerificationStep,
    requester: VerificationRequester? = VerificationRequester("@alice:spiral.md", "IPHONEDEVICE"),
    isRefreshing: Boolean = false,
    alert: VerificationAlert? = null,
) = VerificationState(
    step = step,
    requester = requester,
    isRefreshing = isRefreshing,
    alert = alert,
    isClosed = false,
    eventSink = {},
)
