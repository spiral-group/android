/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.push.impl.battery

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.push.api.GetCurrentPushProvider
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DefaultDirectBatteryRequestTest {
    @Test
    fun `no direct request on Firebase`() = runTest {
        assertThat(request(mapOf(ALICE to "Firebase")).isAllowed()).isFalse()
    }

    @Test
    fun `no direct request without an account`() = runTest {
        assertThat(request(emptyMap()).isAllowed()).isFalse()
    }

    @Test
    fun `the direct request when one account uses UnifiedPush`() = runTest {
        assertThat(request(mapOf(ALICE to "Firebase", BOB to UNIFIED_PUSH_PROVIDER_NAME)).isAllowed()).isTrue()
    }

    @Test
    fun `a failed read opens the settings instead`() = runTest {
        val sut = DefaultDirectBatteryRequest(
            sessionStore = InMemorySessionStore(listOf(aSessionData(sessionId = ALICE))),
            getCurrentPushProvider = object : GetCurrentPushProvider {
                override suspend fun getCurrentPushProvider(sessionId: SessionId): String? = error("store unreadable")
            },
        )
        assertThat(sut.isAllowed()).isFalse()
    }

    private fun request(providers: Map<String, String>) = DefaultDirectBatteryRequest(
        sessionStore = InMemorySessionStore(providers.keys.map { aSessionData(sessionId = it) }),
        getCurrentPushProvider = object : GetCurrentPushProvider {
            override suspend fun getCurrentPushProvider(sessionId: SessionId): String? = providers[sessionId.value]
        },
    )

    private companion object {
        const val ALICE = "@alice:server.org"
        const val BOB = "@bob:server.org"
    }
}
