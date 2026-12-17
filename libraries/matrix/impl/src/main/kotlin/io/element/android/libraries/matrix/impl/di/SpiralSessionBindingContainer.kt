/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.di

import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceService
import io.element.android.libraries.matrix.api.spiral.profile.SpiralProfileFieldsService

@BindingContainer
@ContributesTo(SessionScope::class)
object SpiralSessionBindingContainer {
    @Provides
    fun providesSpiralPresenceService(matrixClient: MatrixClient): SpiralPresenceService = matrixClient.spiral.presence

    @Provides
    fun providesSpiralProfileFieldsService(matrixClient: MatrixClient): SpiralProfileFieldsService = matrixClient.spiral.profileFields
}
