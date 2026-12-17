/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.push

import com.google.common.truth.Expect
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiralrules.flag
import io.element.android.libraries.spiralrules.number
import io.element.android.libraries.spiralrules.text
import io.element.android.libraries.spiralrules.vectors
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test

class PushRulesTest {
    @get:Rule
    val expect: Expect = Expect.create()

    @Test
    fun `the payload vectors`() {
        for (vector in vectors("push_payloads.json").jsonArray.map { it.jsonObject }) {
            val data = vector.getValue("data").jsonObject.mapValues { it.value.text }
            val payload = SpiralPushPayload.parse(data)
            val claimed = vector["claimed"].flag ?: true
            expect.withMessage("claimed $data").that(SpiralPushPayload.claims(data)).isEqualTo(claimed)
            when (vector["parse"].text) {
                "matrix" -> expect.withMessage("$data").that(payload).isNull()
                "badge" -> expect.withMessage("$data").that(payload).isEqualTo(SpiralPushPayload.BadgeOnly)
                "invalid" -> expect.withMessage("$data").that(payload)
                    .isEqualTo(SpiralPushPayload.Invalid(vector.getValue("keys").jsonArray.map { it.text!! }))
                "subject" -> expect.withMessage("$data").that((payload as SpiralPushPayload.Subject).reason).isEqualTo(vector["reason"].text)
            }
            if (vector["shown"].flag == false) {
                expect.withMessage("not shown $data").that(payload).isInstanceOf(SpiralPushPayload.Invalid::class.java)
            }
            if ("key" in vector) checkContent(vector, payload as SpiralPushPayload.Subject)
        }
    }

    private fun checkContent(vector: JsonObject, subject: SpiralPushPayload.Subject) {
        val content = SpiralPushContent.of(subject)
        val key = vector["key"].text!!
        when (val body = content.body) {
            // The words are ApprovalEscalation's, the card's own reading, proved by its own vectors (ApprovalRulesTest, W1 § 16 B)
            is SpiralPushBody.Approval -> {
                expect.withMessage("$subject key").that(key).startsWith("notification_approval_body")
                expect.withMessage("$subject reason").that(body.reason).isEqualTo(subject.reason)
            }
            is SpiralPushBody.Fixed -> expect.withMessage("$subject key").that(body.key).isEqualTo(key)
        }
        expect.withMessage("$subject channel").that(content.channel.name.lowercase()).isEqualTo(vector["channel"].text)
        expect.withMessage("$subject actions").that(content.hasActions).isEqualTo(vector["actions"].flag)
        expect.withMessage("$subject route").that(content.route?.asText()).isEqualTo(vector["route"].text)
        if ("entry" in vector) expect.withMessage("$subject entry").that(content.entryId).isEqualTo(vector["entry"].text)
    }

    private fun SpiralPushRoute.asText(): String = when (this) {
        is SpiralPushRoute.Approval -> "approval/$id"
        is SpiralPushRoute.Verification -> "verification/$id"
        SpiralPushRoute.Notices -> "notices"
        is SpiralPushRoute.Post -> "post/$id"
    }

    @Test
    fun `a subject's text holds the kind only`() {
        val subject = SpiralPushPayload.parse(
            mapOf("spiral_kind" to "approval", "spiral_id" to "secret-id", "spiral_reason" to "always", "cs" to "secret-cs"),
        )
        assertThat(subject.toString()).isEqualTo("Subject(approval)")
        assertThat(SpiralPushPayload.Invalid(listOf("cs", "spiral_kind")).toString()).doesNotContain("secret")
    }

    @Test
    fun `categories follow the kind`() {
        fun category(kind: String, post: String? = "p") =
            SpiralPushContent.of(SpiralPushPayload.Subject(kind, "x", null, post, "2026-10-30", null)).category
        assertThat(category("approval")).isEqualTo(SpiralPushCategory.Reminder)
        assertThat(category("verification")).isEqualTo(SpiralPushCategory.Reminder)
        assertThat(category("feed_like")).isEqualTo(SpiralPushCategory.Social)
        assertThat(category("feed_comment")).isEqualTo(SpiralPushCategory.Social)
        assertThat(category("feed_notice")).isEqualTo(SpiralPushCategory.None)
        assertThat(category("feed_reply", post = null)).isEqualTo(SpiralPushCategory.None)
    }

    @Test
    fun `the feed words vectors`() {
        for (vector in vectors("feed_push_words.json").jsonArray.map { it.jsonObject }) {
            val entry = vector.getValue("entry").jsonObject
            val words = FeedPushWords.of(
                FeedPushEntry(
                    kind = entry["kind"].text!!,
                    actors = (entry.getValue("actors") as JsonArray).map { it.jsonObject }.map {
                        FeedPushActor(it["mxid"].text!!, it["name"].text, it["name_withheld"].flag ?: false)
                    },
                    total = entry["total"].number!!,
                    preview = entry["preview"].text,
                    sensitive = entry["sensitive"].flag!!,
                ),
            )
            expect.withMessage("body $entry").that(words?.let(::english)).isEqualTo(vector["body"].text)
            if (words != null) expect.withMessage("sub $entry").that((words as? FeedPushWords.Quote)?.context?.let(::english)).isEqualTo(vector["sub"].text)
        }
    }

    // The EN strings of spiral-strings, as iOS has them
    private fun english(words: FeedPushWords): String {
        val name = words.name ?: "Spiral member"
        return when (words) {
            is FeedPushWords.LikedOne -> "$name liked your post"
            is FeedPushWords.LikedMany -> "$name and ${words.others} ${if (words.others == 1) "other" else "others"} liked your post"
            is FeedPushWords.Quote -> "$name: ${words.preview}"
        }
    }

    private fun english(context: FeedPushWords.Context): String = when (context) {
        FeedPushWords.Context.Comment -> "Comment on your post"
        FeedPushWords.Context.Reply -> "Reply to your comment"
    }
}
