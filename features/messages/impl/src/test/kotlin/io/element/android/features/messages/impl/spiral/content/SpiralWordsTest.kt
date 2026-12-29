/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.content

import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.model.event.SpiralNoticeContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralToolRowContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralWelcomeContent
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolsRow
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiral.timeline.SpiralNotice
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import io.element.android.libraries.agents.api.tools.ToolsRowLine as Line

/** W3 §§ 10.2 and 11: a Spiral row in one line, for the room list, a quote and the message sheet. */
class SpiralWordsTest : RobolectricTest() {
    private val words = SpiralWords(InstrumentationRegistry.getInstrumentation().targetContext.resources)

    @Test
    fun `a notice is its title, but the referral's sentence and the relayed note`() {
        assertThat(words.plainText(SpiralNoticeContent(SpiralNotice.ReplyFailed, null))).isEqualTo("Couldn't answer")
        assertThat(words.plainText(SpiralNoticeContent(SpiralNotice.ActionDoneReplyFailed, null))).isEqualTo("Done, no reply")
        assertThat(words.plainText(SpiralNoticeContent(SpiralNotice.PhoneNumberMoved, null))).isEqualTo("Your phone number moved")
        assertThat(words.plainText(SpiralNoticeContent(SpiralNotice.ReferralJoined("@olena:spiral.md", null), null)))
            .isEqualTo("@olena:spiral.md joined Spiral through your invitation.")
        assertThat(words.plainText(SpiralNoticeContent(SpiralNotice.RelayedToOwner("Friday?", "@olena:spiral.md", "!r:spiral.md"), null)))
            .isEqualTo("Friday?")
    }

    @Test
    fun `the welcome greets the owner by first name`() {
        val welcome = SpiralWelcomeContent("Anna", isPersonalAssistant = true, senderId = UserId("@assistant-anna:spiral.md"), plainBody = null)
        assertThat(words.plainText(welcome)).isEqualTo("Hi, Anna! 👋")
    }

    @Test
    fun `a tools row says who did what, and the reader as you`() {
        val row = ToolsRow(
            lines = listOf(
                Line.TurnedOn(isByYou = true, tool = ToolLabel(RoomToolKind.CallRecording)),
                Line.TurnedOff(isByYou = false, tool = ToolLabel(RoomToolKind.Translate, language = "uk")),
            ),
            isByYou = false,
        )
        assertThat(words.plainText(SpiralToolRowContent(row, agentName = "Bob", isState = true)))
            .isEqualTo("You turned on Record calls\nBob turned off Translate → Ukrainian")
    }
}
