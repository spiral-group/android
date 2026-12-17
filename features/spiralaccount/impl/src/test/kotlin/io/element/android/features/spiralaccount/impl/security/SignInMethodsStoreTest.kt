/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.security

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.SignInMethodsResponse
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import io.element.android.libraries.spiralrules.account.SignInMethods
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** W10 § 8.2: the last good answer at once, the read corrects it, a failure changes nothing. */
class SignInMethodsStoreTest {
    private val cache = InMemoryCache()

    @Test
    fun `the remembered answer is drawn first, and the read corrects and keeps it`() = runTest {
        cache.held = SignInMethods(phrase = false, apple = true, isAppleAvailable = true)
        val store = aStore { AgentPlatformResult.Success(SignInMethodsResponse(apple = false, appleAvailable = true, phrase = true)) }
        runCurrent()
        assertThat(store.value.value).isEqualTo(SignInMethods(phrase = false, apple = true, isAppleAvailable = true))

        assertThat(store.refresh()).isTrue()

        val read = SignInMethods(phrase = true, apple = false, isAppleAvailable = true)
        assertThat(store.value.value).isEqualTo(read)
        assertThat(cache.held).isEqualTo(read)
    }

    @Test
    fun `a failed read changes nothing, and writes nothing`() = runTest {
        val known = SignInMethods(phrase = false, apple = false, isAppleAvailable = true)
        cache.held = known
        val store = aStore { AgentPlatformResult.Failure(AgentPlatformError.Http(500)) }
        runCurrent()

        assertThat(store.refresh()).isFalse()

        assertThat(store.value.value).isEqualTo(known)
        assertThat(cache.writes).isEqualTo(0)
    }

    @Test
    fun `nothing remembered and the read failed - unknown, which shows New phrase and no Apple row`() = runTest {
        val store = aStore { AgentPlatformResult.Failure(AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false)) }
        store.refresh()
        assertThat(store.value.value).isEqualTo(SignInMethods.Unknown)
        assertThat(store.value.value.phraseRow).isEqualTo(SignInMethods.PhraseRow.New)
        assertThat(store.value.value.appleRow).isNull()
    }

    @Test
    fun `Google's answer is read, and a server that leaves Google out keeps the known Google`() = runTest {
        var answer = SignInMethodsResponse(phrase = true, apple = false, appleAvailable = true, google = true, googleAvailable = true)
        val store = aStore { AgentPlatformResult.Success(answer) }
        store.refresh()
        assertThat(store.value.value.googleRow).isEqualTo(SignInMethods.ProviderRow.Linked)
        assertThat(cache.held?.google).isTrue()

        answer = SignInMethodsResponse(phrase = true, apple = false, appleAvailable = true)
        assertThat(store.refresh()).isTrue()
        assertThat(store.value.value.googleRow).isEqualTo(SignInMethods.ProviderRow.Linked)
        assertThat(store.value.value.isGoogleAvailable).isTrue()

        answer = SignInMethodsResponse(phrase = true, apple = false, appleAvailable = true, google = false, googleAvailable = true)
        store.refresh()
        assertThat(store.value.value.googleRow).isEqualTo(SignInMethods.ProviderRow.Add)
    }

    @Test
    fun `nothing known and a server that leaves Google out - no Google row, and the read still counts`() = runTest {
        val store = aStore { AgentPlatformResult.Success(SignInMethodsResponse(phrase = false, apple = false, appleAvailable = true)) }
        assertThat(store.refresh()).isTrue()
        assertThat(store.value.value.googleRow).isNull()
        assertThat(store.value.value.phraseRow).isEqualTo(SignInMethods.PhraseRow.Add)
        assertThat(store.value.value.appleRow).isEqualTo(SignInMethods.ProviderRow.Add)
    }

    @Test
    fun `a read that answers before the cache is read isn't overwritten by it`() = runTest {
        val cacheRead = CompletableDeferred<SignInMethods?>()
        cache.read = { cacheRead.await() }
        val store = aStore { AgentPlatformResult.Success(SignInMethodsResponse(apple = true, appleAvailable = true, phrase = true)) }
        store.refresh()
        cacheRead.complete(SignInMethods(phrase = false, apple = false, isAppleAvailable = false))
        runCurrent()
        assertThat(store.value.value).isEqualTo(SignInMethods(phrase = true, apple = true, isAppleAvailable = true))
    }

    private fun TestScope.aStore(answer: () -> AgentPlatformResult<SignInMethodsResponse>) = SignInMethodsStore(
        client = FakeAgentPlatformClient(me = FakeMeApi(getSignInMethodsResult = answer)),
        cache = cache,
        sessionCoroutineScope = backgroundScope,
    )

    private class InMemoryCache : SignInMethodsCache {
        var held: SignInMethods? = null
        var writes = 0
        var read: suspend () -> SignInMethods? = { held }

        override suspend fun read() = read.invoke()

        override suspend fun write(methods: SignInMethods) {
            writes++
            held = methods
        }
    }
}
