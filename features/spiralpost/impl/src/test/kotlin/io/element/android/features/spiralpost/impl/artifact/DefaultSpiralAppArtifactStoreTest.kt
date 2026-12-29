/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.artifact

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralArtifactOutcome
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.spiral.media.SpiralArtifactFetchException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralArtifactOpening
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppManifest
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * W9 § 2: the artifact store's fetch side. Whether bytes open is the SDK's (`spiralPostOpen`, its W9 vectors on a device); here a fake
 * SDK opens `packed(n)` for the digest `digest(n)`, so what is tested is the store: the cache, one fetch per digest and source, and how
 * each answer is kept or not.
 */
class DefaultSpiralAppArtifactStoreTest {
    private val source = MediaSource("mxc://server/artifact")

    /** The SDK's bounded read of a post's artifact, faked: [bytes] answers, [fetches] counts. */
    private class Loader(var bytes: suspend (MediaSource) -> Result<ByteArray>) {
        var fetches = 0
        val client = FakeMatrixClient(
            spiral = FakeSpiralClient(
                fetchPostArtifactResult = { source ->
                    fetches++
                    bytes(source)
                },
            ),
        )
    }

    private fun packed(n: Int = 0) = "packed $n".toByteArray()

    private fun digest(n: Int = 0) = "%064x".format(n)

    /** The SDK's open, faked: [packed] of n opens for [digest] of n, whatever the claim's case; anything else is refused. */
    private val sdk = FakeSpiralPostArtifacts(openResult = { bytes, claim ->
        val n = bytes.decodeToString().removePrefix("packed ").toIntOrNull()
        if (n != null && claim.equals(digest(n), ignoreCase = true)) {
            val artifact = SpiralAppArtifact(digest(n), aSpiralAppManifest(appId = "tpl-$n"), "export default $n".toByteArray(), isCompiled = true)
            SpiralArtifactOpening.Opened(artifact)
        } else {
            SpiralArtifactOpening.Refused("digest_mismatch")
        }
    })

    private fun TestScope.store(loader: Loader, artifacts: FakeSpiralPostArtifacts = sdk) =
        DefaultSpiralAppArtifactStore(loader.client, testCoroutineDispatchers(), backgroundScope, artifacts)

    @Test
    fun `the bytes the digest names are fetched once, verified and kept, whatever the digest's case`() = runTest {
        val bytes = packed()
        val loader = Loader { Result.success(bytes) }
        val sut = store(loader)
        val digest = digest()
        val outcome = sut.artifact(digest.uppercase(), source) as SpiralArtifactOutcome.Fetched
        assertThat(outcome.artifact.manifest.appId).isEqualTo("tpl-0")
        assertThat(String(outcome.artifact.source)).isEqualTo("export default 0")
        assertThat(sut.isReady(digest)).isTrue()
        sut.artifact(digest, source)
        assertThat(loader.fetches).isEqualTo(1)
    }

    @Test
    fun `bytes the SDK refuses are refused and never kept`() = runTest {
        val loader = Loader { Result.success(packed(1)) }
        val sut = store(loader)
        val digest = digest(0)
        assertThat(sut.artifact(digest, source)).isEqualTo(SpiralArtifactOutcome.Refused)
        assertThat(sut.isReady(digest)).isFalse()
    }

    @Test
    fun `a refusal or an artifact too large is final for its source, never downloaded again, and decides nothing for another source`() = runTest {
        val junk = MediaSource("mxc://server/junk")
        val huge = MediaSource("mxc://server/huge")
        val loader = Loader { source ->
            when (source) {
                junk -> Result.success(packed(1))
                huge -> Result.failure(SpiralArtifactFetchException.TooLarge(MAX_BYTES + 1))
                else -> Result.success(packed())
            }
        }
        val sut = store(loader)
        val digest = digest()
        repeat(3) {
            assertThat(sut.artifact(digest, junk)).isEqualTo(SpiralArtifactOutcome.Refused)
            assertThat(sut.artifact(digest, huge)).isInstanceOf(SpiralArtifactOutcome.TooLarge::class.java)
        }
        assertThat(loader.fetches).isEqualTo(2)
        // The real post of the same digest is its own question
        assertThat(sut.artifact(digest, source)).isInstanceOf(SpiralArtifactOutcome.Fetched::class.java)
        assertThat(loader.fetches).isEqualTo(3)
    }

