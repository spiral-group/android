/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.actions

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.UserEventPermissions
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.AddCaption
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.CopyCaption
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.CopyLink
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.CopyText
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.Edit
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.EditCaption
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.EditPoll
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.EndPoll
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.Forward
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.Pin
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.Redact
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.RemoveCaption
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.Reply
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.ReplyInThread
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.ReportContent
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.SeenBy
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.SpiralChangePost
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.SpiralCode
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.Unpin
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.ViewInTimeline
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction.ViewSource
import io.element.android.features.messages.impl.fixtures.aMessageEvent
import io.element.android.features.messages.impl.timeline.model.SpiralFailedReaction
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralNoticeContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEncryptedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRedactedContent
import io.element.android.features.messages.impl.timeline.model.event.aLiveLocationMode
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemImageContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemLocationContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemPollContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemStateEventContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemStickerContent
import io.element.android.features.spiralpost.test.aSpiralDraft
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.api.timeline.item.event.UnableToDecryptContent
import io.element.android.libraries.matrix.test.A_THREAD_ID
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.spiral.timeline.SpiralNotice
import org.junit.Test

/** W3 § 15.1, row by row. */
class SpiralActionRulesTest {
    private val everything = UserEventPermissions(
        canRedactOwn = true,
        canRedactOther = true,
        canSendMessage = true,
        canSendReaction = true,
        canPinUnpin = true,
    )
    private val member = UserEventPermissions.DEFAULT
    private val readOnly = UserEventPermissions(
        canRedactOwn = false,
        canRedactOther = false,
        canSendMessage = false,
        canSendReaction = false,
        canPinUnpin = false,
    )
    private val live = flags()

    private fun flags(
        mode: Timeline.Mode = Timeline.Mode.Live,
        isDeveloperModeEnabled: Boolean = false,
        isEventPinned: Boolean = false,
    ) = SpiralActionRules.Flags(
        timelineMode = mode,
        isThreadsEnabled = true,
        isDeveloperModeEnabled = isDeveloperModeEnabled,
        isEventPinned = isEventPinned,
        postOpens = true,
    )

    private fun actions(
        item: TimelineItem.Event,
        permissions: UserEventPermissions = member,
        flags: SpiralActionRules.Flags = live,
        hasReaders: Boolean = false,
    ) = SpiralActionRules.actions(item, permissions, flags, hasReaders)

    private fun failed(content: TimelineItemEventContent? = null) = if (content == null) {
        aMessageEvent(eventId = null, sendState = LocalEventSendState.Failed.Unknown("error", isRecoverable = false), canBeRepliedTo = false)
    } else {
        aMessageEvent(eventId = null, sendState = LocalEventSendState.Failed.Unknown("error", isRecoverable = false), canBeRepliedTo = false, content = content)
    }

    @Test
    fun `someone else's message, as a member`() {
        assertThat(actions(aMessageEvent(isMine = false, isEditable = false), hasReaders = true)).containsExactly(
            Reply,
            ReplyInThread,
            Forward,
            CopyLink,
            CopyText,
            SeenBy,
            ReportContent,
        ).inOrder()
    }

    @Test
    fun `someone else's message, as a moderator who can pin and remove`() {
        assertThat(actions(aMessageEvent(isMine = false, isEditable = false), permissions = everything)).containsExactly(
            Reply,
            ReplyInThread,
            Forward,
            CopyLink,
            Pin,
            CopyText,
            ReportContent,
            Redact,
        ).inOrder()
    }

    @Test
    fun `my own message has no Report, and Edit and Remove`() {
        assertThat(actions(aMessageEvent(isMine = true))).containsExactly(
            Reply,
            ReplyInThread,
            Forward,
            Edit,
            CopyLink,
            CopyText,
            Redact,
        ).inOrder()
    }

    @Test
    fun `nothing the person has no permission for is offered`() {
        val mine = actions(aMessageEvent(isMine = true), permissions = readOnly)
        val theirs = actions(aMessageEvent(isMine = false, isEditable = false), permissions = readOnly)
        listOf(mine, theirs).forEach {
            assertThat(it).containsNoneOf(Reply, ReplyInThread, Edit, Redact, Pin, Unpin, EndPoll, EditCaption, AddCaption, RemoveCaption)
        }
        assertThat(SpiralActionRules.canReact(aMessageEvent(isMine = false, isEditable = false), readOnly, live)).isFalse()
    }

