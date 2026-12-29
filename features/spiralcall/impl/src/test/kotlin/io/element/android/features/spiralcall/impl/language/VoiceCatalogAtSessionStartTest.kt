/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.language

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** A session's start reads the voice catalog for that account, so the first call after an install joins with the person's language. */
class VoiceCatalogAtSessionStartTest {
    @Test
    fun `the session's start loads the catalog for its account, the catalog's day-long keeping deciding whether it reads`() = runTest {
        val loads = mutableListOf<SessionId>()
        val catalog = object : VoiceLanguageCatalog {
            override suspend fun kept() = null
            override suspend fun load(sessionId: SessionId) = CatalogLoad(null, isReadFailed = true).also { loads += sessionId }
        }
        VoiceCatalogAtSessionStart(catalog, FakeMatrixClient(sessionId = A_SESSION_ID)).run()
        assertThat(loads).containsExactly(A_SESSION_ID)
    }
}
