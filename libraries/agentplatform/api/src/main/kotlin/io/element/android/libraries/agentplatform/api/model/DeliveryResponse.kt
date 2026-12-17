/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * What became of the action behind an approval.
 *
 * Written by hand: the spec tags the variants by `kind` without a discriminator. `tools/spiral/openapi/generate.py` checks the shape.
 */
@Serializable(with = DeliveryResponseSerializer::class)
sealed interface DeliveryResponse {
    /** The approval was rejected: no message was sent. */
    data object NotSent : DeliveryResponse

    /** The agent's message landed in the room. */
    data class Sent(val eventId: String) : DeliveryResponse

    /** The decision was recorded but the send failed. */
    data class SendFailed(val reason: String) : DeliveryResponse

    /** Reaching the app would be a server's bug: the specialised delivery did not run. */
    data class Deferred(val deferredKind: String) : DeliveryResponse

    /** The approved action was carried out and sends no message. */
    data object Applied : DeliveryResponse

    /** A variant newer than this build. */
    data class Unknown(val kind: String) : DeliveryResponse
}

internal object DeliveryResponseSerializer : TaggedUnionSerializer<DeliveryResponse>("DeliveryResponse", "kind") {
    override fun read(value: String, json: JsonObject): DeliveryResponse = when (value) {
        "not_sent" -> DeliveryResponse.NotSent
        "sent" -> DeliveryResponse.Sent(json.text("event_id"))
        "send_failed" -> DeliveryResponse.SendFailed(json.text("reason"))
        "deferred" -> DeliveryResponse.Deferred(json.text("deferred_kind"))
        "applied" -> DeliveryResponse.Applied
        else -> DeliveryResponse.Unknown(value)
    }

    override fun write(value: DeliveryResponse): Pair<String, Map<String, String>> = when (value) {
        DeliveryResponse.NotSent -> "not_sent" to emptyMap()
        is DeliveryResponse.Sent -> "sent" to mapOf("event_id" to value.eventId)
        is DeliveryResponse.SendFailed -> "send_failed" to mapOf("reason" to value.reason)
        is DeliveryResponse.Deferred -> "deferred" to mapOf("deferred_kind" to value.deferredKind)
        DeliveryResponse.Applied -> "applied" to emptyMap()
        is DeliveryResponse.Unknown -> value.kind to emptyMap()
    }
}
