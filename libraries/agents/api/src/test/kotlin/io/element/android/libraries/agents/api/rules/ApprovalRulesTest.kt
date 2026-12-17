/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.rules

import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test

class ApprovalRulesTest {
    @Test
    fun `the escalation vectors`() {
        val vectors = vectors("escalation.json", "ca2e234a93a0b60d504b8d10fb55e9957f158c96a94f05ec4e79b88d5dd1e595")
        for (vector in vectors) {
            val escalation = ApprovalEscalation.of(vector.text("reason"), vector.text("kind"), checkNotNull(vector.flag("hasVisitor")))
            assertWithMessage("card of $vector").that(escalation.cardText.key).isEqualTo(vector.text("card"))
            assertWithMessage("push of $vector").that(escalation.pushText.key).isEqualTo(vector.text("push"))
            assertWithMessage("words of $vector").that((escalation as? ApprovalEscalation.Keywords)?.words).isEqualTo(vector.text("arg"))
        }
        assertWithMessage("vectors").that(vectors).hasSize(11)
    }

    @Test
    fun `the approval context vectors`() {
        val vectors = vectors("approval_context.json", "724bd25ec9f2cb9e9e38ac876c023d59bedf510f4c5b377fd87605e95497fc51")
        for (vector in vectors) {
            val context = ApprovalContext.of(checkNotNull(vector["snapshot"]), draftBody = "D", targetRoomId = "!t:s")
            val type = when (context) {
                is ApprovalContext.BlockRequest -> "block_request"
                is ApprovalContext.ColdOutreach -> "cold_outreach"
                is ApprovalContext.FirstContact -> "first_contact"
                is ApprovalContext.Generic -> "generic"
                is ApprovalContext.Unknown -> "unknown"
            }
            assertWithMessage("type of $vector").that(type).isEqualTo(vector.text("type"))
            assertWithMessage("counterpart of $vector").that(context.counterpart).isEqualTo(vector.text("counterpart"))
            if (context is ApprovalContext.ColdOutreach) {
                val warnings = (vector["warnings"] as JsonArray).map { (it as JsonPrimitive).content }
                assertWithMessage("warnings of $vector").that(context.warnings).isEqualTo(warnings)
            }
            if (context is ApprovalContext.BlockRequest) {
                assertWithMessage("room of $vector").that(context.roomId).isEqualTo(vector.text("room"))
                assertWithMessage("direct of $vector").that(context.isDirect).isEqualTo(vector.flag("direct"))
                assertWithMessage("reason of $vector").that(context.reason).isEqualTo(vector.text("reason"))
                assertWithMessage("message of $vector").that(context.message).isEqualTo(vector.text("message"))
            }
        }
        assertWithMessage("vectors").that(vectors).hasSize(11)
    }

    @Test
    fun `a block request without whom it blocks is not approved or edited, only rejected`() {
        fun context(snapshot: String) = ApprovalContext.of(Json.parseToJsonElement(snapshot), "D", "!t:s")
        for (nobody in listOf("""{"kind":"block_sender"}""", """{"kind":"block_sender","target_mxid":"d"}""", """{"kind":"block_sender","target_mxid":7}""")) {
            assertWithMessage(nobody).that(context(nobody).allowsApprove).isFalse()
            assertWithMessage(nobody).that(context(nobody).allowsEdit).isFalse()
        }
        val block = context("""{"kind":"block_sender","target_mxid":"@d:s"}""")
        assertWithMessage("block").that(block.allowsApprove).isTrue()
        assertWithMessage("block").that(block.allowsEdit).isFalse()
        for (other in listOf("{}", """{"visitor_mxid":"@a:s"}""", """{"kind":"cold_outreach"}""", """{"kind":"later"}""")) {
            assertWithMessage(other).that(context(other).allowsApprove).isTrue()
            assertWithMessage(other).that(context(other).allowsEdit).isTrue()
        }
    }

    @Test
    fun `a snapshot that isn't an object, and a kind that isn't text, are a generic card`() {
        val number = JsonPrimitive(1)
        assertWithMessage("no object").that(ApprovalContext.of(number, "D", "!t:s")).isEqualTo(ApprovalContext.Generic(null))
        assertWithMessage("no text").that(ApprovalContext.of(JsonObject(mapOf("kind" to number)), "D", "!t:s")).isEqualTo(ApprovalContext.Generic(null))
    }
}