    @Test
    fun `a final answer forgotten at the reader's Retry or the app's return is downloaded once more, then remembered again`() = runTest {
        val junk = MediaSource("mxc://server/junk")
        val loader = Loader { Result.success(packed(1)) }
        val sut = store(loader)
        val digest = digest()
        assertThat(sut.artifact(digest, junk)).isEqualTo(SpiralArtifactOutcome.Refused)
        sut.forgetFinal(digest.uppercase())
        repeat(2) { assertThat(sut.artifact(digest, junk)).isEqualTo(SpiralArtifactOutcome.Refused) }
        assertThat(loader.fetches).isEqualTo(2)
    }

    @Test
    fun `a failure of the SDK itself is unavailable, not a refusal, and asked again`() = runTest {
        var fails = true
        val failing = FakeSpiralPostArtifacts(openResult = { bytes, claim -> if (fails) error("panicked") else sdk.open(bytes, claim) })
        val loader = Loader { Result.success(packed()) }
        val sut = store(loader, failing)
        assertThat(sut.artifact(digest(), source)).isEqualTo(SpiralArtifactOutcome.Unavailable)
        fails = false
        assertThat(sut.artifact(digest(), source)).isInstanceOf(SpiralArtifactOutcome.Fetched::class.java)
    }

    @Test
    fun `a failed fetch is unavailable, not kept, and fetched again the next time`() = runTest {
        val bytes = packed()
        val loader = Loader { Result.failure(IllegalStateException("offline")) }
        val sut = store(loader)
        val digest = digest()
        assertThat(sut.artifact(digest, source)).isEqualTo(SpiralArtifactOutcome.Unavailable)
        loader.bytes = { Result.success(bytes) }
        assertThat(sut.artifact(digest, source)).isInstanceOf(SpiralArtifactOutcome.Fetched::class.java)
        assertThat(loader.fetches).isEqualTo(2)
    }

    @Test
    fun `a post copying another's digest over junk bytes never decides what the real post gets`() = runTest {
        val bytes = packed()
        val junk = MediaSource("mxc://server/junk")
        val gate = CompletableDeferred<Unit>()
        val loader = Loader { source ->
            if (source == junk) {
                gate.await()
                Result.success(packed(1))
            } else {
                Result.success(bytes)
            }
        }
        val sut = store(loader)
        val digest = digest()
        // The junk post asks first, and its fetch is still on its way when the real one asks
        val copied = backgroundScope.async { sut.artifact(digest, junk) }
        runCurrent()
        val real = backgroundScope.async { sut.artifact(digest, source) }
        runCurrent()
        gate.complete(Unit)
        assertThat(real.await()).isInstanceOf(SpiralArtifactOutcome.Fetched::class.java)
        assertThat(copied.await()).isEqualTo(SpiralArtifactOutcome.Refused)
    }

    @Test
    fun `a read the SDK stops at its bound is too large, final, and never handed to its open`() = runTest {
        // Its open is the fake's lambdaError: a call fails the test
        val loader = Loader { Result.failure(SpiralArtifactFetchException.TooLarge(MAX_BYTES + 1)) }
        val sut = store(loader, FakeSpiralPostArtifacts())
        repeat(2) { assertThat(sut.artifact(digest(), source)).isEqualTo(SpiralArtifactOutcome.TooLarge(MAX_BYTES.toInt() + 1)) }
        assertThat(loader.fetches).isEqualTo(1)
        assertThat(sut.isReady(digest())).isFalse()
    }

