/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.hometabs.api

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow

/**
 * A tab other than Chats: a tab exists when its module does.
 *
 * Contributed with `@SingleIn(SessionScope::class) @ContributesIntoSet(SessionScope::class)`. The set is asked for in several places,
 * so a contribution that is not the session's only one would have several states.
 */
@Stable
interface HomeTabContribution {
    val tab: HomeTab

    /** False: the bar hasn't this tab, and nothing selects it, for as long as the session lives. What it needs isn't in this build. */
    val isAvailable: Boolean get() = true

    /** 0 = no badge. Collected as long as Home lives: it must not start a network read by itself. */
    val badgeCount: Flow<Int>

    /** The button beside the bar while this tab is selected, if it has one. */
    val fab: HomeTabFab?

    /**
     * Home is built: a root that would move when its first values arrive reads them now, and not on its first visit. Called for each
     * Home, as when the activity is recreated, and always before [Render].
     *
     * @param homeScope ends with this Home.
     */
    fun onHomeBuilt(homeScope: CoroutineScope) {}

    /**
     * The tab's root, drawn in a [HomeTabPage]. It leaves the composition when another tab is selected: what has to outlive that is
     * the contribution's. What is saveable comes back, the scroll for one.
     */
    @Composable
    fun Render(scope: HomeTabScope, modifier: Modifier)
}

/** The button beside the bar (AD21). */
@Immutable
data class HomeTabFab(
    @DrawableRes val icon: Int,
    @StringRes val label: Int,
    val route: HomeRoute,
)

/** What the shell gives to a tab's root. */
@Stable
interface HomeTabScope {
    /** What a list adds to its content: the space of the floating bar, and the insets. */
    val bottomBarPadding: PaddingValues

    /** The tab was tapped while it was selected: scroll to the top. */
    val reselections: Flow<Unit>

    fun open(route: HomeRoute)
}
