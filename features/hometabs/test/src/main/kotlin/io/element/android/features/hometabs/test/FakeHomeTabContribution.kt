/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.hometabs.test

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabContribution
import io.element.android.features.hometabs.api.HomeTabFab
import io.element.android.features.hometabs.api.HomeTabScope
import kotlinx.coroutines.flow.MutableStateFlow

class FakeHomeTabContribution(
    override val tab: HomeTab,
    override val fab: HomeTabFab? = null,
    initialBadgeCount: Int = 0,
    override val isAvailable: Boolean = true,
    private val content: @Composable (HomeTabScope, Modifier) -> Unit = { _, _ -> },
) : HomeTabContribution {
    override val badgeCount = MutableStateFlow(initialBadgeCount)

    @Composable
    override fun Render(scope: HomeTabScope, modifier: Modifier) = content(scope, modifier)
}
