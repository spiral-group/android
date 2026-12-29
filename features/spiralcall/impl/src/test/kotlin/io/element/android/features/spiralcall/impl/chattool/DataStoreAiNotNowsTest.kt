/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.chattool

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.test.FakePreferenceDataStoreFactory
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DataStoreAiNotNowsTest {
    @Test
    fun `it is one an account, the newest text's, and goes with the account`() = runTest {
        val notNows = DataStoreAiNotNows(FakePreferenceDataStoreFactory())
        assertThat(notNows.read(ME)).isEqualTo(Result.success(null))
        notNows.keep(ME, "2")
        notNows.keep(OTHER, "2")
        notNows.keep(ME, "3")
        assertThat(notNows.read(ME)).isEqualTo(Result.success("3"))
        notNows.onSessionRemoved(ME.value)
        assertThat(notNows.read(ME)).isEqualTo(Result.success(null))
        assertThat(notNows.read(OTHER)).isEqualTo(Result.success("2"))
    }

    private companion object {
        val ME = SessionId("@me:spiral.test")
        val OTHER = SessionId("@me:spiral.test2")
    }
}
