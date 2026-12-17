/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoMap
import io.element.android.features.messages.impl.timeline.di.TimelineItemEventContentKey
import io.element.android.features.messages.impl.timeline.di.TimelineItemPresenterFactory
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.spiralpost.api.SpiralDraft
import io.element.android.features.spiralpost.api.SpiralDraftVerdict
import io.element.android.features.spiralpost.api.SpiralDraftVerdicts
import io.element.android.features.spiralpost.api.SpiralPostCode
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.di.RoomScope

/**
 * What a draft's card shows (I6 § 2.5): whether it can go and why not, whether it updates the thread's live post, and whether it is
 * being sent. Every answer is the posts crate's, through [SpiralDraftVerdicts] and [SpiralDraftActions.destination].
 *
 * @property verdict whether Send is on, and the reason when it isn't.
 * @property livePost what the thread says of the person's live post, read from the server when the thread's first card looks: «Update the
 *   post» and «Publish as new» when there is one, «Send» when there is none, «Checking…» while the first read runs; when it couldn't be read,
 *   whichever way, «Couldn't check» with Retry and «Publish as new», never «Send».
 * @property isPublishing a send of this draft runs; not while the resolve sheet asks.
 * @property isRechecking the thread is read again over a [livePost] it had: its buttons stay as they were, off, until the read answers.
 * @property preview what its preview plays (I6 § 2.9), once the draft can go: its code opened on the phone, the agent as its sender, and the
 *   room it would land in for its people. None while it is worked out, and for a draft that can't go: its face only.
 * @property eventSink the card's buttons.
 */
@Immutable
data class SpiralDraftCardState(
    val verdict: Verdict,
    val livePost: LivePost,
    val isPublishing: Boolean,
    val isRechecking: Boolean,
    val preview: SpiralPostRef?,
    val eventSink: (SpiralDraftCardEvent) -> Unit,
) {
    val canUpdate: Boolean get() = livePost == LivePost.Updatable

    enum class Verdict {
        Checking,
        Sendable,
        TooLarge,
        BadDigest,

        /** The SDK gave no answer; asked again when the card comes back. */
        Failed,
    }

    enum class LivePost {
        Checking,
        None,
        Updatable,

        /** The thread's read failed, whichever way: «Couldn't check». */
        Unchecked,
    }
}

sealed interface SpiralDraftCardEvent {
    data object Send : SpiralDraftCardEvent
    data object PublishAsNew : SpiralDraftCardEvent

    /** Read the thread's live post again. */
    data object RetryCheck : SpiralDraftCardEvent
}

@AssistedInject
class SpiralDraftPresenter(
    @Assisted private val content: SpiralDraftContent,
    private val verdicts: SpiralDraftVerdicts,
    private val actions: SpiralDraftActions,
    private val prompts: SpiralRefusalPrompts,
) : Presenter<SpiralDraftCardState> {
    @AssistedFactory
    fun interface Factory : TimelineItemPresenterFactory<SpiralDraftContent, SpiralDraftCardState> {
        override fun create(content: SpiralDraftContent): SpiralDraftPresenter
    }

    @Composable
    override fun present(): SpiralDraftCardState {
        val draft = content.draft
        // The preview's ref is made once per draft and verdict, so its row keeps one app for as long as they stay the same
        val checked by produceState(SpiralDraftCardState.Verdict.Checking to null as SpiralPostRef?, draft) {
            value = when (val verdict = draft?.let { verdicts.verdict(it) }) {
                null -> SpiralDraftCardState.Verdict.Checking to null
                is SpiralDraftVerdict.Sendable -> SpiralDraftCardState.Verdict.Sendable to actions.preview(draft, verdict)
                SpiralDraftVerdict.TooLarge -> SpiralDraftCardState.Verdict.TooLarge to null
                SpiralDraftVerdict.BadDigest -> SpiralDraftCardState.Verdict.BadDigest to null
                SpiralDraftVerdict.Failed -> SpiralDraftCardState.Verdict.Failed to null
            }
        }
        val verdict = checked.first
        val reads by actions.livePosts.collectAsState()
        val read = draft?.let { reads[it.threadRoot] }
        // The thread's live post: read once when its first card looks, and again whenever the card has no read (its thread's read was
        // dropped under it, the screen gone and back within its exit). Never from a card whose screen is gone and that is still drawn as
        // it leaves: its look would keep a read for a thread nobody shows, and a reopen would show that old answer without a first read
        val screen = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(draft, read == null) {
            if (read == null && screen.currentState != Lifecycle.State.DESTROYED) draft?.let(actions::look)
        }
        val livePost = remember(draft, read) {
            // A read over an answer shows that answer, off, until it answers
            when (val shown = (read as? SpiralLivePostRead.Checking)?.previous ?: read) {
                null, is SpiralLivePostRead.Checking -> SpiralDraftCardState.LivePost.Checking
                SpiralLivePostRead.CouldNotCheck -> SpiralDraftCardState.LivePost.Unchecked
                SpiralLivePostRead.None, is SpiralLivePostRead.Live ->
                    if (draft != null && actions.updates(draft, shown)) SpiralDraftCardState.LivePost.Updatable else SpiralDraftCardState.LivePost.None
            }
        }
        val sending by actions.sending.collectAsState()
        val prompt by prompts.prompt.collectAsState()
        return SpiralDraftCardState(
            verdict = verdict,
            livePost = livePost,
            isPublishing = draft != null && draft.eventId in sending && prompt == null,
            isRechecking = (read as? SpiralLivePostRead.Checking)?.previous != null,
            preview = checked.second,
            eventSink = { event ->
                if (draft != null) {
                    when (event) {
                        SpiralDraftCardEvent.Send -> actions.send(draft, asNew = false)
                        SpiralDraftCardEvent.PublishAsNew -> actions.send(draft, asNew = true)
                        SpiralDraftCardEvent.RetryCheck -> actions.check(draft)
                    }
                }
            },
        )
    }
}

/**
 * What [draft]'s preview plays: its code as the verdict opened it, for the runtime its post will name, sent by the agent that wrote it. Its
 * people are those of the room the post would land in (Q4, iOS `spiralDraftPreviewRoomID`): the live post's room when it updates one, else
 * the publish room, both the posts crate's answer over the thread's read, asked again each time the app asks.
 */
internal fun SpiralDraftActions.preview(draft: SpiralDraft, sendable: SpiralDraftVerdict.Sendable): SpiralPostRef = SpiralPostRef(
    eventId = draft.eventId,
    sha256 = draft.sha256,
    code = SpiralPostCode.Preview(sendable.artifact) { landing(draft) },
    runtime = sendable.packed.post.runtime,
    senderId = draft.sender,
    title = draft.title,
)

@BindingContainer
@ContributesTo(RoomScope::class)
interface SpiralDraftPresenterBindingContainer {
    @Binds
    @IntoMap
    @TimelineItemEventContentKey(SpiralDraftContent::class)
    fun bindSpiralDraftPresenterFactory(factory: SpiralDraftPresenter.Factory): TimelineItemPresenterFactory<*, *>
}
