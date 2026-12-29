/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spirallinks

import io.element.android.libraries.spiralrules.json.isJsonNestedTooDeep
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What `GET https://<host>/join/{token}` says about an invitation. */
sealed interface InviteLookup {
    /** @property inviter null for a campaign's link. */
    data class Valid(val inviter: Inviter?) : InviteLookup

    /** It can't be used by anybody any more, or never could. */
    enum class Dead : InviteLookup {
        Expired,

        /** Everybody it allowed has joined. */
        UsedUp,

        /** The server knows no such invitation, or one that was taken back. */
        Unknown,
    }

    /** No answer, or one this build can't read, which is never a "no". */
    data object Failed : InviteLookup

    data class Inviter(val displayName: String, val userId: String)

    companion object {
        /** Reads the answer's [body]. Its status code says nothing. */
        fun read(body: String): InviteLookup {
            val answer = parseObject(body) ?: return Failed
            return when (answer.string("state")) {
                "valid" -> validLookup(answer["inviter"])
                "expired" -> Dead.Expired
                "exhausted" -> Dead.UsedUp
                "invalid" -> Dead.Unknown
                else -> Failed
            }
        }

        private val userIdShape = Regex("@[^:\\s/]+:[^\\s/]+")

        private fun validLookup(inviter: JsonElement?): InviteLookup = when (inviter) {
            null, JsonNull -> Valid(inviter = null)
            else -> {
                val displayName = (inviter as? JsonObject)?.string("display_name")
                val userId = (inviter as? JsonObject)?.string("mxid")?.takeIf(userIdShape::matches)
                if (displayName == null || userId == null) Failed else Valid(Inviter(displayName, userId))
            }
        }

        private fun parseObject(body: String): JsonObject? = try {
            if (isJsonNestedTooDeep(body)) null else Json.parseToJsonElement(body) as? JsonObject
        } catch (_: SerializationException) {
            null
        }

        private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}

/** What an invitation opened by someone who is already signed in leads to. No seat is touched. */
sealed interface SignedInInviteOutcome {
    data class OpenProfile(val userId: String) : SignedInInviteOutcome

    /** They get a notice that they have joined already. */
    data object AlreadyMember : SignedInInviteOutcome
    data object Failed : SignedInInviteOutcome
}

fun InviteLookup.signedInOutcome(): SignedInInviteOutcome = when (this) {
    is InviteLookup.Valid -> inviter?.let { SignedInInviteOutcome.OpenProfile(it.userId) } ?: SignedInInviteOutcome.AlreadyMember
    is InviteLookup.Dead -> SignedInInviteOutcome.AlreadyMember
    InviteLookup.Failed -> SignedInInviteOutcome.Failed
}
