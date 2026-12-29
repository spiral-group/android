/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.crypto.sendfailure.resolve

import io.element.android.features.messages.impl.spiral.sendfailure.SpiralPendingSend
import io.element.android.features.messages.impl.timeline.model.TimelineItem

sealed interface ResolveVerifiedUserSendFailureEvent {
    data class ComputeForMessage(
        val messageEvent: TimelineItem.Event,
        // AGENT-PLATFORM (1.0.5): what the timeline showing it sends again or drops, for a refusal that isn't the message's own send
        val pendingSend: SpiralPendingSend? = null,
    ) : ResolveVerifiedUserSendFailureEvent

    data object ResolveAndResend : ResolveVerifiedUserSendFailureEvent
    data object Retry : ResolveVerifiedUserSendFailureEvent
    data object Dismiss : ResolveVerifiedUserSendFailureEvent

    // AGENT-PLATFORM (1.0.5): drops what was refused; and the person saw that an answer failed
    data object Discard : ResolveVerifiedUserSendFailureEvent
    data object ClearFailure : ResolveVerifiedUserSendFailureEvent
}
