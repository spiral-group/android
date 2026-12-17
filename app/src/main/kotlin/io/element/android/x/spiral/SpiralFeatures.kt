/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import io.element.android.libraries.featureflag.api.Feature
import io.element.android.libraries.featureflag.api.FeatureFlags
import io.element.android.libraries.featureflag.api.FeaturesProvider
import io.element.android.libraries.featureflag.impl.DefaultFeaturesProvider
import io.element.android.libraries.featureflag.impl.FeatureFlagProvider
import io.element.android.libraries.featureflag.impl.HIGH_PRIORITY
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * The upstream features that Spiral does not have. They are off whatever is stored, and the developer options and Labs do
 * not list them.
 */
private val removedFeatures: Set<Feature> = setOf(
    FeatureFlags.Knock,
    FeatureFlags.MultiAccount,
    FeatureFlags.QrCodeLogin,
    FeatureFlags.ReceiveNotificationsFromOtherSignedInAccounts,
)

/**
 * Upstream's labs that are always on in Spiral, as on iOS: threads, and sending several pictures as one album (W10 § 6.2).
 */
private val forcedFeatures: Set<Feature> = setOf(
    FeatureFlags.Threads,
    FeatureFlags.SendGalleryMessages,
)

/** Keeps [removedFeatures] off and [forcedFeatures] on, above what the developer options store. */
@ContributesIntoSet(AppScope::class)
class SpiralFeatureFlagProvider : FeatureFlagProvider {
    override val priority = HIGH_PRIORITY

    override fun isFeatureEnabledFlow(feature: Feature): Flow<Boolean> = flowOf(feature in forcedFeatures)

    override fun hasFeature(feature: Feature): Boolean = feature in removedFeatures || feature in forcedFeatures
}

/** Lists the features without [removedFeatures]. Nothing is in Labs, so that Labs is not shown: Spiral has none. */
@ContributesIntoSet(AppScope::class, replaces = [DefaultFeaturesProvider::class])
class SpiralFeaturesProvider : FeaturesProvider {
    override fun provide(): List<Feature> = FeatureFlags.entries.filter { it !in removedFeatures && !it.isInLabs }
}
