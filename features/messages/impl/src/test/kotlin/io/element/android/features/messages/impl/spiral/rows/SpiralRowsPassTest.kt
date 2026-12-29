/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.rows

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.fixtures.aTimelineItemsFactory
import io.element.android.features.messages.impl.timeline.factories.TimelineItemsFactory
import io.element.android.features.messages.impl.timeline.factories.TimelineItemsFactoryConfig
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.TimelineItemGroupPosition
import io.element.android.features.messages.impl.timeline.model.event.SpiralWelcomeContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemUnknownContent
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.SendTarget
import io.element.android.libraries.matrix.api.timeline.item.TimelineItemDebugInfo
import io.element.android.libraries.matrix.api.timeline.item.event.CallNotifyContent
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.EventReaction
import io.element.android.libraries.matrix.api.timeline.item.event.FailedToParseMessageLikeContent
import io.element.android.libraries.matrix.api.timeline.item.event.InReplyTo
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.api.timeline.item.event.MembershipChange
import io.element.android.libraries.matrix.api.timeline.item.event.OtherMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.OtherState
import io.element.android.libraries.matrix.api.timeline.item.event.ReactionSender
import io.element.android.libraries.matrix.api.timeline.item.event.RedactedContent
import io.element.android.libraries.matrix.api.timeline.item.event.RoomMembershipContent
import io.element.android.libraries.matrix.api.timeline.item.event.StateContent
import io.element.android.libraries.matrix.api.timeline.item.event.TimelineItemDebugInfoProvider
import io.element.android.libraries.matrix.api.timeline.item.event.UnableToDecryptContent
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.aProfileDetails
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import io.element.android.libraries.matrix.ui.messages.reply.InReplyToDetails
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** W3 §§ 2.1, 2.2, 5 and 6.2.1 through the real items factory. */
class SpiralRowsPassTest {
    private val me = A_USER_ID
    private val agent = UserId("@assistant-alice:server.org")
    private val bob = UserId("@bob:server.org")

    @Test
    fun `a DM hides its create event and my join, not the agent's`() = runTest {
        val factory = factory()
        val items = listOf(
            event(0, StateContent("", OtherState.RoomCreate), sender = agent),
            event(1, membership(agent, MembershipChange.JOINED), sender = agent),
            event(2, membership(me, MembershipChange.INVITED), sender = agent),
            event(3, membership(me, MembershipChange.JOINED), sender = me),
            event(4, aMessageContent("Hi"), sender = agent),
        )
        factory.setIsDm(true)
        factory.replaceWith(items)
        assertThat(eventIds(factory)).containsExactly("e1", "e2", "e4")
        // The room stops being a DM: the same rows, passed again, without a build
        factory.setIsDm(false)
        assertThat(eventIds(factory)).containsExactly("e0", "e1", "e2", "e3", "e4")
    }

    // AGENT-PLATFORM: A15 § 11.1, isDm flips; a DM the agent created hides my join
    @Test
    fun `a group that becomes a DM hides my join in the agent's DM, without a build`() = runTest {
        val factory = factory()
        val items = listOf(
            // The agent created the room and invited me: upstream's post-processor hid only the creator's own join
            event(0, StateContent("", OtherState.RoomCreate), sender = agent),
            event(1, membership(agent, MembershipChange.JOINED), sender = agent),
            event(2, membership(me, MembershipChange.JOINED), sender = me),
            event(3, aMessageContent("Hi"), sender = agent),
        )
        factory.replaceWith(items)
        assertThat(eventIds(factory)).containsExactly("e0", "e1", "e2", "e3")
        factory.setIsDm(true)
        assertThat(eventIds(factory)).containsExactly("e1", "e3")
    }

    @Test
    fun `a reply's details carry the reader, so that a quoted notice can be worded (AD66)`() = runTest {
        val factory = factory()
        val inReplyTo = InReplyTo.Ready(AN_EVENT_ID, aMessageContent("quoted"), agent, aProfileDetails())
        factory.replaceWith(listOf(event(0, aMessageContent("reply", inReplyTo = inReplyTo))))
        val row = factory.timelineItems.first().filterIsInstance<TimelineItem.Event>().single()
        assertThat((row.inReplyTo as InReplyToDetails.Ready).spiralOwnUserId).isEqualTo(me)
    }

