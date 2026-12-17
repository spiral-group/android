/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.agecheck.api.AppClosed
import io.element.android.features.agecheck.api.AppClosedState
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Closed is what the phone's record says, for all its accounts. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultAppClosed(
    recordStore: AgeRecordStore,
    @AppCoroutineScope appCoroutineScope: CoroutineScope,
) : AppClosed {
    override val state: StateFlow<AppClosedState?> = recordStore.record
        .map { record -> if (record is SpiralAgeRecord.Closed) AppClosedState.Closed(record.reason) else AppClosedState.Open }
        .stateIn(appCoroutineScope, SharingStarted.Eagerly, null)

    override val isAccountOpen = MutableStateFlow(false)
}
