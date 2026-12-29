/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.language

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.AgentPlatformClientFactory
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeSessionControlsApi
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralVoiceLanguages
import io.element.android.libraries.preferences.test.FakePreferenceDataStoreFactory
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Test
import java.io.IOException

/** The catalog's body as the platform sent it; any failure of the read is a failed read, which the catalog keeps apart from an empty one. */
class SpiralVoiceCatalogReaderTest {
    @Test
    fun `the body comes as the platform sent it`() = runTest {
        assertThat(reader { AgentPlatformResult.Success("""{"languages":[]}""".toResponseBody()) }.read(A_SESSION_ID).getOrNull())
            .isEqualTo("""{"languages":[]}""")
    }

    @Test
    fun `a platform failure, a body that breaks off, or no account is a failed read`() = runTest {
        assertThat(reader { AgentPlatformResult.Failure(AgentPlatformError.NoPlatform()) }.read(A_SESSION_ID).isFailure).isTrue()
        assertThat(reader { AgentPlatformResult.Success(brokenBody()) }.read(A_SESSION_ID).isFailure).isTrue()
        val noAccount = SpiralVoiceCatalogReader(FakeMatrixClientProvider { Result.failure(AN_EXCEPTION) }, { error("not asked") }, testCoroutineDispatchers())
        assertThat(noAccount.read(A_SESSION_ID).isFailure).isTrue()
    }

    @Test
    fun `a failed or unparsable read keeps the catalog apart from an empty one`() = runTest {
        var answer: AgentPlatformResult<ResponseBody> = AgentPlatformResult.Failure(AgentPlatformError.NoPlatform())
        val catalog = DataStoreVoiceLanguageCatalog(
            preferenceDataStoreFactory = FakePreferenceDataStoreFactory(),
            reader = reader { answer },
            rules = FakeSpiralVoiceLanguages(parseCatalogLambda = { if (it == "ok") listOf(VoiceLanguage("uk", "Ukrainian")) else null }),
            systemClock = FakeSystemClock(),
        )
        assertThat(catalog.load(A_SESSION_ID)).isEqualTo(CatalogLoad(null, isReadFailed = true))
        answer = AgentPlatformResult.Success("<html>".toResponseBody())
        assertThat(catalog.load(A_SESSION_ID)).isEqualTo(CatalogLoad(null, isReadFailed = true))
        answer = AgentPlatformResult.Success("ok".toResponseBody())
        assertThat(catalog.load(A_SESSION_ID)).isEqualTo(CatalogLoad(listOf(VoiceLanguage("uk", "Ukrainian")), isReadFailed = false))
    }

    private fun TestScope.reader(answer: () -> AgentPlatformResult<ResponseBody>): SpiralVoiceCatalogReader {
        val client = FakeAgentPlatformClient(sessionControls = FakeSessionControlsApi(getVoiceLanguagesResult = answer))
        return SpiralVoiceCatalogReader(
            matrixClientProvider = FakeMatrixClientProvider { Result.success(FakeMatrixClient()) },
            agentPlatformClientFactory = AgentPlatformClientFactory { client },
            dispatchers = testCoroutineDispatchers(),
        )
    }

    /** A body whose connection drops while it is read. */
    private fun brokenBody(): ResponseBody = object : ResponseBody() {
        override fun contentType() = null
        override fun contentLength() = -1L
        override fun source(): BufferedSource = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long = throw IOException("dropped")
            override fun timeout() = Timeout.NONE
            override fun close() = Unit
        }.buffer()
    }
}
