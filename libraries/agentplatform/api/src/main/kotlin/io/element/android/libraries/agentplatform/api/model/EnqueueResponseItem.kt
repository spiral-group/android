/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One target of an outreach request and what became of it.
 *
 * Written by hand: on the wire the outcome's fields are the item's own.
 */
@Serializable(with = EnqueueResponseItemSerializer::class)
data class EnqueueResponseItem(
    val targetMxid: String,
    val outcome: EnqueueItemOutcome,
)

internal object EnqueueResponseItemSerializer : KSerializer<EnqueueResponseItem> {
    private const val TARGET = "target_mxid"

    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("EnqueueResponseItem")

    override fun deserialize(decoder: Decoder): EnqueueResponseItem {
        val json = (decoder as JsonDecoder).decodeJsonElement() as? JsonObject
        val target = (json?.get(TARGET) as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw SerializationException("EnqueueResponseItem: no text under '$TARGET'")
        return EnqueueResponseItem(target, EnqueueItemOutcomeSerializer.fromJson(json))
    }

    override fun serialize(encoder: Encoder, value: EnqueueResponseItem) {
        val outcome = EnqueueItemOutcomeSerializer.toJson(value.outcome)
        (encoder as JsonEncoder).encodeJsonElement(JsonObject(outcome + (TARGET to JsonPrimitive(value.targetMxid))))
    }
}
