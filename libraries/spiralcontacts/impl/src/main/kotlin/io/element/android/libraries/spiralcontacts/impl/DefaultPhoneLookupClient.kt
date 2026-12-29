/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.LookupRequest
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupAnswer
import io.element.android.libraries.matrix.api.spiral.contacts.SpiralPhoneLookupRules
import io.element.android.libraries.spiralcontacts.api.PhoneLookupClient
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody

/**
 * Over the generated `me` operations: a success's body passes whole, a failure's as far as the platform's client keeps one (64 KB, far more
 * than a problem of the platform's; a longer page isn't one, and its status says enough). Neither is retried here or below: OkHttp's retry is off, the
 * client's own only reads a `GET` again after a dropped connection, and a lookup, which the server counts, is sent again only with a
 * fresh token after a `401`, which is refused before anything is counted.
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultPhoneLookupClient(
    private val client: AgentPlatformClient,
    private val rules: SpiralPhoneLookupRules,
) : PhoneLookupClient {
    @Volatile override var lastStatus: PhoneLookupAnswer? = null
        private set

    override suspend fun status(): PhoneLookupAnswer = client.me.getPhoneRaw().toAnswer().also { if (rules.failure(it) == null) lastStatus = it }

    override suspend fun lookup(hashes: List<String>): PhoneLookupAnswer {
        val body = Json.encodeToString(LookupRequest(hashes = hashes)).encodeToByteArray().toRequestBody(JSON)
        return client.me.lookupContactsRaw(body).toAnswer()
    }

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}

private fun AgentPlatformResult<ResponseBody?>.toAnswer(): PhoneLookupAnswer = when (this) {
    // In memory already, whole
    is AgentPlatformResult.Success -> PhoneLookupAnswer.Http(status, value?.string().orEmpty())
    is AgentPlatformResult.Failure -> when (val error = error) {
        is AgentPlatformError.Http -> PhoneLookupAnswer.Http(error.status, error.body, error.retryAfter?.inWholeSeconds?.toInt())
        is AgentPlatformError.Network -> PhoneLookupAnswer.NoAnswer(error.mayHaveBeenSent)
        is AgentPlatformError.InvalidRequest -> PhoneLookupAnswer.NotSent
        // A success whose body didn't arrive: counted, and nothing to read
        is AgentPlatformError.Decoding -> PhoneLookupAnswer.NoAnswer(mayHaveBeenSent = true)
        is AgentPlatformError.NoPlatform -> PhoneLookupAnswer.NoPlatform
    }
}
