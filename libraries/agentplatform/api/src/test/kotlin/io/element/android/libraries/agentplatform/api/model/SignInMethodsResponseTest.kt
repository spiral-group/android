/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import org.junit.Test

class SignInMethodsResponseTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `all five fields are read`() {
        val answer = json.decodeFromString<SignInMethodsResponse>(
            """{"phrase":true,"apple":false,"apple_available":true,"google":true,"google_available":true}"""
        )
        assertThat(answer).isEqualTo(SignInMethodsResponse(phrase = true, apple = false, appleAvailable = true, google = true, googleAvailable = true))
    }

    /** A server without Sign in with Google leaves both out: Google is unknown then, and the read is still an answer (google-sign-in § 7). */
    @Test
    fun `a server that leaves Google out still answers, with Google unknown`() {
        val answer = json.decodeFromString<SignInMethodsResponse>("""{"phrase":true,"apple":false,"apple_available":true}""")
        assertThat(answer.google).isNull()
        assertThat(answer.googleAvailable).isNull()
        assertThat(answer.phrase).isTrue()
    }
}
