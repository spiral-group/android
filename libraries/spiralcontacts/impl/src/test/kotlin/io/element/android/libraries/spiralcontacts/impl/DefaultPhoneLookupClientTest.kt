/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupAnswer
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupFailure
import io.element.android.libraries.matrix.test.spiral.contacts.FakeSpiralPhoneLookupRules
import kotlinx.coroutines.test.runTest
import okhttp3.RequestBody
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Test
import kotlin.time.Duration.Companion.minutes

/** The requests and answers as they cross the wire: what they mean is Rust's (phone-lookup.json). */
class DefaultPhoneLookupClientTest {
    @Test
    fun `a success comes back with its status and its body as it came`() = runTest {
        val status = """{"available":true,"phone":null,"new_field":[1]}"""
        val client = clientWith(getPhone = { AgentPlatformResult.Success(status.toResponseBody()) })
        assertThat(client.status()).isEqualTo(PhoneLookupAnswer.Http(200, status))
        assertThat(clientWith(getPhone = { AgentPlatformResult.Success(null, 204) }).status()).isEqualTo(PhoneLookupAnswer.Http(204, ""))
    }

    @Test
    fun `a lookup sends the hashes it was given, once`() = runTest {
        val sent = mutableListOf<String>()
        val client = clientWith(lookup = { body ->
            assertThat(body.contentType().toString()).isEqualTo("application/json")
            sent += Buffer().also(body::writeTo).readUtf8()
            AgentPlatformResult.Success("{}".toResponseBody())
        })
        assertThat(client.lookup(listOf("h1", "h2"))).isEqualTo(PhoneLookupAnswer.Http(200, "{}"))
        assertThat(sent).containsExactly("""{"hashes":["h1","h2"]}""")
    }

    @Test
    fun `every failure of the platform's client is an answer of its own`() = runTest {
        val cases = listOf(
            AgentPlatformError.Http(429, body = """{"type":"/errors/lookup-quota-reached"}""") to
                PhoneLookupAnswer.Http(429, """{"type":"/errors/lookup-quota-reached"}"""),
            AgentPlatformError.Http(502, body = "<html>") to PhoneLookupAnswer.Http(502, "<html>"),
            AgentPlatformError.Http(401) to PhoneLookupAnswer.Http(401, ""),
            // How long the server asked to wait
            AgentPlatformError.Http(503, retryAfter = 2.minutes) to PhoneLookupAnswer.Http(503, "", retryAfterS = 120),
            AgentPlatformError.Network("IOException", mayHaveBeenSent = true) to PhoneLookupAnswer.NoAnswer(mayHaveBeenSent = true),
            AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false) to PhoneLookupAnswer.NoAnswer(mayHaveBeenSent = false),
            AgentPlatformError.Decoding("EOFException") to PhoneLookupAnswer.NoAnswer(mayHaveBeenSent = true),
            AgentPlatformError.InvalidRequest("IllegalArgumentException") to PhoneLookupAnswer.NotSent,
            AgentPlatformError.NoPlatform() to PhoneLookupAnswer.NoPlatform,
        )
        cases.forEach { (error, expected) ->
            val client = clientWith(getPhone = { AgentPlatformResult.Failure(error) }, lookup = { AgentPlatformResult.Failure(error) })
            assertWithMessage("${error.message}").that(client.status()).isEqualTo(expected)
            assertWithMessage("${error.message}").that(client.lookup(listOf("h"))).isEqualTo(expected)
        }
    }

    @Test
    fun `the newest answer about the number is there for a round, and one that says nothing of it takes nobody's place`() = runTest {
        val answers = ArrayDeque(
            listOf(
                AgentPlatformResult.Success("first".toResponseBody()),
                AgentPlatformResult.Success("second".toResponseBody()),
                AgentPlatformResult.Failure(AgentPlatformError.Network("IOException", mayHaveBeenSent = true)),
                AgentPlatformResult.Failure(AgentPlatformError.Http(502)),
            )
        )
        val client = clientWith(getPhone = { answers.removeFirst() }, lookup = { AgentPlatformResult.Success("found".toResponseBody()) })
        assertThat(client.lastStatus).isNull()
        client.status()
        assertThat(client.lastStatus).isEqualTo(PhoneLookupAnswer.Http(200, "first"))
        client.status()
        client.lookup(listOf("h"))
        repeat(2) { client.status() }
        assertThat(client.lastStatus).isEqualTo(PhoneLookupAnswer.Http(200, "second"))
    }

    private fun clientWith(
        getPhone: () -> AgentPlatformResult<ResponseBody?> = { error("not expected") },
        lookup: (RequestBody) -> AgentPlatformResult<ResponseBody?> = { error("not expected") },
    ) = DefaultPhoneLookupClient(
        client = FakeAgentPlatformClient(me = FakeMeApi(lookupContactsRawResult = lookup, getPhoneRawResult = getPhone)),
        rules = FakeSpiralPhoneLookupRules(failureResult = { answer ->
            PhoneLookupFailure.Server(null).takeUnless { answer is PhoneLookupAnswer.Http && answer.status in 200..299 }
        }),
    )
}
