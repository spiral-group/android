/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemTextContent
import io.element.android.libraries.matrix.api.core.UserId
import org.junit.Test

/** How a post or a draft sits in its bubble (iOS `bubbleInsets`, `contentCornerRadius`). */
class SpiralPostFitTest {
    private val post = SpiralPostContent(
        title = "Poll",
        appId = "tpl-poll",
        displayAspect = 4.0 / 3,
        runtime = "1",
        isRuntimeSupported = true,
        plainBody = "Poll",
        eventId = null,
        senderId = UserId("@alice:server.org"),
    )
    private val draft = SpiralDraftContent(title = "Poll", version = 2, plainBody = "Poll")

    @Test
    fun `a post or a draft fills its bubble, under a quote it keeps the quote's inset`() {
        for (content in listOf(post, draft)) {
            assertThat(spiralPostFit(content, hasQuote = false)).isEqualTo(SpiralPostFit.FillsBubble)
            assertThat(spiralPostFit(content, hasQuote = true)).isEqualTo(SpiralPostFit.UnderQuote)
        }
    }

    @Test
    fun `anything else isn't a post's fit`() {
        assertThat(spiralPostFit(aTimelineItemTextContent(), hasQuote = false)).isEqualTo(SpiralPostFit.Alone)
        assertThat(spiralPostFit(aTimelineItemTextContent(), hasQuote = true)).isEqualTo(SpiralPostFit.Alone)
    }
}
