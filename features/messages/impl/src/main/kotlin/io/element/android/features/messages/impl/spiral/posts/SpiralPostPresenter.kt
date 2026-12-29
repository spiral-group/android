/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.posts

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoMap
import io.element.android.features.messages.impl.timeline.di.TimelineItemEventContentKey
import io.element.android.features.messages.impl.timeline.di.TimelineItemPresenterFactory
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.spiralpost.api.SpiralPostFeed
import io.element.android.features.spiralpost.api.SpiralPostPlayability
import io.element.android.features.spiralpost.api.SpiralPostReader
import io.element.android.features.spiralpost.api.SpiralPostVerdict
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostOpening
import io.element.android.libraries.spiral.strings.SpiralLanguage
import io.element.android.libraries.spiralrules.posts.SpiralPostFallback
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * What a post's card shows of its actions (W9 § 9, iOS `InteractivePostRoomTimelineView`): the newest vouched summary's line and
 * countdown, and who wrote it when that isn't the post's author. Nothing until a read has succeeded; a read that failed shows the card as
 * before any action, as on iOS, and reads again on a backoff while the card is shown, or at once when a live event comes. On a phone that
 * can't play posts, or for a runtime this build doesn't carry, it says why ([fallback]); the line is read all the same.
 *
 * @property line the line to show in place of the title; none: the title.
 * @property countdownToMs Unix milliseconds the card counts down to.
 * @property writerName the line's writer, when not the post's author.
 * @property verdict the reader's, for tests and the card's description.
 * @property fallback why this post shows only its card; none while it may run.
 * @property waitsForRoom the post came in the clear and the room's encryption isn't known yet: the card as it looks while loading, neither
 *   run nor refused (rings-and-clear-posts-1.0.5 § B3).
 */
@Immutable
data class SpiralPostCardState(
    val line: String?,
    val countdownToMs: Long?,
    val writerName: String?,
    val verdict: Verdict,
    val fallback: SpiralPostFallback?,
    val waitsForRoom: Boolean,
) {
    enum class Verdict {
        NotRead,
        Failed,
        Partial,
        Ready,
    }

    companion object {
        val NotRead =
            SpiralPostCardState(line = null, countdownToMs = null, writerName = null, verdict = Verdict.NotRead, fallback = null, waitsForRoom = false)
    }
}

@AssistedInject
class SpiralPostPresenter(
    @Assisted private val content: SpiralPostContent,
    private val feed: SpiralPostFeed,
    private val room: BaseRoom,
    private val playability: SpiralPostPlayability,
    private val postRules: SpiralPostArtifacts,
    @ApplicationContext private val context: Context,
) : Presenter<SpiralPostCardState> {
    @AssistedFactory
    fun interface Factory : TimelineItemPresenterFactory<SpiralPostContent, SpiralPostCardState> {
        override fun create(content: SpiralPostContent): SpiralPostPresenter
    }

    @Composable
    override fun present(): SpiralPostCardState {
        val phone by playability.phone.collectAsState()
        // Rust's answer from the event's own fact and the room's encryption as it is now: it changes by itself when the room becomes
        // known, or encrypted (rings-and-clear-posts-1.0.5 § B1). A failure of the SDK is no «opens»: the post waits
        val roomInfo by room.roomInfoFlow.collectAsState()
        val opening = remember(content.cameInClear, roomInfo.isEncrypted) {
            runCatchingExceptions { postRules.opening(content.cameInClear, roomInfo.isEncrypted) }.getOrDefault(SpiralPostOpening.RoomNotKnown)
        }
        // Sent in the clear: the card and its reason, no line of its actions, which aren't read
        if (opening == SpiralPostOpening.SentInClear) return SpiralPostCardState.NotRead.copy(fallback = SpiralPostFallback.SentInClear)
        if (opening == SpiralPostOpening.RoomNotKnown) return SpiralPostCardState.NotRead.copy(waitsForRoom = true)
        val fallback = SpiralPostPlay.card(phone, content.isRuntimeSupported)
        // A local echo has no actions yet
        val eventId = content.eventId ?: return SpiralPostCardState.NotRead.copy(fallback = fallback)
        // The reader is the feed's while the card is shown. A new language recreates the activity (the manifest doesn't handle locale
        // changes), so this runs again and hands the reader the new one; the reader keeps what it knows and redraws its line.
        val reader by produceState<SpiralPostReader?>(null, eventId) {
            var isAcquired = false
            try {
                value = feed.acquire(eventId, SpiralLanguage.of(context))
                isAcquired = true
                awaitCancellation()
            } finally {
                if (isAcquired) withContext(NonCancellable) { feed.release(eventId) }
            }
        }
        val verdicts: StateFlow<SpiralPostVerdict> = reader?.verdict ?: remember { MutableStateFlow(SpiralPostVerdict.NotRead) }
        val verdict by verdicts.collectAsState()
        val read = verdict as? SpiralPostVerdict.Read
        val summary = read?.snapshot?.summary
        val writer = summary?.writer?.takeIf { it != content.senderId.value }
        val writerName by produceState<String?>(null, writer) {
            value = writer?.let { id ->
                runCatchingExceptions { UserId(id) }.getOrNull()?.let { room.userDisplayName(it).getOrNull() } ?: id
            }
        }
        return SpiralPostCardState(
            line = summary?.line,
            countdownToMs = summary?.countdownToMs,
            writerName = writerName,
            verdict = when {
                read == null -> if (verdict == SpiralPostVerdict.Failed) SpiralPostCardState.Verdict.Failed else SpiralPostCardState.Verdict.NotRead
                read.snapshot.isReady -> SpiralPostCardState.Verdict.Ready
                else -> SpiralPostCardState.Verdict.Partial
            },
            fallback = fallback,
            waitsForRoom = false,
        )
    }
}

@BindingContainer
@ContributesTo(RoomScope::class)
interface SpiralPostPresenterBindingContainer {
    @Binds
    @IntoMap
    @TimelineItemEventContentKey(SpiralPostContent::class)
    fun bindSpiralPostPresenterFactory(factory: SpiralPostPresenter.Factory): TimelineItemPresenterFactory<*, *>
}
