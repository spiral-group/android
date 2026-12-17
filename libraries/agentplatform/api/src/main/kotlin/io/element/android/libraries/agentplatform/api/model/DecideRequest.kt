/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject

/**
 * The owner's decision on an approval.
 *
 * The app sends it and never receives it, so there is no unknown variant.
 *
 * Written by hand: the spec tags the variants by `action` without a discriminator. `tools/spiral/openapi/generate.py` checks the shape.
 */
@Serializable(with = DecideRequestSerializer::class)
sealed interface DecideRequest {
    data object Approve : DecideRequest

    data object Reject : DecideRequest

    /** Approve with other words. */
    data class Edit(val newBody: String) : DecideRequest
}

internal object DecideRequestSerializer : TaggedUnionSerializer<DecideRequest>("DecideRequest", "action") {
    override fun read(value: String, json: JsonObject): DecideRequest = when (value) {
        "approve" -> DecideRequest.Approve
        "reject" -> DecideRequest.Reject
        "edit" -> DecideRequest.Edit(json.text("new_body"))
        else -> throw SerializationException("DecideRequest: '$value'")
    }

    override fun write(value: DecideRequest): Pair<String, Map<String, String>> = when (value) {
        DecideRequest.Approve -> "approve" to emptyMap()
        DecideRequest.Reject -> "reject" to emptyMap()
        is DecideRequest.Edit -> "edit" to mapOf("new_body" to value.newBody)
    }
}