    @Test
    fun `a room known to be a DM hides its create event in the first build`() = runTest {
        val factory = aTimelineItemsFactory(
            config = TimelineItemsFactoryConfig(computeReadReceipts = false, computeReactions = false, isDm = true),
        )
        factory.replaceWith(listOf(event(0, StateContent("", OtherState.RoomCreate), sender = agent), event(1, aMessageContent("Hi"), sender = agent)))
        assertThat(eventIds(factory)).containsExactly("e1")
    }

    @Test
    fun `a tools row reads its event once per build`() = runTest {
        var reads = 0
        val armed = """{"type":"com.spiral.tools","sender":"${agent.value}","state_key":"${agent.value}",
            |"content":{"by":"${me.value}","tools":[],"changes":[{"action":"armed","tool":"call_recording","actor":"owner"}]}}""".trimMargin()
        val factory = factory()
        factory.replaceWith(
            listOf(event(0, StateContent(agent.value, OtherState.Custom("com.spiral.tools")), sender = agent, json = armed, debugInfo = { reads++ }))
        )
        assertThat(eventIds(factory)).containsExactly("e0")
        assertThat(reads).isEqualTo(1)
    }

    @Test
    fun `a hidden event is built once, not on every update`() = runTest {
        var reads = 0
        val changedNothing = """{"type":"com.spiral.tools","sender":"${agent.value}","state_key":"${agent.value}",
            |"content":{"by":"${me.value}","tools":[],"changes":[]}}""".trimMargin()
        val tools = StateContent(agent.value, OtherState.Custom("com.spiral.tools"))
        val hidden = event(0, tools, sender = agent, json = changedNothing, debugInfo = { reads++ })
        val factory = factory()
        factory.replaceWith(listOf(hidden, event(1, aMessageContent("one"))))
        factory.replaceWith(listOf(hidden, event(1, aMessageContent("one")), event(2, aMessageContent("two"))))
        assertThat(eventIds(factory)).containsExactly("e1", "e2")
        assertThat(reads).isEqualTo(1)
    }

    @Test
    fun `a generating marker goes when its sender's next message comes, not for a card`() = runTest {
        val factory = factory()
        val marker = event(0, aMessageContent(messageType = OtherMessageType("com.spiral.app.generating", "Making a poll", "{}")), sender = agent)
        val card =
            event(
                1,
                aMessageContent(messageType = OtherMessageType("com.spiral.notice", "x", """{"com.spiral.notice":{"kind":"reply_failed"}}""")),
                sender = agent
            )
        factory.replaceWith(listOf(marker, card))
        assertThat(eventIds(factory)).containsExactly("e0", "e1")
        factory.replaceWith(listOf(marker, card, event(2, aMessageContent("Here it is"), sender = agent)))
        assertThat(eventIds(factory)).containsExactly("e1", "e2")
    }

    @Test
    fun `a notice card stands alone and splits its sender's bubbles`() = runTest {
        val factory = factory()
        val card = aMessageContent(messageType = OtherMessageType("com.spiral.notice", "x", """{"com.spiral.notice":{"kind":"reply_failed"}}"""))
        factory.replaceWith(
            listOf(
                event(0, aMessageContent("a"), sender = agent),
                event(1, aMessageContent("b"), sender = agent),
                event(2, card, sender = agent),
                event(3, aMessageContent("c"), sender = agent),
            )
        )
        assertThat(positions(factory)).containsExactly(
            TimelineItemGroupPosition.First,
            TimelineItemGroupPosition.Last,
            TimelineItemGroupPosition.None,
            TimelineItemGroupPosition.None,
        ).inOrder()
    }

    @Test
    fun `reactions on the earlier bubble end its group`() = runTest {
        val factory = factory(computeReactions = true)
        val reacted = anEventTimelineItem(
            sender = bob,
            content = aMessageContent("a"),
            reactions = persistentListOf(EventReaction("👍", persistentListOf(ReactionSender(me, 0)))),
        )
        factory.replaceWith(
            listOf(
                MatrixTimelineItem.Event(UniqueId("e0"), reacted),
                event(1, aMessageContent("b"), sender = bob),
                event(2, aMessageContent("c"), sender = bob),
            )
        )
        assertThat(positions(factory)).containsExactly(
            TimelineItemGroupPosition.None,
            TimelineItemGroupPosition.First,
            TimelineItemGroupPosition.Last,
        ).inOrder()
    }

