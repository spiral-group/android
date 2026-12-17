/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.sessionstorage.impl.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Multibinds
import io.element.android.libraries.sessionstorage.api.SessionRemovalCleanup

@ContributesTo(AppScope::class)
interface SessionRemovalCleanupBindings {
    @Multibinds(allowEmpty = true)
    fun sessionRemovalCleanups(): Set<SessionRemovalCleanup>
}
