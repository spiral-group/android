/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl.closed

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeClosedReason
import kotlinx.collections.immutable.toImmutableList

open class AgeClosedStatePreviewParam : PreviewParameterProvider<AgeClosedState> {
    override val values: Sequence<AgeClosedState>
        get() = sequenceOf(
            anAgeClosedState(),
            anAgeClosedState(isChecking = true),
            anAgeClosedState(accountNames = listOf("Olena Kovalenko", "@a.very.long.account.name.of.a.second.account:spiral.md")),
            anAgeClosedState(accountNames = emptyList()),
            anAgeClosedState(reason = SpiralAgeClosedReason.NotShared),
            anAgeClosedState(reason = SpiralAgeClosedReason.NotShared, accountNames = emptyList()),
            anAgeClosedState(reason = SpiralAgeClosedReason.VerificationNeeded),
            anAgeClosedState(reason = SpiralAgeClosedReason.VerificationNeeded, isChecking = true),
            anAgeClosedState(isAgeUnknown = true),
        )
}

fun anAgeClosedState(
    reason: SpiralAgeClosedReason? = SpiralAgeClosedReason.Refused,
    accountNames: List<String>? = listOf("Olena Kovalenko"),
    isChecking: Boolean = false,
    isAgeUnknown: Boolean = false,
    isSourceShown: Boolean = false,
    areAccountsShown: Boolean = false,
    showDeveloperSettings: Boolean = false,
    eventSink: (AgeClosedEvent) -> Unit = {},
) = AgeClosedState(
    reason = reason,
    accounts = accountNames?.mapIndexed { index, name -> ClosedAccount(SessionId("@account$index:spiral.md"), name) }?.toImmutableList(),
    isChecking = isChecking,
    isAgeUnknown = isAgeUnknown,
    isSourceShown = isSourceShown,
    areAccountsShown = areAccountsShown,
    showDeveloperSettings = showDeveloperSettings,
    eventSink = eventSink,
)
