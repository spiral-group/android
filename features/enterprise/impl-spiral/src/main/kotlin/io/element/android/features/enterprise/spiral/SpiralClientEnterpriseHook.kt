/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.enterprise.spiral

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.enterprise.api.ClientEnterpriseHook
import io.element.android.libraries.matrix.api.MatrixClient

@ContributesBinding(AppScope::class)
class SpiralClientEnterpriseHook : ClientEnterpriseHook {
    override suspend fun invoke(client: MatrixClient) = Unit
}
