/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import org.junit.Assert.assertThrows
import org.junit.Test

class TaggedUnionTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `every state of an approval`() {
        bothWays("""{"status":"pending"}""", ApprovalStateResponse.Pending)
        bothWays("""{"status":"approved"}""", ApprovalStateResponse.Approved)
        bothWays("""{"status":"rejected"}""", ApprovalStateResponse.Rejected)
        bothWays("""{"status":"edited","new_body":"Hi"}""", ApprovalStateResponse.Edited("Hi"))
        bothWays("""{"status":"expired"}""", ApprovalStateResponse.Expired)
    }

    @Test
    fun `every decision on an approval`() {
        bothWays("""{"action":"approve"}""", DecideRequest.Approve)
        bothWays("""{"action":"reject"}""", DecideRequest.Reject)
        bothWays("""{"action":"edit","new_body":"Hi"}""", DecideRequest.Edit("Hi"))
    }

    @Test
    fun `every delivery of an approval`() {
        bothWays("""{"kind":"not_sent"}""", DeliveryResponse.NotSent)
        bothWays("""{"kind":"sent","event_id":"an-event"}""", DeliveryResponse.Sent("an-event"))
        bothWays("""{"kind":"send_failed","reason":"gone"}""", DeliveryResponse.SendFailed("gone"))
        bothWays("""{"kind":"deferred","deferred_kind":"outreach"}""", DeliveryResponse.Deferred("outreach"))
        bothWays("""{"kind":"applied"}""", DeliveryResponse.Applied)
    }

    @Test
    fun `every outcome of an outreach target, beside the target itself`() {
        bothWays(
            """{"status":"queued","id":"1","target_mxid":"@a:spiral.md"}""",
            EnqueueResponseItem("@a:spiral.md", EnqueueItemOutcome.Queued("1")),
        )
        bothWays(
            """{"status":"duplicate","target_mxid":"@a:spiral.md"}""",
            EnqueueResponseItem("@a:spiral.md", EnqueueItemOutcome.Duplicate),
        )
        bothWays(
            """{"status":"invalid","reason":"not an id","target_mxid":"a"}""",
            EnqueueResponseItem("a", EnqueueItemOutcome.Invalid("not an id")),
        )
        bothWays<EnqueueItemOutcome>("""{"status":"queued","id":"1"}""", EnqueueItemOutcome.Queued("1"))
    }

    @Test
    fun `a variant newer than the build is kept`() {
        bothWays("""{"status":"snoozed"}""", ApprovalStateResponse.Unknown("snoozed"))
        bothWays("""{"kind":"posted"}""", DeliveryResponse.Unknown("posted"))
        bothWays("""{"status":"later","target_mxid":"a"}""", EnqueueResponseItem("a", EnqueueItemOutcome.Unknown("later")))
        assertThat(decode<ApprovalStateResponse>("""{"status":"snoozed","until":{"at":1}}"""))
            .isEqualTo(ApprovalStateResponse.Unknown("snoozed"))
    }

    @Test
    fun `a field newer than the build is ignored, wherever the tag stands`() {
        assertThat(decode<DeliveryResponse>("""{"event_id":"an-event","at":12,"kind":"sent"}"""))
            .isEqualTo(DeliveryResponse.Sent("an-event"))
    }

    @Test
    fun `a malformed union is an error, not an unknown variant`() {
        listOf(
            """{}""",
            """{"status":null}""",
            """{"status":1}""",
            """{"status":"edited"}""",
            """{"status":"edited","new_body":null}""",
            """[]""",
            """"pending"""",
        ).forEach { text ->
            assertThrows(text, SerializationException::class.java) { decode<ApprovalStateResponse>(text) }
        }
        assertThrows(SerializationException::class.java) { decode<EnqueueResponseItem>("""{"status":"duplicate"}""") }
        assertThrows(SerializationException::class.java) { decode<DecideRequest>("""{"action":"postpone"}""") }
    }

    private inline fun <reified T> decode(text: String): T = json.decodeFromString(text)

    private inline fun <reified T : Any> bothWays(text: String, value: T) {
        val serializer: KSerializer<T> = unionSerializer(value)
        assertThat(json.decodeFromString(serializer, text)).isEqualTo(value)
        assertThat(json.encodeToJsonElement(serializer, value)).isEqualTo(json.parseToJsonElement(text))
    }

    /** The union's serializer, not its variant's: [value] is inferred as the variant. */
    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> unionSerializer(value: T): KSerializer<T> = when (value) {
        is ApprovalStateResponse -> serializer<ApprovalStateResponse>()
        is DecideRequest -> serializer<DecideRequest>()
        is DeliveryResponse -> serializer<DeliveryResponse>()
        is EnqueueItemOutcome -> serializer<EnqueueItemOutcome>()
        else -> serializer<EnqueueResponseItem>()
    } as KSerializer<T>
}