    @Test
    fun `in a thread, Reply answers in it`() {
        val actions = actions(aMessageEvent(isMine = false, isEditable = false), flags = flags(mode = Timeline.Mode.Thread(A_THREAD_ID)))
        assertThat(actions).contains(Reply)
        assertThat(actions).doesNotContain(ReplyInThread)
    }

    @Test
    fun `a picture's caption is added, or edited, removed and copied`() {
        val noCaption = actions(aMessageEvent(content = aTimelineItemImageContent(caption = null)))
        assertThat(noCaption).contains(AddCaption)
        assertThat(noCaption).containsNoneOf(EditCaption, RemoveCaption, CopyCaption, Edit)
        val withCaption = actions(aMessageEvent(content = aTimelineItemImageContent(caption = "Lake")))
        assertThat(withCaption).containsAtLeast(EditCaption, CopyCaption, RemoveCaption).inOrder()
    }

    @Test
    fun `a running poll of mine can be ended and edited, an ended one not`() {
        val running = actions(aMessageEvent(content = aTimelineItemPollContent(isMine = true, isEditable = true)))
        assertThat(running).containsAtLeast(EndPoll, EditPoll).inOrder()
        val ended = actions(aMessageEvent(isEditable = false, content = aTimelineItemPollContent(isMine = true, isEnded = true)))
        assertThat(ended).containsNoneOf(EndPoll, EditPoll)
    }

    @Test
    fun `a live location and a sticker are not forwarded`() {
        assertThat(actions(aMessageEvent(content = aTimelineItemLocationContent(mode = aLiveLocationMode(isActive = true))))).doesNotContain(Forward)
        assertThat(actions(aMessageEvent(content = aTimelineItemStickerContent()))).doesNotContain(Forward)
    }

    @Test
    fun `a message that failed to send offers only copy, edit, remove and view source, and no reactions`() {
        val item = failed()
        assertThat(actions(item, permissions = everything, flags = flags(isDeveloperModeEnabled = true), hasReaders = true))
            .containsExactly(Edit, CopyText, ViewSource, Redact)
            .inOrder()
        assertThat(SpiralActionRules.canReact(item, everything, live)).isFalse()
    }

    @Test
    fun `my message that never reached the server can be removed without the power to redact`() {
        assertThat(actions(failed(), permissions = readOnly)).contains(Redact)
        assertThat(actions(aMessageEvent(isMine = true), permissions = readOnly)).doesNotContain(Redact)
    }

    @Test
    fun `a failed poll still offers edit poll`() {
        val item = failed(aTimelineItemPollContent(isMine = true, isEditable = true))
        assertThat(actions(item, permissions = everything)).containsExactly(EditPoll, Redact).inOrder()
    }

    @Test
    fun `a sent message whose reaction failed is narrowed the same way`() {
        val item = aMessageEvent(
            isMine = false,
            isEditable = false
        ).copy(failedReaction = SpiralFailedReaction("👍️", LocalEventSendState.Failed.Unknown("error", isRecoverable = false)))
        assertThat(actions(item, hasReaders = true)).containsExactly(CopyText)
        assertThat(SpiralActionRules.canReact(item, everything, live)).isFalse()
    }

    @Test
    fun `an undecryptable message offers copy link, seen by and view source`() {
        val item = aMessageEvent(isMine = false, content = TimelineItemEncryptedContent(UnableToDecryptContent.Data.Unknown))
        assertThat(actions(item, permissions = everything, flags = flags(isDeveloperModeEnabled = true), hasReaders = true))
            .containsExactly(CopyLink, SeenBy, ViewSource)
            .inOrder()
    }

    @Test
    fun `a removed message offers view source, seen by and unpin`() {
        val item = aMessageEvent(isMine = false, isEditable = false, content = TimelineItemRedactedContent)
        val flags = flags(isDeveloperModeEnabled = true, isEventPinned = true)
        assertThat(actions(item, permissions = everything, flags = flags, hasReaders = true)).containsExactly(Unpin, SeenBy, ViewSource).inOrder()
        assertThat(actions(item, permissions = everything)).isEmpty()
    }

    @Test
    fun `the pinned list offers view in timeline, forward and unpin, and no reactions`() {
        val pinnedList = flags(mode = Timeline.Mode.PinnedEvents, isDeveloperModeEnabled = true, isEventPinned = true)
        val item = aMessageEvent(isMine = true)
        assertThat(actions(item, permissions = everything, flags = pinnedList, hasReaders = true))
            .containsExactly(ViewInTimeline, Forward, Unpin)
            .inOrder()
        assertThat(actions(item, permissions = member, flags = pinnedList)).containsExactly(ViewInTimeline, Forward).inOrder()
        assertThat(SpiralActionRules.canReact(item, everything, pinnedList)).isFalse()
    }

