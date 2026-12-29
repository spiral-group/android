/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl

import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Multibinds
import io.element.android.features.callstab.api.CallsContactsPart
import io.element.android.libraries.di.SessionScope

/** Contacts comes with its own module: without it the set is empty, and the tab has no switch. */
@BindingContainer
@ContributesTo(SessionScope::class)
interface CallsTabBindingContainer {
    @Multibinds(allowEmpty = true)
    fun contactsParts(): Set<CallsContactsPart>
}
