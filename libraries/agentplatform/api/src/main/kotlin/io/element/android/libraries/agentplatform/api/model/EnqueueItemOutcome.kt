/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * What became of one target of an outreach request.
 *
 * Written by hand: the spec tags the variants by `status` without a discriminator. `tools/spiral/openapi/generate.py` checks the shape.
 */
@Serializable(with = EnqueueItemOutcomeSerializer::class)
sealed interface EnqueueItemOutcome {
    /** Queued, under this id. */
    data class Queued(val id: String) : EnqueueItemOutcome

    /** The target already has an unfinished row for this agent. */
    data object Duplicate : EnqueueItemOutcome

    /** Not a Matrix id. */
    data class Invalid(val reason: String) : EnqueueItemOutcome

    /** A variant newer than this build. */
    data class Unknown(val status: String) : EnqueueItemOutcome
}

internal object EnqueueItemOutcomeSerializer : TaggedUnionSerializer<EnqueueItemOutcome>("EnqueueItemOutcome", "status") {
    override fun read(value: String, json: JsonObject): EnqueueItemOutcome = when (value) {
        "queued" -> EnqueueItemOutcome.Queued(json.text("id"))
        "duplicate" -> EnqueueItemOutcome.Duplicate
        "invalid" -> EnqueueItemOutcome.Invalid(json.text("reason"))
        else -> EnqueueItemOutcome.Unknown(value)
    }

    override fun write(value: EnqueueItemOutcome): Pair<String, Map<String, String>> = when (value) {
        is EnqueueItemOutcome.Queued -> "queued" to mapOf("id" to value.id)
        EnqueueItemOutcome.Duplicate -> "duplicate" to emptyMap()
        is EnqueueItemOutcome.Invalid -> "invalid" to mapOf("reason" to value.reason)
        is EnqueueItemOutcome.Unknown -> value.status to emptyMap()
    }
}