    @Test
    fun `the pinned list has every row alone`() = runTest {
        val factory = factory(kind = TimelineRowsKind.Pinned)
        factory.replaceWith((0..2).map { event(it, aMessageContent("m$it"), sender = bob) })
        assertThat(positions(factory)).containsExactly(
            TimelineItemGroupPosition.None,
            TimelineItemGroupPosition.None,
            TimelineItemGroupPosition.None,
        )
    }

    @Test
    fun `my failed reaction is what is pending, after the message, its edit and its removal`() = runTest {
        val factory = factory(computeReactions = true)
        val failed = LocalEventSendState.Failed.Unknown("refused", isRecoverable = false)
        val event = anEventTimelineItem(
            sender = bob,
            content = aMessageContent("a"),
            reactions = persistentListOf(
                EventReaction("❤️", persistentListOf(ReactionSender(bob, 0))),
                EventReaction("👍", persistentListOf(ReactionSender(me, 0, sendState = failed))),
            ),
        )
        factory.replaceWith(listOf(MatrixTimelineItem.Event(UniqueId("e0"), event)))
        val row = factory.timelineItems.first().filterIsInstance<TimelineItem.Event>().single()
        assertThat(row.failedToSend).isTrue()
        assertThat(row.pendingSend()).isEqualTo(SendTarget.Reaction("👍") to failed)
        val withFailedEdit = row.copy(editSendState = LocalEventSendState.Failed.Unknown("edit", isRecoverable = false))
        assertThat(withFailedEdit.pendingSend()?.first).isEqualTo(SendTarget.Edit)
    }

    @Test
    fun `a reaction of mine on its way is not a failure`() = runTest {
        val factory = factory(computeReactions = true)
        val event = anEventTimelineItem(
            sender = bob,
            content = aMessageContent("a"),
            reactions = persistentListOf(
                EventReaction("👍", persistentListOf(ReactionSender(me, 0, sendState = LocalEventSendState.Sending.Event))),
            ),
        )
        factory.replaceWith(listOf(MatrixTimelineItem.Event(UniqueId("e0"), event)))
        val row = factory.timelineItems.first().filterIsInstance<TimelineItem.Event>().single()
        assertThat(row.failedToSend).isFalse()
        assertThat(row.pendingSend()).isNull()
    }

    @Test
    fun `the assistant's welcome awaits its owner until they write, in the live timeline only`() = runTest {
        val factory = factory()
        val before = listOf(
            event(0, welcome, sender = agent),
            event(1, aMessageContent("Hi"), sender = agent),
        )
        factory.replaceWith(before)
        assertThat(welcomeContent(factory).awaitsOwner).isTrue()
        // A message of the person's is writing
        factory.replaceWith(before + event(2, aMessageContent("Sum up a chat for me"), sender = me, isOwn = true))
        assertThat(welcomeContent(factory).awaitsOwner).isFalse()
    }

    @Test
    fun `a state row, a call and a notice are not the owner writing`() = runTest {
        val factory = factory()
        val call = CallNotifyContent(CallIntent.AUDIO, emptyList(), emptyList(), isJoined = false, callStartTsMillis = null, notificationType = "ring")
        val notice = aMessageContent(messageType = OtherMessageType("com.spiral.notice", "x", """{"com.spiral.notice":{"kind":"reply_failed"}}"""))
        factory.replaceWith(
            listOf(
                event(0, welcome, sender = agent),
                event(1, StateContent("", OtherState.RoomName("Team")), sender = me, isOwn = true),
                event(2, call, sender = me, isOwn = true),
                event(3, notice, sender = agent),
            )
        )
        assertThat(welcomeContent(factory).awaitsOwner).isTrue()
    }

    @Test
    fun `my removed or undecryptable message isn't writing, as iOS counts message items only`() = runTest {
        val factory = factory()
        factory.replaceWith(
            listOf(
                event(0, welcome, sender = agent),
                event(1, RedactedContent(threadInfo = null), sender = me, isOwn = true),
                event(2, UnableToDecryptContent(UnableToDecryptContent.Data.Unknown, threadInfo = null), sender = me, isOwn = true),
                // One that didn't parse is drawn as a bubble, but nothing the person wrote shows in it
                event(3, FailedToParseMessageLikeContent("m.room.message", "missing field `body`"), sender = me, isOwn = true),
            )
        )
        assertThat(factory.timelineItems.first().any { it is TimelineItem.Event && it.content is TimelineItemUnknownContent && it.isMine }).isTrue()
        assertThat(welcomeContent(factory).awaitsOwner).isTrue()
    }

