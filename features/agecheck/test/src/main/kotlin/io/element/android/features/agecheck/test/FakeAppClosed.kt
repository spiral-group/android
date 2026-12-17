/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.test

import io.element.android.features.agecheck.api.AppClosed
import io.element.android.features.agecheck.api.AppClosedState
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeClosedReason
import kotlinx.coroutines.flow.MutableStateFlow

/** Open, unless told otherwise. */
class FakeAppClosed(
    initial: AppClosedState? = AppClosedState.Open,
) : AppClosed {
    override val state = MutableStateFlow(initial)
    override val isAccountOpen = MutableStateFlow(false)

    fun close(reason: SpiralAgeClosedReason = SpiralAgeClosedReason.Refused) {
        state.value = AppClosedState.Closed(reason)
    }

    fun open() {
        state.value = AppClosedState.Open
    }
}

fun aClosedApp(reason: SpiralAgeClosedReason = SpiralAgeClosedReason.Refused) = FakeAppClosed(AppClosedState.Closed(reason))
