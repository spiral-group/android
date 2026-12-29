/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.preferences.impl.store.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.core.meta.BuildType
import io.element.android.libraries.matrix.api.tracing.LogLevel
import io.element.android.libraries.preferences.impl.store.DefaultAppPreferencesStore
import io.element.android.libraries.preferences.test.FakePreferenceDataStoreFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * The logs «Report a problem» mails (1.0.5, operator 2026-12-18) are written at `info` by a release build, as iOS's: enough to read
 * a sync, a send or a call, without the SDK's `debug` and `trace` detail. A release build has no developer options to change it.
 */
class SpiralReleaseLogLevelTest {
    @Test
    fun `a release build logs at info`() = runTest {
        assertThat(levelOf(BuildType.RELEASE)).isEqualTo(LogLevel.INFO)
    }

    @Test
    fun `debug and nightly builds log more`() = runTest {
        assertThat(levelOf(BuildType.DEBUG)).isEqualTo(LogLevel.TRACE)
        assertThat(levelOf(BuildType.NIGHTLY)).isEqualTo(LogLevel.DEBUG)
    }

    private suspend fun levelOf(buildType: BuildType) = DefaultAppPreferencesStore(
        buildMeta = BuildMeta(
            buildType = buildType,
            isDebuggable = buildType != BuildType.RELEASE,
            applicationName = "Spiral",
            productionApplicationName = "Spiral",
            desktopApplicationName = "Spiral",
            applicationId = "md.spiral.messenger",
            isEnterpriseBuild = false,
            lowPrivacyLoggingEnabled = false,
            versionName = "1.0.5",
            versionCode = 105,
            gitRevision = "",
            gitBranchName = "",
            flavorDescription = "",
            flavorShortDescription = "",
        ),
        preferenceDataStoreFactory = FakePreferenceDataStoreFactory(),
    ).getTracingLogLevelFlow().first()
}
