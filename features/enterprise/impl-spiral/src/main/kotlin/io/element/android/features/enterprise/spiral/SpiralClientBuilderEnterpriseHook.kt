/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.enterprise.spiral

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.enterprise.api.ClientBuilderEnterpriseHook
import io.element.android.libraries.matrix.api.MatrixClientBuilder
import io.element.android.libraries.matrix.api.core.SessionId

@ContributesBinding(AppScope::class)
class SpiralClientBuilderEnterpriseHook : ClientBuilderEnterpriseHook {
    override suspend fun beforeClientCreation(clientBuilder: MatrixClientBuilder) = clientBuilder

    override suspend fun beforeClientCreationWithSession(clientBuilder: MatrixClientBuilder, sessionId: SessionId) = clientBuilder
}
