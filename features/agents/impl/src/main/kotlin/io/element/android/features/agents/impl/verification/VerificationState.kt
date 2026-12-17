/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.verification

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList

/**
 * Someone asks to verify the agent's device, and the owner compares seven emojis with them elsewhere (W5 § 6). What the page says is
 * what the server said last: nothing here is taken for verified, confirmed or cancelled until an answer of the server says so.
 */
@Immutable
data class VerificationState(
    val step: VerificationStep,
    /** Shown in every step once read. */
    val requester: VerificationRequester?,
    /** The person pulled the page to read it again, and that read is on its way. */
    val isRefreshing: Boolean,
    val alert: VerificationAlert?,
    /** The server took the decision: the page goes. */
    val isClosed: Boolean,
    val eventSink: (VerificationEvent) -> Unit,
)

@Immutable
data class VerificationRequester(val userId: String, val deviceId: String?)

/** One of the seven, in its place. [nameRes] is the app's name for it; without one the server's English name is shown. */
@Immutable
data class VerificationEmoji(
    val glyph: String,
    @StringRes val nameRes: Int?,
    val wireName: String,
)

@Immutable
sealed interface VerificationStep {
    /** The first read is on its way. */
    data object Loading : VerificationStep

    /** The keys are still being exchanged: nothing to compare yet. */
    data object Waiting : VerificationStep

    /** Exactly seven emojis to compare. */
    data class Review(val emojis: ImmutableList<VerificationEmoji>) : VerificationStep

    /** The person's «They match» is on its way; nothing else can be tapped. */
    data class Confirming(val emojis: ImmutableList<VerificationEmoji>) : VerificationStep

    /** The person's «They don't match» is on its way. */
    data class Rejecting(val emojis: ImmutableList<VerificationEmoji>) : VerificationStep

    data object AwaitingRemote : VerificationStep

    data object Confirmed : VerificationStep

    /** The person rejected it, and the server took it. */
    data object Rejected : VerificationStep

    /** [hasCode]: the other side or a timeout ended it, by the server's word. The code itself is never shown. */
    data class Cancelled(val hasCode: Boolean) : VerificationStep

    /** It couldn't be read, or the server said a state this build doesn't know. */
    data object Failed : VerificationStep
}

/** The decision wasn't taken: the comparison is shown again. */
@Immutable
enum class VerificationAlert { ConfirmFailed, RejectFailed }

sealed interface VerificationEvent {
    /** Retry, or the page pulled down. */
    data object Refresh : VerificationEvent

    data object Confirm : VerificationEvent

    data object Reject : VerificationEvent

    data object Done : VerificationEvent

    data object ClearAlert : VerificationEvent
}
