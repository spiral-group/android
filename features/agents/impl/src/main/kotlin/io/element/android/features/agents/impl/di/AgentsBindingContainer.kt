/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.di

import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import io.element.android.features.agents.impl.tab.AgentsTabPresenter
import io.element.android.features.agents.impl.tab.AgentsTabState
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.di.SessionScope

@ContributesTo(SessionScope::class)
@BindingContainer
interface AgentsBindingContainer {
    @Binds
    fun bindAgentsTabPresenter(presenter: AgentsTabPresenter): Presenter<AgentsTabState>
}
