/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Where an approval stands.
 *
 * Written by hand: the spec tags the variants by `status` without a discriminator. `tools/spiral/openapi/generate.py` checks the shape.
 */
@Serializable(with = ApprovalStateResponseSerializer::class)
sealed interface ApprovalStateResponse {
    data object Pending : ApprovalStateResponse

    data object Approved : ApprovalStateResponse

    data object Rejected : ApprovalStateResponse

    /** Approved with the owner's own wording. */
    data class Edited(val newBody: String) : ApprovalStateResponse

    data object Expired : ApprovalStateResponse

    /** A variant newer than this build. */
    data class Unknown(val status: String) : ApprovalStateResponse
}

internal object ApprovalStateResponseSerializer : TaggedUnionSerializer<ApprovalStateResponse>("ApprovalStateResponse", "status") {
    override fun read(value: String, json: JsonObject): ApprovalStateResponse = when (value) {
        "pending" -> ApprovalStateResponse.Pending
        "approved" -> ApprovalStateResponse.Approved
        "rejected" -> ApprovalStateResponse.Rejected
        "edited" -> ApprovalStateResponse.Edited(json.text("new_body"))
        "expired" -> ApprovalStateResponse.Expired
        else -> ApprovalStateResponse.Unknown(value)
    }

    override fun write(value: ApprovalStateResponse): Pair<String, Map<String, String>> = when (value) {
        ApprovalStateResponse.Pending -> "pending" to emptyMap()
        ApprovalStateResponse.Approved -> "approved" to emptyMap()
        ApprovalStateResponse.Rejected -> "rejected" to emptyMap()
        is ApprovalStateResponse.Edited -> "edited" to mapOf("new_body" to value.newBody)
        ApprovalStateResponse.Expired -> "expired" to emptyMap()
        is ApprovalStateResponse.Unknown -> value.status to emptyMap()
    }
}
