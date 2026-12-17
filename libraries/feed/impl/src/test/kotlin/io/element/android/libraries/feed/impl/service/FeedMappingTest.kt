/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.impl.service

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.model.FeedActivityKind
import io.element.android.libraries.feed.api.model.FeedCommentState
import io.element.android.libraries.feed.api.model.FeedContentKind
import io.element.android.libraries.feed.api.model.FeedHeldReason
import io.element.android.libraries.feed.api.model.FeedNoticeKind
import io.element.android.libraries.feed.api.model.FeedNoticeTrigger
import io.element.android.libraries.feed.api.model.FeedPushAudience
import kotlinx.serialization.json.Json
import org.junit.Test
import io.element.android.libraries.agentplatform.api.model.FeedActivityPage as WireActivityPage
import io.element.android.libraries.agentplatform.api.model.FeedCommentPage as WireCommentPage
import io.element.android.libraries.agentplatform.api.model.FeedNoticePage as WireNoticePage
import io.element.android.libraries.agentplatform.api.model.FeedNotificationSettings as WireNotificationSettings
import io.element.android.libraries.agentplatform.api.model.FeedPage as WirePage

/** The wire as the server writes it, read the way the app's client reads it, and mapped. */
class FeedMappingTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `a page with the pinned post, ids lower-cased`() {
        val page = FeedMapping.page(
            json.decodeFromString<WirePage>("""{"items":[${post("01933F2A-0000-7000-8000-00000000000A")}],"next_cursor":"c1","pinned":${post("P")}}""")
        )
        assertThat(page.items.single().id).isEqualTo("01933f2a-0000-7000-8000-00000000000a")
        assertThat(page.pinned?.id).isEqualTo("p")
        assertThat(page.nextCursor).isEqualTo("c1")
        val post = page.items.single()
        assertThat(post.counts.likes).isEqualTo(3)
        assertThat(post.isLiked).isTrue()
        assertThat(post.content.kind).isEqualTo(FeedContentKind.Text)
        assertThat(post.author.displayName).isEqualTo("Ann")
    }

    @Test
    fun `no pinned post, and an empty page with a cursor is not the end`() {
        val page = FeedMapping.page(json.decodeFromString<WirePage>("""{"items":[],"next_cursor":"c2"}"""))
        assertThat(page.items).isEmpty()
        assertThat(page.pinned).isNull()
        assertThat(page.nextCursor).isEqualTo("c2")
    }

    @Test
    fun `newer values degrade instead of failing the page`() {
        val page = FeedMapping.page(
            json.decodeFromString<WirePage>(
                """{"items":[${post(
                    "a",
                    state = "quarantined",
                    kind = "poll"
                )},${post("b", state = "held", heldReason = "astrology")},${post("c", heldReason = "filter")}],"new_field":1}"""
            )
        )
        val (a, b, c) = page.items
        assertThat(a.state).isEqualTo(FeedPostState.Gone)
        assertThat(a.content.kind).isEqualTo(FeedContentKind.Other("poll"))
        assertThat(b.state).isEqualTo(FeedPostState.Held)
        assertThat(b.heldReason).isEqualTo(FeedHeldReason.Other("astrology"))
        // A reason is only a held post's.
        assertThat(c.heldReason).isNull()
    }

    @Test
    fun `an author without a name or a bio, and a withheld one`() {
        val page = FeedMapping.page(
            json.decodeFromString<WirePage>(
                """{"items":[${post(
                    "a",
                    author = """{"mxid":"@bob:spiral.md","official":false}"""
                )},${post("b", author = """{"mxid":"@x:spiral.md","official":false,"name":"Bad","bio":"bio","name_withheld":true}""")}]}"""
            )
        )
        val (bare, withheld) = page.items.map { it.author }
        assertThat(bare.name).isNull()
        assertThat(bare.bio).isNull()
        assertThat(bare.displayName).isEqualTo("bob")
        assertThat(bare.shownUserId).isEqualTo("@bob:spiral.md")
        assertThat(withheld.isNameWithheld).isTrue()
        assertThat(withheld.name).isNull()
        assertThat(withheld.bio).isNull()
        assertThat(withheld.displayName).isNull()
        assertThat(withheld.shownUserId).isNull()
    }

    @Test
    fun `comments keep a newer state and an absent sensitive is false`() {
        val page = FeedMapping.commentPage(
            json.decodeFromString<WireCommentPage>(
                """{"items":[{"id":"C1","post_id":"P1","author":{"mxid":"@a:s","official":false},"text":"t",""" +
                    """"created_at":"2026-11-25T10:00:00Z","state":"shadowed","viewer":{"can_delete":true,"is_author":false},""" +
                    """"reply_to":{"id":"C0","author":{"mxid":"@b:s","official":false}}}]}"""
            )
        )
        val comment = page.items.single()
        assertThat(comment.id).isEqualTo("c1")
        assertThat(comment.postId).isEqualTo("p1")
        assertThat(comment.replyTo?.id).isEqualTo("c0")
        assertThat(comment.state).isEqualTo(FeedCommentState.Other("shadowed"))
        assertThat(comment.isSensitive).isFalse()
        assertThat(comment.values.isVisible).isFalse()
    }

    @Test
    fun `an activity kind newer than the build is left out but moves the seen mark`() {
        val page = FeedMapping.activityPage(
            json.decodeFromString<WireActivityPage>(
                """{"items":[${entry(
                    "repost:1",
                    "repost",
                    "2026-11-25T12:00:00Z"
                )},${entry("like:p:2026-11-25", "like", "2026-11-25T11:00:00Z")}],"unread":3}"""
            )
        )
        assertThat(page.items.map { it.kind }).containsExactly(FeedActivityKind.Like)
        assertThat(page.newestAt.toString()).isEqualTo("2026-11-25T12:00:00Z")
        assertThat(page.unread).isEqualTo(3)
    }

    @Test
    fun `a notice of a newer kind and trigger, and push audiences`() {
        val page = FeedMapping.noticePage(
            json.decodeFromString<WireNoticePage>(
                """{"items":[{"id":"n","kind":"boosted","created_at":"2026-11-25T10:00:00Z","read":false,""" +
                    """"statement":{"automated":false,"trigger":"oracle"}}],"unread":1}"""
            )
        )
        val notice = page.items.single()
        assertThat(notice.kind).isEqualTo(FeedNoticeKind.Other("boosted"))
        assertThat(notice.statement.trigger).isEqualTo(FeedNoticeTrigger.Other("oracle"))
        assertThat(notice.statement.isDetectedByAutomatedMeans).isFalse()

        val settings = FeedMapping.notificationSettings(WireNotificationSettings(comments = "following", likes = "everyone", replies = "off"))
        assertThat(settings.comments).isEqualTo(FeedPushAudience.Other("following"))
        // A value this build doesn't know goes back as it came.
        assertThat(FeedMapping.notificationSettings(settings).comments).isEqualTo("following")
    }

    private fun post(
        id: String,
        state: String = "visible",
        kind: String = "text",
        heldReason: String? = null,
        author: String = """{"mxid":"@ann:spiral.md","official":false,"name":"Ann"}""",
    ) = """{"id":"$id","author":$author,"comments_enabled":true,"content":{"kind":"$kind","media":[],"sensitive":false,"text":"hello"},""" +
        """"counts":{"comments":1,"likes":3,"shares":0},"created_at":"2026-11-25T10:00:00Z","state":"$state",""" +
        """"viewer":{"hidden":false,"is_author":false,"liked":true}${heldReason?.let { ""","held_reason":"$it"""" }.orEmpty()}}"""

    private fun entry(id: String, kind: String, at: String) =
        """{"id":"$id","kind":"$kind","at":"$at","actors":[{"mxid":"@a:s","official":false}],"post_id":"p","post_preview":"pp","sensitive":false,"total":1,"unread":true}"""
}
