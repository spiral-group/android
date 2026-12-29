/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.timeline.item.event

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.item.event.InteractiveDraftCode
import io.element.android.libraries.matrix.api.timeline.item.event.InteractiveDraftMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.InteractivePostMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.OtherMessageType
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustEventTimelineItem
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiLazyTimelineItemProvider
import io.element.android.libraries.matrix.test.A_UNIQUE_ID
import org.junit.Test
import org.matrix.rustcomponents.sdk.InteractiveDraftContent
import org.matrix.rustcomponents.sdk.InteractiveDraftSource
import org.matrix.rustcomponents.sdk.InteractivePostContent
import org.matrix.rustcomponents.sdk.MessageContent
import org.matrix.rustcomponents.sdk.MessageType
import org.matrix.rustcomponents.sdk.MsgLikeContent
import org.matrix.rustcomponents.sdk.MsgLikeKind
import org.matrix.rustcomponents.sdk.TextMessageContent
import org.matrix.rustcomponents.sdk.TimelineItemContent

class SpiralMessageTypeMapperTest {
    private val sut = EventMessageMapper()

    @Test
    fun `an unknown message keeps the rest of its content`() {
        val result = sut.mapMessageType(MessageType.Other("com.spiral.notice", "body", """{"com.spiral.notice":{"kind":"welcome"}}"""))
        assertThat(result).isEqualTo(OtherMessageType("com.spiral.notice", "body", """{"com.spiral.notice":{"kind":"welcome"}}"""))
    }

    @Test
    fun `a post with an encrypted artifact`() {
        val file = """{"url":"mxc://server/a#b","v":"v2","key":{"k":"x"}}"""
        val result = sut.mapMessageType(MessageType.InteractivePost(aPost(url = "mxc://server/ignored", fileJson = file)))
        assertThat(result).isEqualTo(
            InteractivePostMessageType(
                body = "Where to?",
                appId = "tpl-poll",
                runtime = "1.2",
                title = "Poll",
                aspect = "4:3",
                stateChannel = "matrix",
                sha256 = "abc",
                source = MediaSource(url = "mxc://server/a#b", json = """{"file":$file}"""),
            )
        )
    }

    @Test
    fun `a post with a plain artifact`() {
        val result = sut.mapMessageType(MessageType.InteractivePost(aPost(url = "mxc://server/a", fileJson = null)))
        assertThat((result as InteractivePostMessageType).source).isEqualTo(MediaSource(url = "mxc://server/a", json = null))
    }

    @Test
    fun `a file that can't be read doesn't break the timeline`() {
        val result = sut.mapMessageType(MessageType.InteractivePost(aPost(url = null, fileJson = "not json")))
        assertThat((result as InteractivePostMessageType).source.safeUrl).isEmpty()
    }

    @Test
    fun `a draft keeps the manifest and a target it can't check`() {
        val result = sut.mapMessageType(
            MessageType.InteractiveDraft(
                InteractiveDraftContent(
                    body = "body",
                    title = "Poll",
                    aspect = "4:3",
                    source = InteractiveDraftSource.Inline(manifestJson = """{"b":1,"a":2}""", source = "code", sha256 = "abc"),
                    version = UInt.MAX_VALUE,
                    generatedByAgentId = "agent",
                    targetRoomId = "not a room",
                )
            )
        )
        assertThat(result).isEqualTo(
            InteractiveDraftMessageType(
                body = "body",
                title = "Poll",
                aspect = "4:3",
                code = InteractiveDraftCode.Inline(manifestJson = """{"b":1,"a":2}""", source = "code"),
                sha256 = "abc",
                version = 4_294_967_295L,
                generatedByAgentId = "agent",
                targetRoomId = "not a room",
            )
        )
    }

    @Test
    fun `a draft whose code is a file is read as one, its file under file for the SDK's fetch`() {
        val file = """{"v":"v2","url":"mxc://spiral.md/abc","key":{"k":"secret"},"iv":"iv","hashes":{"sha256":"h"}}"""
        val result = sut.mapMessageType(
            MessageType.InteractiveDraft(
                InteractiveDraftContent(
                    body = "body",
                    title = "Draughts",
                    aspect = "1:1",
                    source = InteractiveDraftSource.File(fileJson = file, sha256 = "def"),
                    version = 2u,
                    generatedByAgentId = null,
                    targetRoomId = null,
                )
            )
        ) as InteractiveDraftMessageType
        assertThat(result.sha256).isEqualTo("def")
        val code = result.code as InteractiveDraftCode.File
        assertThat(code.source.json).isEqualTo("""{"file":$file}""")
        assertThat(code.source.safeUrl).isEqualTo("mxc://spiral.md/abc")
        // The file's key is never in a log line made from the draft
        assertThat(result.toString()).doesNotContain("secret")
    }

    @Test
    fun `a post or a draft can't be edited as text`() {
        assertThat(isEditable(MessageType.InteractivePost(aPost(url = "mxc://server/a", fileJson = null)))).isFalse()
        assertThat(
            isEditable(
                MessageType.InteractiveDraft(
                    InteractiveDraftContent("body", "title", "1:1", InteractiveDraftSource.Inline("{}", "code", "abc"), 1u, null, null)
                )
            )
        ).isFalse()
        assertThat(isEditable(MessageType.Text(TextMessageContent(body = "Hello", formatted = null)))).isTrue()
    }

    @Test
    fun `a post or a draft that came in the clear carries the fact, and a text never does`() {
        assertThat(mapped(MessageType.InteractivePost(aPost(url = "mxc://server/a", fileJson = null)), cameInClear = true).cameInClear).isTrue()
        assertThat(mapped(MessageType.InteractivePost(aPost(url = "mxc://server/a", fileJson = null)), cameInClear = false).cameInClear).isFalse()
        val draft = MessageType.InteractiveDraft(
            InteractiveDraftContent("body", "title", "1:1", InteractiveDraftSource.Inline("{}", "code", "abc"), 1u, null, null)
        )
        assertThat(mapped(draft, cameInClear = true).cameInClear).isTrue()
        assertThat(mapped(MessageType.Text(TextMessageContent(body = "Hello", formatted = null)), cameInClear = true).cameInClear).isFalse()
    }

    private fun mapped(type: MessageType, cameInClear: Boolean) = EventTimelineItemMapper().map(
        aRustEventTimelineItem(
            content = TimelineItemContent.MsgLike(
                MsgLikeContent(
                    kind = MsgLikeKind.Message(MessageContent(msgType = type, body = "body", isEdited = false, mentions = null)),
                    threadRoot = null,
                    inReplyTo = null,
                    threadSummary = null,
                )
            ),
            lazyProvider = FakeFfiLazyTimelineItemProvider(cameInClear = cameInClear),
        ),
        A_UNIQUE_ID,
    )

    private fun isEditable(type: MessageType) = EventTimelineItemMapper().map(
        aRustEventTimelineItem(
            isEditable = true,
            content = TimelineItemContent.MsgLike(
                MsgLikeContent(
                    kind = MsgLikeKind.Message(MessageContent(msgType = type, body = "body", isEdited = false, mentions = null)),
                    threadRoot = null,
                    inReplyTo = null,
                    threadSummary = null,
                )
            ),
        ),
        A_UNIQUE_ID,
    ).isEditable

    private fun aPost(url: String?, fileJson: String?) = InteractivePostContent(
        body = "Where to?",
        appId = "tpl-poll",
        runtime = "1.2",
        title = "Poll",
        aspect = "4:3",
        stateChannel = "matrix",
        sha256 = "abc",
        url = url,
        fileJson = fileJson,
    )
}
