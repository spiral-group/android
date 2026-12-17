/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral

import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Multibinds
import io.element.android.features.hometabs.api.HomeTabContribution
import io.element.android.libraries.di.SessionScope

/** Chats is the shell's own tab, so that a build without another one has an empty set. */
@BindingContainer
@ContributesTo(SessionScope::class)
interface HomeTabsBindingContainer {
    @Multibinds(allowEmpty = true)
    fun homeTabContributions(): Set<HomeTabContribution>
}
