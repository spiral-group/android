/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.spiral.notice.SpiralNoticeEvent
import io.element.android.features.messages.impl.spiral.notice.SpiralNoticeState
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.event.SpiralNoticeContent
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.ui.messages.ProvideRoomMemberProfiles
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiral.timeline.SpiralNotice
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test
import java.time.ZoneOffset

/** W3 § 10.1: the consent card's way by the reader's answer, and the relayed note's room line. */
class SpiralNoticeCardTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val events = mutableListOf<SpiralNoticeEvent>()
    private val consent = SpiralNoticeContent(SpiralNotice.AiConsentNeeded("Nova"), plainBody = null)

    private fun relayed(roomId: String) = SpiralNoticeContent(SpiralNotice.RelayedToOwner("Friday?", "@olena:spiral.md", roomId), plainBody = null)

    private fun state(readerAi: SpiralNoticeState.ReaderAi, roomName: String? = null, personName: String? = null, isPlaceholderAllowed: Boolean = false) =
        SpiralNoticeState(
            readerAi = readerAi,
            relayedRoomName = roomName,
            relayedPersonName = personName,
            isPlaceholderAllowed = isPlaceholderAllowed,
            eventSink = { events += it },
        )

    @Composable
    private fun Card(content: SpiralNoticeContent, state: SpiralNoticeState) = SpiralNoticeCard(
        event = aTimelineItemEvent(senderId = UserId("@assistant-anna:spiral.md"), senderDisplayName = "Nova"),
        content = content,
        state = state,
        ownUserId = UserId("@anna:spiral.md"),
        onOpenProfile = {},
        zone = ZoneOffset.UTC,
    )

    private fun show(content: SpiralNoticeContent, state: SpiralNoticeState) = rule.setContent { Card(content, state) }

    private val notAllowedBody get() = rule.activity.getString(SpiralStrings.notice_ai_consent_needed_body, "Nova")

    private val openSettings get() = rule.activity.getString(SpiralStrings.notice_ai_consent_needed_action)

    /** What a screen reader has of the card: the merged tree. */
    private fun SemanticsNodeInteractionsProvider.texts(): List<String> =
        onAllNodes(hasText("", substring = true)).fetchSemanticsNodes()
            .flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    @Test
    fun `not allowed, the action shows and the card is a button labelled with it`() = with(rule) {
        show(consent, state(SpiralNoticeState.ReaderAi.NotAllowed))
        assertThat(texts()).contains(openSettings)
        val card = onNode(hasClickAction()).fetchSemanticsNode()
        assertThat(card.config.getOrNull(SemanticsActions.OnClick)?.label).isEqualTo(openSettings)
        onNode(hasClickAction()).performClick()
        assertThat(events).containsExactly(SpiralNoticeEvent.OpenAiSettings)
        Unit
    }

    @Test
    fun `allowed, the allowed body, no action line and no tap`() = with(rule) {
        show(consent, state(SpiralNoticeState.ReaderAi.Allowed))
        assertThat(texts()).contains(activity.getString(SpiralStrings.notice_ai_consent_needed_allowed_body, "Nova"))
        assertThat(texts()).doesNotContain(openSettings)
        onNode(hasClickAction()).assertDoesNotExist()
        Unit
    }

    @Test
    fun `the title agrees with the body - AI is on once allowed, replies need AI otherwise and before the answer`() = with(rule) {
        var readerAi by mutableStateOf(SpiralNoticeState.ReaderAi.Allowed)
        setContent { Card(consent, state(readerAi)) }
        val allowedTitle = activity.getString(SpiralStrings.notice_ai_consent_needed_allowed_title)
        val neededTitle = activity.getString(SpiralStrings.notice_ai_consent_needed_title)
        assertThat(allowedTitle).isNotEqualTo(neededTitle)
        assertThat(texts()).contains(allowedTitle)
        assertThat(texts()).doesNotContain(neededTitle)
        for (other in listOf(SpiralNoticeState.ReaderAi.NotAllowed, SpiralNoticeState.ReaderAi.Unknown)) {
            readerAi = other
            waitForIdle()
            assertThat(texts()).contains(neededTitle)
            assertThat(texts()).doesNotContain(allowedTitle)
        }
    }

    @Test
    fun `not known yet, no tap, and nothing of either body is said`() = with(rule) {
        show(consent, state(SpiralNoticeState.ReaderAi.Unknown))
        onNode(hasClickAction()).assertDoesNotExist()
        assertThat(texts()).doesNotContain(openSettings)
        assertThat(texts().filter { notAllowedBody in it }).isEmpty()
        assertThat(texts()).doesNotContain(activity.getString(SpiralStrings.notice_ai_consent_needed_allowed_body, "Nova"))
        Unit
    }

    @Test
    fun `the placeholder has the height of the body the device expects, and says nothing`() = with(rule) {
        setContent {
            // Scrolling, so no card is squeezed by the screen's height
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for ((tag, state) in listOf(
                    "placeholder allowed" to state(SpiralNoticeState.ReaderAi.Unknown, isPlaceholderAllowed = true),
                    "allowed" to state(SpiralNoticeState.ReaderAi.Allowed),
                    "placeholder not allowed" to state(SpiralNoticeState.ReaderAi.Unknown),
                    "not allowed" to state(SpiralNoticeState.ReaderAi.NotAllowed),
                )) {
                    Box(Modifier.testTag(tag)) { Card(consent, state) }
                }
            }
        }
        val heights = listOf("placeholder allowed", "allowed", "placeholder not allowed", "not allowed")
            .associateWith { onNodeWithTag(it).getUnclippedBoundsInRoot().let { bounds -> (bounds.bottom - bounds.top).value } }
        assertThat(heights["placeholder allowed"]).isEqualTo(heights["allowed"])
        assertThat(heights["placeholder not allowed"]).isEqualTo(heights["not allowed"])
        assertThat(heights.getValue("placeholder allowed")).isLessThan(heights.getValue("placeholder not allowed"))
        val said = texts()
        assertThat(said.count { it == activity.getString(SpiralStrings.notice_ai_consent_needed_allowed_body, "Nova") }).isEqualTo(1)
        assertThat(said.count { it == openSettings }).isEqualTo(1)
        Unit
    }

    @Test
    fun `a long room name is cut at two lines`() = with(rule) {
        val name = "Team ".repeat(60).trim()
        setContent { Box(Modifier.width(240.dp)) { Card(relayed("!team:spiral.md"), state(SpiralNoticeState.ReaderAi.Unknown, roomName = name)) } }
        val node = onNode(hasText(name, substring = true), useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        // Robolectric doesn't measure glyphs, so the line's own bounds are what is pinned
        val input = layouts.single().layoutInput
        assertThat(input.maxLines).isEqualTo(2)
        assertThat(input.overflow).isEqualTo(TextOverflow.Ellipsis)
        Unit
    }

    @Test
    fun `a double tap on the way opens Settings once`() = with(rule) {
        show(consent, state(SpiralNoticeState.ReaderAi.NotAllowed))
        onNode(hasClickAction()).performClick()
        onNode(hasClickAction()).performClick()
        assertThat(events).containsExactly(SpiralNoticeEvent.OpenAiSettings)
        Unit
    }

    @Test
    fun `a relayed note says whom it is from by name, and by address only while no name is known`() = with(rule) {
        var name by mutableStateOf<String?>(null)
        setContent { Card(relayed("!team:spiral.md"), state(SpiralNoticeState.ReaderAi.Unknown, personName = name)) }
        assertThat(texts()).contains(activity.getString(SpiralStrings.notice_relayed_to_owner_title, "@olena:spiral.md"))
        name = "Olena Koval"
        waitForIdle()
        assertThat(texts()).contains(activity.getString(SpiralStrings.notice_relayed_to_owner_title, "Olena Koval"))
        assertThat(texts().filter { "@olena" in it }).isEmpty()
    }

    @Test
    fun `a relayed note has the name it came with until the one on the profile is read`() = with(rule) {
        val note = SpiralNotice.RelayedToOwner("Friday?", "@olena:spiral.md", "!team:spiral.md", fromDisplayName = "Olena")
        var name by mutableStateOf<String?>(null)
        setContent { Card(SpiralNoticeContent(note, plainBody = null), state(SpiralNoticeState.ReaderAi.Unknown, personName = name)) }
        assertThat(texts()).contains(activity.getString(SpiralStrings.notice_relayed_to_owner_title, "Olena"))
        name = "Olena Koval"
        waitForIdle()
        assertThat(texts()).contains(activity.getString(SpiralStrings.notice_relayed_to_owner_title, "Olena Koval"))
        Unit
    }

    @Test
    fun `a member's name in this room goes before the one on their profile, a blank one doesn't`() = with(rule) {
        var members by mutableStateOf(persistentListOf(aRoomMember(UserId("@olena:spiral.md"), displayName = "Olena from here")))
        setContent {
            ProvideRoomMemberProfiles(members) { Card(relayed("!team:spiral.md"), state(SpiralNoticeState.ReaderAi.Unknown, personName = "Olena Koval")) }
        }
        assertThat(texts()).contains(activity.getString(SpiralStrings.notice_relayed_to_owner_title, "Olena from here"))
        members = persistentListOf(aRoomMember(UserId("@olena:spiral.md"), displayName = " "))
        waitForIdle()
        assertThat(texts()).contains(activity.getString(SpiralStrings.notice_relayed_to_owner_title, "Olena Koval"))
        Unit
    }

    @Test
    fun `a relayed note names the room, isolated, and never shows its id`() = with(rule) {
        show(relayed("!team:spiral.md"), state(SpiralNoticeState.ReaderAi.Unknown, roomName = "Team"))
        val line = activity.getString(SpiralStrings.notice_relayed_to_owner_room, "⁨Team⁩")
        assertThat(texts()).contains(line)
        assertThat(texts().filter { "!" in it }).isEmpty()
        Unit
    }

    @Test
    fun `a relayed note from a room not known says so and never shows its id`() = with(rule) {
        show(relayed("!team:spiral.md"), state(SpiralNoticeState.ReaderAi.Unknown))
        assertThat(texts()).contains(activity.getString(SpiralStrings.notice_relayed_to_owner_room_unknown))
        assertThat(texts().filter { "!" in it }).isEmpty()
        Unit
    }
}
