/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.enterprise.spiral

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.enterprise.api.IsEnterpriseBuild

/**
 * Not an enterprise build: that means Element's own closed modules, and a higher minSdk.
 */
@ContributesBinding(AppScope::class)
class SpiralIsEnterpriseBuild : IsEnterpriseBuild {
    override fun invoke() = false
}
