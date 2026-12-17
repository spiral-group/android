/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.featureflag.api.FeatureFlags
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralFeaturesTest {
    @Test
    fun `removed features are off and are not listed`() = runTest {
        val flagProvider = SpiralFeatureFlagProvider()
        val listed = SpiralFeaturesProvider().provide()
        listOf(
            FeatureFlags.Knock,
            FeatureFlags.MultiAccount,
            FeatureFlags.QrCodeLogin,
            FeatureFlags.ReceiveNotificationsFromOtherSignedInAccounts,
        ).forEach { feature ->
            assertThat(flagProvider.hasFeature(feature)).isTrue()
            assertThat(flagProvider.isFeatureEnabledFlow(feature).first()).isFalse()
            assertThat(listed).doesNotContain(feature)
        }
    }

    @Test
    fun `threads are on and are not a choice`() = runTest {
        val flagProvider = SpiralFeatureFlagProvider()
        assertThat(flagProvider.hasFeature(FeatureFlags.Threads)).isTrue()
        assertThat(flagProvider.isFeatureEnabledFlow(FeatureFlags.Threads).first()).isTrue()
        assertThat(SpiralFeaturesProvider().provide()).doesNotContain(FeatureFlags.Threads)
    }

    @Test
    fun `several pictures go as one album, always, without a choice`() = runTest {
        val flagProvider = SpiralFeatureFlagProvider()
        assertThat(flagProvider.hasFeature(FeatureFlags.SendGalleryMessages)).isTrue()
        assertThat(flagProvider.isFeatureEnabledFlow(FeatureFlags.SendGalleryMessages).first()).isTrue()
        assertThat(SpiralFeaturesProvider().provide()).doesNotContain(FeatureFlags.SendGalleryMessages)
    }

    @Test
    fun `Labs is empty`() {
        assertThat(SpiralFeaturesProvider().provide().filter { it.isInLabs }).isEmpty()
    }

    @Test
    fun `other features are left to upstream`() {
        assertThat(SpiralFeatureFlagProvider().hasFeature(FeatureFlags.MessageSearch)).isFalse()
        assertThat(SpiralFeaturesProvider().provide()).contains(FeatureFlags.MessageSearch)
    }
}