    @Test
    fun `a lower bound past what an Int holds is too large at the most an Int says`() = runTest {
        val sut = store(Loader { Result.failure(SpiralArtifactFetchException.TooLarge(Long.MAX_VALUE)) }, FakeSpiralPostArtifacts())
        assertThat(sut.artifact(digest(), source)).isEqualTo(SpiralArtifactOutcome.TooLarge(Int.MAX_VALUE))
    }

    @Test
    fun `media the server doesn't have is not found, final for its source until Retry (D10)`() = runTest {
        val loader = Loader { Result.failure(SpiralArtifactFetchException.NotFound()) }
        val sut = store(loader, FakeSpiralPostArtifacts())
        repeat(2) { assertThat(sut.artifact(digest(), source)).isEqualTo(SpiralArtifactOutcome.NotFound) }
        assertThat(loader.fetches).isEqualTo(1)
        sut.forgetFinal(digest())
        assertThat(sut.artifact(digest(), source)).isEqualTo(SpiralArtifactOutcome.NotFound)
        assertThat(loader.fetches).isEqualTo(2)
    }

    @Test
    fun `media whose key or hash doesn't match the post is refused, final`() = runTest {
        val loader = Loader { Result.failure(SpiralArtifactFetchException.Undecryptable()) }
        val sut = store(loader, FakeSpiralPostArtifacts())
        repeat(2) { assertThat(sut.artifact(digest(), source)).isEqualTo(SpiralArtifactOutcome.Refused) }
        assertThat(loader.fetches).isEqualTo(1)
    }

    @Test
    fun `a read the SDK says is worth another try is unavailable, and tried again`() = runTest {
        val loader = Loader { Result.failure(SpiralArtifactFetchException.Unavailable()) }
        val sut = store(loader)
        assertThat(sut.artifact(digest(), source)).isEqualTo(SpiralArtifactOutcome.Unavailable)
        loader.bytes = { Result.success(packed()) }
        assertThat(sut.artifact(digest(), source)).isInstanceOf(SpiralArtifactOutcome.Fetched::class.java)
        assertThat(loader.fetches).isEqualTo(2)
    }

    @Test
    fun `what the SDK says no reader opens is too large, and isn't kept`() = runTest {
        val bytes = packed()
        val tooLarge = FakeSpiralPostArtifacts(openResult = { packed, _ -> SpiralArtifactOpening.TooLarge(packed.size.toLong()) })
        val sut = store(Loader { Result.success(bytes) }, tooLarge)
        assertThat(sut.artifact(digest(), source)).isEqualTo(SpiralArtifactOutcome.TooLarge(bytes.size))
        assertThat(sut.isReady(digest())).isFalse()
    }

    @Test
    fun `four posts of one app asking at once fetch it once`() = runTest {
        val bytes = packed()
        val gate = CompletableDeferred<Unit>()
        val loader = Loader {
            gate.await()
            Result.success(bytes)
        }
        val sut = store(loader)
        val asks = List(4) { backgroundScope.async { sut.artifact(digest(), source) } }
        runCurrent()
        gate.complete(Unit)
        assertThat(asks.map { it.await() }.all { it is SpiralArtifactOutcome.Fetched }).isTrue()
        assertThat(loader.fetches).isEqualTo(1)
    }

    @Test
    fun `sixteen are kept, the oldest out first`() = runTest {
        val sources = (0..16).map { MediaSource("mxc://n/$it") }
        val loader = Loader { Result.success(packed(sources.indexOf(it))) }
        val sut = store(loader)
        val digests = (0..16).map { n -> digest(n).also { sut.artifact(it, sources[n]) } }
        assertThat(sut.isReady(digests[0])).isFalse()
        assertThat(digests.drop(1).all(sut::isReady)).isTrue()
    }

    private companion object {
        const val MAX_BYTES = 1_000L
    }
}
