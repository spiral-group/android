/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemTextContent
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import org.junit.Test

/** Which rows a screen reader enters as a post's container (TalkBack inside a live post): every post's, never while selecting. */
class SpiralPostRowSemanticsTest {
    private val post = aTimelineItemEvent(
        content = SpiralPostContent(
            title = "Poll",
            appId = "tpl-poll",
            displayAspect = 1.0,
            runtime = "1",
            isRuntimeSupported = true,
            plainBody = "Poll",
            eventId = EventId("\$post"),
            senderId = UserId("@olena:server.org"),
            artifactSha256 = "0".repeat(64),
        ),
    )

    @Test
    fun `a post's row is a container, and the selection's merged toggle while selecting`() {
        assertThat(post.isSpiralPostContainer(isSelectionToggle = false)).isTrue()
        assertThat(post.isSpiralPostContainer(isSelectionToggle = true)).isFalse()
    }

    @Test
    fun `any other row stays merged`() {
        assertThat(aTimelineItemEvent(content = aTimelineItemTextContent()).isSpiralPostContainer(isSelectionToggle = false)).isFalse()
    }
}
