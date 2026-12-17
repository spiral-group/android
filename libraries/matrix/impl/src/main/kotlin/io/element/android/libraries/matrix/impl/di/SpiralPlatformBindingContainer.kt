/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.di

import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.agents.api.core.AgentsCoreFactory
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.feed.api.core.FeedCoreFactory
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.impl.RustMatrixClient
import io.element.android.libraries.matrix.impl.spiral.platform.RustSpiralPlatform
import io.element.android.libraries.platformsync.api.PlatformSyncAddress
import io.element.android.libraries.platformsync.api.PlatformSyncEngine

/**
 * Spiral's platform sync (R1) and the cores of the Agents tab and the feed are one object of the SDK's, over the session's client. Here
 * because this is the only module compiled against the SDK; the stores above see only their cores.
 */
@BindingContainer
@ContributesTo(SessionScope::class)
object SpiralPlatformBindingContainer {
    /** An account whose server has no platform gets cores all the same, and a sync that is never started. */
    private const val NO_PLATFORM_URL = "https://no-platform.invalid/"

    @Provides
    @SingleIn(SessionScope::class)
    fun providesRustPlatformSync(matrixClient: MatrixClient, address: PlatformSyncAddress): RustSpiralPlatform.RustPlatformSync =
        (matrixClient as RustMatrixClient).spiralPlatform.open(address.platformUrl() ?: NO_PLATFORM_URL)

    @Provides
    fun providesPlatformSyncEngine(sync: RustSpiralPlatform.RustPlatformSync): PlatformSyncEngine = sync

    @Provides
    fun providesFeedCoreFactory(sync: RustSpiralPlatform.RustPlatformSync): FeedCoreFactory = sync.feedCores

    @Provides
    fun providesAgentsCoreFactory(sync: RustSpiralPlatform.RustPlatformSync): AgentsCoreFactory = sync.agentsCores
}
