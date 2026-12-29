/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.spiralpost.api.SpiralPostCode
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import org.junit.Test

/** Which posts a row may run (W9 § 4.1): a local echo has no event yet and is nobody's business; a post must name its code. */
class SpiralPostLiveRefTest {
    private val source = MediaSource("mxc://server.org/post")
    private val post = SpiralPostContent(
        title = "Lunch",
        appId = "tpl-poll",
        displayAspect = 1.0 / 1,
        runtime = "1.3",
        isRuntimeSupported = true,
        plainBody = "",
        eventId = EventId("\$post"),
        senderId = UserId("@alice:server.org"),
        artifactSha256 = "a".repeat(64),
        artifactSource = source,
    )

    @Test
    fun `a post with its event and code runs`() {
        assertThat(post.liveRef())
            .isEqualTo(SpiralPostRef(EventId("\$post"), "a".repeat(64), SpiralPostCode.Remote(source), "1.3", UserId("@alice:server.org"), "Lunch"))
    }

    @Test
    fun `a local echo is not registered`() {
        assertThat(post.copy(eventId = null).liveRef()).isNull()
    }

    @Test
    fun `a post that names no code only shows its card`() {
        assertThat(post.copy(artifactSource = null).liveRef()).isNull()
        assertThat(post.copy(artifactSha256 = "").liveRef()).isNull()
    }

    @Test
    fun `a post that came in the clear hands its fact to the timeline, which asks Rust whether it still opens`() {
        assertThat(post.copy(cameInClear = true).liveRef()?.cameInClear).isTrue()
        assertThat(post.liveRef()?.cameInClear).isFalse()
    }
}
