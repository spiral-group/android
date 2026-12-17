/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Reads and writes a JSON object whose [tag] names its variant.
 *
 * kotlinx.serialization's own polymorphism wants every variant known in advance; here a tag this build does not know
 * is handed to [read] like any other, which keeps it (decision 96).
 */
internal abstract class TaggedUnionSerializer<T>(
    name: String,
    private val tag: String,
) : KSerializer<T> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor(name)

    protected abstract fun read(value: String, json: JsonObject): T

    /** The variant's tag and its other fields. */
    protected abstract fun write(value: T): Pair<String, Map<String, String>>

    override fun deserialize(decoder: Decoder): T {
        val json = (decoder as JsonDecoder).decodeJsonElement() as? JsonObject
            ?: throw SerializationException("${descriptor.serialName}: an object expected")
        return fromJson(json)
    }

    override fun serialize(encoder: Encoder, value: T) {
        (encoder as JsonEncoder).encodeJsonElement(toJson(value))
    }

    fun fromJson(json: JsonObject): T = read(json.text(tag), json)

    fun toJson(value: T): JsonObject {
        val (variant, fields) = write(value)
        return buildJsonObject {
            put(tag, variant)
            fields.forEach { (key, text) -> put(key, text) }
        }
    }

    /** A variant this build knows is malformed without its field: an error, not an unknown variant. */
    protected fun JsonObject.text(key: String): String = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?: throw SerializationException("${descriptor.serialName}: no text under '$key'")
}
