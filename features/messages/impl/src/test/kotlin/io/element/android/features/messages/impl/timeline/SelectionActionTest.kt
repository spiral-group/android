/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.timeline

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.aStaticLocationMode
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemLocationContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemRedactedContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemStateEventContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemStickerContent
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import org.junit.Test

class SelectionActionTest {
    @Test
    fun `Forward - a remote text message can be selected`() {
        assertThat(SelectionAction.Forward.canApplyTo(aTimelineItemEvent())).isTrue()
    }

    @Test
    fun `Forward - a local echo cannot be selected`() {
        assertThat(SelectionAction.Forward.canApplyTo(aTimelineItemEvent().copy(eventId = null))).isFalse()
    }

    @Test
    fun `Forward - a failed to send message cannot be selected`() {
        // A message which failed to send is a local echo: it has no event id.
        val item = aTimelineItemEvent(sendState = LocalEventSendState.Failed.Unknown("failed", isRecoverable = false)).copy(eventId = null)
        assertThat(SelectionAction.Forward.canApplyTo(item)).isFalse()
    }

    @Test
    fun `Forward - a state event cannot be selected`() {
        val item = aTimelineItemEvent(content = aTimelineItemStateEventContent())
        assertThat(SelectionAction.Forward.canApplyTo(item)).isFalse()
    }

    @Test
    fun `Forward - a redacted event cannot be selected`() {
        val item = aTimelineItemEvent(content = aTimelineItemRedactedContent())
        assertThat(SelectionAction.Forward.canApplyTo(item)).isFalse()
    }

    @Test
    fun `Forward - a sticker cannot be selected, it cannot be forwarded`() {
        val item = aTimelineItemEvent(content = aTimelineItemStickerContent())
        assertThat(SelectionAction.Forward.canApplyTo(item)).isFalse()
    }

    @Test
    fun `Forward - a static location can be selected, it can be forwarded`() {
        val item = aTimelineItemEvent(content = aTimelineItemLocationContent(mode = aStaticLocationMode()))
        assertThat(SelectionAction.Forward.canApplyTo(item)).isTrue()
    }

    // AGENT-PLATFORM: a post or a draft is never forwarded, one sent in the clear least of all: forwarding would make a forged post a
    // genuine encrypted one (rings-and-clear-posts-1.0.5 § B2). The menu and TalkBack's actions read the same canBeForwarded
    @Test
    fun `Forward - a post or a draft cannot be selected, sent in the clear or not`() {
        for (cameInClear in listOf(false, true)) {
            val post = SpiralPostContent("Poll", "tpl-poll", 1.0, "1", true, "Poll", EventId("\$post"), UserId("@bob:spiral.test"), cameInClear = cameInClear)
            val draft = SpiralDraftContent("Poll", 1, "Poll", cameInClear = cameInClear)
            assertThat(SelectionAction.Forward.canApplyTo(aTimelineItemEvent(content = post))).isFalse()
            assertThat(SelectionAction.Forward.canApplyTo(aTimelineItemEvent(content = draft))).isFalse()
        }
    }
}
