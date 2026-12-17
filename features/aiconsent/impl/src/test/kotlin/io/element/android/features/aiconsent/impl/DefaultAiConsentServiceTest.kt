/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.aiconsent.impl

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.aiconsent.api.AiConsent
import io.element.android.features.aiconsent.api.AiConsentRead
import io.element.android.features.aiconsent.api.AiConsentRequirement
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.AiConsentRequest
import io.element.android.libraries.agentplatform.api.model.AiConsentResponse
import io.element.android.libraries.agentplatform.api.rest.MeApi
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DefaultAiConsentServiceTest {
    @Test
    fun `needsDecision is true only for no grant and no decision of the version in force`() {
        // (granted, decided version) for the current version "v2"
        val vectors = listOf(
            Triple(false, null, true),
            Triple(false, "v1", true),
            Triple(false, "v2", false),
            Triple(true, "v2", false),
            // A grant always says "no question", whatever version the server pairs it with
            Triple(true, "v1", false),
            Triple(true, null, false),
        )
        vectors.forEach { (granted, decided, expected) ->
            assertWithMessage("granted=$granted decided=$decided")
                .that(AiConsent(granted = granted, currentVersion = "v2", decidedVersion = decided).needsDecision)
                .isEqualTo(expected)
        }
    }

    @Test
    fun `the requirement is unknown until the read answers, then follows it`() = runTest {
        val service = createService(FakeMeApi(getAiConsentResult = { AgentPlatformResult.Success(aResponse()) }))
        assertThat(service.requirement.value).isEqualTo(AiConsentRequirement.Unknown)
        assertThat(service.value.value).isNull()
        advanceUntilIdle()
        assertThat(service.requirement.value).isEqualTo(AiConsentRequirement.Required)
        assertThat(service.value.value).isEqualTo(AiConsent(granted = false, currentVersion = "v2", decidedVersion = null))
    }

    @Test
    fun `a decided version in force asks nothing`() = runTest {
        val service = createService(FakeMeApi(getAiConsentResult = { AgentPlatformResult.Success(aResponse(decidedVersion = "v2")) }))
        advanceUntilIdle()
        assertThat(service.requirement.value).isEqualTo(AiConsentRequirement.NothingToAsk)
    }

    @Test
    fun `a failed read asks nothing and is never a consent`() = runTest {
        val service = createService(FakeMeApi(getAiConsentResult = { AgentPlatformResult.Failure(AgentPlatformError.Network("IOException", false)) }))
        advanceUntilIdle()
        assertThat(service.requirement.value).isEqualTo(AiConsentRequirement.NothingToAsk)
        assertThat(service.value.value).isNull()
    }

    @Test
    fun `Allow writes a grant and holds the server's answer`() = runTest {
        val sent = mutableListOf<AiConsentRequest>()
        val service = createService(
            FakeMeApi(
                getAiConsentResult = { AgentPlatformResult.Success(aResponse()) },
                putAiConsentResult = {
                    sent += it
                    AgentPlatformResult.Success(aResponse(granted = true, decidedVersion = "v2"))
                },
            )
        )
        advanceUntilIdle()
        assertThat(service.set(granted = true).isSuccess).isTrue()
        assertThat(sent).containsExactly(AiConsentRequest(granted = true))
        assertThat(service.value.value?.granted).isTrue()
        assertThat(service.requirement.value).isEqualTo(AiConsentRequirement.NothingToAsk)
    }

    @Test
    fun `a failed Allow leaves the question asked and the consent as it was`() = runTest {
        val service = createService(
            FakeMeApi(
                getAiConsentResult = { AgentPlatformResult.Success(aResponse()) },
                putAiConsentResult = { AgentPlatformResult.Failure(AgentPlatformError.Http(500)) },
            )
        )
        advanceUntilIdle()
        assertThat(service.set(granted = true).isFailure).isTrue()
        assertThat(service.requirement.value).isEqualTo(AiConsentRequirement.Required)
        assertThat(service.value.value?.granted).isFalse()
    }

    @Test
    fun `a failed Not now ends the question for this run, and grants nothing`() = runTest {
        val service = createService(
            FakeMeApi(
                getAiConsentResult = { AgentPlatformResult.Success(aResponse()) },
                putAiConsentResult = { AgentPlatformResult.Failure(AgentPlatformError.Network("IOException", true)) },
            )
        )
        advanceUntilIdle()
        assertThat(service.set(granted = false).isFailure).isTrue()
        assertThat(service.requirement.value).isEqualTo(AiConsentRequirement.NothingToAsk)
        assertThat(service.value.value?.granted).isFalse()
    }

    @Test
    fun `a write's answer beats a read that left before it`() = runTest {
        val readAnswer = CompletableDeferred<AgentPlatformResult<AiConsentResponse>>()
        val me = object : MeApi by FakeMeApi(
            putAiConsentResult = { AgentPlatformResult.Success(aResponse(granted = true, decidedVersion = "v2")) },
        ) {
            override suspend fun getAiConsent() = readAnswer.await()
        }
        val service = createService(me)
        advanceUntilIdle()
        service.set(granted = true)
        // The read left before the write and answers after it, with what was stored before
        readAnswer.complete(AgentPlatformResult.Success(aResponse()))
        advanceUntilIdle()
        assertThat(service.value.value?.granted).isTrue()
        assertThat(service.requirement.value).isEqualTo(AiConsentRequirement.NothingToAsk)
    }

    @Test
    fun `a read that answered before a write is replaced by the write`() = runTest {
        val service = createService(
            FakeMeApi(
                getAiConsentResult = { AgentPlatformResult.Success(aResponse(granted = true, decidedVersion = "v2")) },
                putAiConsentResult = { AgentPlatformResult.Success(aResponse(granted = false, decidedVersion = "v2")) },
            )
        )
        advanceUntilIdle()
        service.set(granted = false)
        assertThat(service.value.value?.granted).isFalse()
        assertThat(service.requirement.value).isEqualTo(AiConsentRequirement.NothingToAsk)
    }

    @Test
    fun `a read over the rate limit is tried once more`() = runTest {
        var reads = 0
        val service = createService(
            FakeMeApi(
                getAiConsentResult = {
                    reads++
                    if (reads == 1) AgentPlatformResult.Failure(AgentPlatformError.Http(429)) else AgentPlatformResult.Success(aResponse())
                },
            )
        )
        advanceUntilIdle()
        assertThat(reads).isEqualTo(2)
        assertThat(service.requirement.value).isEqualTo(AiConsentRequirement.Required)
    }

    @Test
    fun `a refresh reads again and holds the answer`() = runTest {
        var granted = false
        val service = createService(FakeMeApi(getAiConsentResult = { AgentPlatformResult.Success(aResponse(granted = granted, decidedVersion = "v2")) }))
        advanceUntilIdle()
        granted = true

        val read = service.refresh()

        assertThat(read).isEqualTo(AiConsentRead.Known(AiConsent(granted = true, currentVersion = "v2", decidedVersion = "v2")))
        assertThat(service.value.value?.granted).isTrue()
    }

    @Test
    fun `a refresh that fails says so, and keeps what the platform said last and the question as it was`() = runTest {
        var fail = false
        val service = createService(
            FakeMeApi(
                getAiConsentResult = {
                    if (fail) AgentPlatformResult.Failure(AgentPlatformError.Network("IOException", false)) else AgentPlatformResult.Success(aResponse())
                },
            )
        )
        advanceUntilIdle()
        fail = true

        assertThat(service.refresh()).isEqualTo(AiConsentRead.Failed)
        assertThat(service.value.value).isNotNull()
        assertThat(service.requirement.value).isEqualTo(AiConsentRequirement.Required)
    }

    @Test
    fun `a server without a platform is told apart from a failure`() = runTest {
        val service = createService(FakeMeApi(getAiConsentResult = { AgentPlatformResult.Failure(AgentPlatformError.NoPlatform()) }))
        advanceUntilIdle()

        assertThat(service.refresh()).isEqualTo(AiConsentRead.NoPlatform)
    }

    private fun TestScope.createService(me: MeApi) = DefaultAiConsentService(
        client = FakeAgentPlatformClient(me = me),
        sessionCoroutineScope = CoroutineScope(coroutineContext),
    )
}

internal fun aResponse(
    granted: Boolean = false,
    currentVersion: String = "v2",
    decidedVersion: String? = null,
) = AiConsentResponse(
    currentVersion = currentVersion,
    granted = granted,
    decidedVersion = decidedVersion,
)
