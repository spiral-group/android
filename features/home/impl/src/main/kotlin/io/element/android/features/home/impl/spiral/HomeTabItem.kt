/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral

import androidx.compose.runtime.Immutable
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabFab

@Immutable
data class HomeTabItem(
    val tab: HomeTab,
    val badgeCount: Int,
    val fab: HomeTabFab?,
)
