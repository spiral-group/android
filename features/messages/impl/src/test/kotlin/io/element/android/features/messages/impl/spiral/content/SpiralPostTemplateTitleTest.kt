/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.content

import android.content.Context
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.spiral.ui.spiralPostRowLabel
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.designsystem.preview.USER_NAME_SENDER
import io.element.android.libraries.eventformatter.api.SpiralTemplateTitles
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.item.event.InteractivePostMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.withConfigurationAndContext
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * I7 row 11, § 2.5: a post sent from the catalogue (`tpl-<id>`) is titled in the reader's language on its card, its row's label, its message
 * line and the message sheet alike, as iOS's timeline item; any other post keeps the title it was sent with.
 */
@Config(qualifiers = "en")
class SpiralPostTemplateTitleTest : RobolectricTest() {
    // P4's answer for a template the kept titles name; none for anything else
    private val titles = SpiralTemplateTitles { appId -> "Опитування".takeIf { appId == "tpl-poll" } }
    private val factory = SpiralContentFactory(
        SessionId("@me:spiral.test"),
        FakeRoomToolsRules(),
        FakeSpiralPostArtifacts(displayAspectResult = { 1.0 }, isRuntimeSupportedResult = { true }),
        titles,
    )

    @Test
    fun `a catalogue post's card, line and sheet carry its template's title in the reader's language`() {
        assertThat(post("tpl-poll").title).isEqualTo("Опитування")
        assertThat(SpiralWords(resources).plainText(post("tpl-poll"))).isEqualTo("Опитування")
    }

    @Test
    fun `any other post keeps the title it was sent with`() {
        assertThat(post("tpl-gone").title).isEqualTo("Poll")
        assertThat(post("app-own").title).isEqualTo("Poll")
    }

    @Test
    fun `a catalogue post's row says its template's title in the reader's language`() = runTest {
        val event = aTimelineItemEvent(content = post("tpl-poll"))
        moleculeFlow(RecompositionMode.Immediate) {
            withConfigurationAndContext { spiralPostRowLabel(event, event.content as SpiralPostContent) }
        }.test {
            assertThat(awaitItem()).isEqualTo("$USER_NAME_SENDER, Interactive, Опитування, 12:34")
        }
    }

    private val resources get() = (RuntimeEnvironment.getApplication() as Context).resources

    private fun post(appId: String): SpiralPostContent {
        val type = InteractivePostMessageType("Where to?", appId, "1", "Poll", "1:1", "matrix", "abc", MediaSource("mxc://server/a"))
        val message = MessageContent(body = "Where to?", inReplyTo = null, isEdited = false, threadInfo = null, type = type)
        val row = factory.create(message, null, UserId("@bob:spiral.test"), "Bob", 0, rawJson = null) as SpiralContentFactory.Result.Row
        return row.content as SpiralPostContent
    }
}