    @Test
    fun `my own poll that hasn't gone yet can't be ended without the power to remove`() {
        val unsent = failed(aTimelineItemPollContent(isMine = true, isEditable = true))
        val running = aMessageEvent(
            eventId = null,
            sendState = LocalEventSendState.Sending.Event,
            canBeRepliedTo = false,
            content = aTimelineItemPollContent(isMine = true),
        )
        listOf(unsent, running).forEach {
            assertThat(actions(it, permissions = readOnly)).doesNotContain(EndPoll)
            assertThat(actions(it, permissions = readOnly)).contains(Redact)
        }
    }

    @Test
    fun `a state row, a notice card and a call tile have no menu`() {
        val dev = flags(isDeveloperModeEnabled = true)
        listOf(
            aMessageEvent(isMine = false, content = aTimelineItemStateEventContent()),
            aMessageEvent(isMine = false, content = SpiralNoticeContent(SpiralNotice.ReplyFailed, null)),
        ).forEach { item ->
            assertThat(actions(item, permissions = everything, flags = dev, hasReaders = true)).isEmpty()
            assertThat(SpiralActionRules.canReact(item, everything, dev)).isFalse()
        }
    }

    @Test
    fun `developer mode adds view source`() {
        assertThat(actions(aMessageEvent(isMine = false, isEditable = false), flags = flags(isDeveloperModeEnabled = true))).contains(ViewSource)
        assertThat(actions(aMessageEvent(isMine = false, isEditable = false))).doesNotContain(ViewSource)
    }

    @Test
    fun `seen by comes after remove caption, and report and remove last`() {
        val item = aMessageEvent(isMine = false, content = aTimelineItemImageContent(caption = "Lake"))
        val all = actions(item, permissions = everything, flags = flags(isDeveloperModeEnabled = true), hasReaders = true)
        assertThat(all.takeLast(5)).containsExactly(RemoveCaption, SeenBy, ViewSource, ReportContent, Redact).inOrder()
    }

    @Test
    fun `a local echo has no link, forward or pin`() {
        val echo = aMessageEvent(eventId = null, sendState = LocalEventSendState.Sending.Event, canBeRepliedTo = false)
        assertThat(actions(echo, permissions = everything)).containsExactly(Edit, CopyText, Redact).inOrder()
    }
    @Test
    fun `a draft offers its code and never Edit`() {
        val draft = SpiralDraftContent(title = "Poll", version = 2, plainBody = "Poll", draft = aSpiralDraft())

        val offered = actions(aMessageEvent(isMine = false, isEditable = true, content = draft), permissions = everything)

        assertThat(offered).contains(SpiralCode)
        assertThat(offered).containsNoneOf(Edit, SpiralChangePost)
        // A draft not yet on the server has no code to show
        assertThat(actions(aMessageEvent(isMine = false, content = draft.copy(draft = null)))).doesNotContain(SpiralCode)
    }

    @Test
    fun `my own post on the server offers Change where Edit would be, nobody else's does`() {
        val post = SpiralPostContent("Poll", "tpl-poll", 1.0, "1", true, "Poll", EventId("\$post"), senderId = A_USER_ID, artifactSha256 = "aa")

        assertThat(actions(aMessageEvent(isMine = true, isEditable = false, content = post)).first()).isEqualTo(Reply)
        assertThat(actions(aMessageEvent(isMine = true, isEditable = false, content = post))).contains(SpiralChangePost)
        assertThat(actions(aMessageEvent(isMine = false, isEditable = false, content = post))).doesNotContain(SpiralChangePost)
        assertThat(actions(aMessageEvent(isMine = true, isEditable = false, content = post), permissions = readOnly)).doesNotContain(SpiralChangePost)
        assertThat(actions(failed(post))).doesNotContain(SpiralChangePost)
    }

    @Test
    fun `my own post that doesn't open here offers no Change`() {
        val post = SpiralPostContent("Poll", "tpl-poll", 1.0, "1", true, "Poll", EventId("\$post"), senderId = A_USER_ID, artifactSha256 = "aa")

        val shut = live.copy(postOpens = false)
        assertThat(actions(aMessageEvent(isMine = true, isEditable = false, content = post), flags = shut)).doesNotContain(SpiralChangePost)
        assertThat(actions(aMessageEvent(isMine = true, isEditable = false, content = post), flags = shut).first()).isEqualTo(Reply)
    }
}