    @Test
    fun `a detached timeline and the pinned list never await the owner`() = runTest {
        val detached = factory()
        detached.replaceWith(listOf(event(0, welcome, sender = agent)), isLive = false)
        assertThat(welcomeContent(detached).awaitsOwner).isFalse()
        val pinned = factory(kind = TimelineRowsKind.Pinned)
        pinned.replaceWith(listOf(event(0, welcome, sender = agent)))
        assertThat(welcomeContent(pinned).awaitsOwner).isFalse()
    }

    @Test
    fun `another agent's welcome, or one not personal, isn't stamped`() = runTest {
        val factory = factory()
        val notPersonal = aMessageContent(
            messageType = OtherMessageType(
                "com.spiral.notice",
                "x",
                """{"com.spiral.notice":{"kind":"welcome","owner_display_name":"Anna","agent_display_name":"Bob"}}""",
            ),
        )
        factory.replaceWith(listOf(event(0, notPersonal, sender = agent)))
        assertThat(welcomeContent(factory).awaitsOwner).isFalse()
    }

    @Test
    fun `the welcome keeps its row while what it awaits stays the same`() = runTest {
        val factory = factory()
        val item = event(0, welcome, sender = agent)
        factory.replaceWith(listOf(item))
        val first = factory.timelineItems.first().filterIsInstance<TimelineItem.Event>().single()
        factory.replaceWith(listOf(item, event(1, aMessageContent("Hi"), sender = agent)))
        val again = factory.timelineItems.first().filterIsInstance<TimelineItem.Event>().first { it.content is SpiralWelcomeContent }
        assertThat(again).isSameInstanceAs(first)
    }

    private val welcome = aMessageContent(
        messageType = OtherMessageType(
            "com.spiral.notice",
            "x",
            """{"com.spiral.notice":{"kind":"welcome","owner_display_name":"Anna","agent_display_name":"Bob","behavior":"personal_assistant"}}""",
        ),
    )

    private suspend fun welcomeContent(factory: TimelineItemsFactory): SpiralWelcomeContent =
        factory.timelineItems.first().filterIsInstance<TimelineItem.Event>().map { it.content }.filterIsInstance<SpiralWelcomeContent>().single()

    private fun TestScope.factory(computeReactions: Boolean = false, kind: TimelineRowsKind = TimelineRowsKind.Messages) = aTimelineItemsFactory(
        config = TimelineItemsFactoryConfig(computeReadReceipts = false, computeReactions = computeReactions, rowsKind = kind),
    )

    private fun event(
        index: Int,
        content: EventContent,
        sender: UserId = bob,
        isOwn: Boolean = false,
        json: String? = null,
        debugInfo: (() -> Unit)? = null,
    ) = MatrixTimelineItem.Event(
        uniqueId = UniqueId("e$index"),
        event = anEventTimelineItem(
            sender = sender,
            isOwn = isOwn,
            timestamp = index * 1000L,
            content = content,
            debugInfoProvider = TimelineItemDebugInfoProvider {
                debugInfo?.invoke()
                TimelineItemDebugInfo(model = "", originalJson = json, latestEditedJson = null)
            },
        ),
    )

    private fun membership(userId: UserId, change: MembershipChange) = RoomMembershipContent(userId, null, change, null)

    /** Oldest first. */
    private suspend fun eventIds(factory: TimelineItemsFactory): List<String> = factory.timelineItems.first().flatMap { row ->
        when (row) {
            is TimelineItem.Event -> listOf(row.id.value)
            is TimelineItem.GroupedEvents -> row.events.map { it.id.value }.reversed()
            is TimelineItem.Virtual -> emptyList()
        }
    }.reversed()

    /** Oldest first. */
    private suspend fun positions(factory: TimelineItemsFactory) =
        factory.timelineItems.first().filterIsInstance<TimelineItem.Event>().map { it.groupPosition }.reversed()
}
