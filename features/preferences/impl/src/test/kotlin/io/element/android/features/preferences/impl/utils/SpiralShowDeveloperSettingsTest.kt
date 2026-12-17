/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.utils

import com.google.common.truth.Truth.assertThat
import io.element.android.appconfig.SpiralEnvironment
import io.element.android.libraries.core.meta.BuildType
import io.element.android.libraries.matrix.test.core.aBuildMeta
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Run with `-Dspiral.server=` to check another server than the dev stack.
 */
class SpiralShowDeveloperSettingsTest {
    @Test
    fun `taps open the developer settings of a release for the dev stack only`() = runTest {
        val provider = ShowDeveloperSettingsProvider(aBuildMeta(buildType = BuildType.RELEASE))
        repeat(ShowDeveloperSettingsProvider.DEVELOPER_SETTINGS_COUNTER) {
            provider.unlockDeveloperSettings(backgroundScope)
        }
        assertThat(provider.showDeveloperSettings.value).isEqualTo(SpiralEnvironment.server == SpiralEnvironment.Server.DEV)
    }
}
