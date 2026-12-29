/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralpost.api.SpiralDraft
import io.element.android.features.spiralpost.api.SpiralDraftOutcome
import io.element.android.features.spiralpost.api.SpiralDraftPublishing
import io.element.android.features.spiralpost.api.SpiralDraftVerdict
import io.element.android.features.spiralpost.api.SpiralDraftVerdicts
import io.element.android.features.spiralpost.api.SpiralOpenedThreads
import io.element.android.features.spiralpost.api.SpiralUpdateRefusal
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.designsystem.utils.snackbar.SpiralSnackbarText
import io.element.android.libraries.designsystem.utils.snackbar.toSnackbarMessage
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostMarker
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostOpening
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPublishDestination
import io.element.android.libraries.matrix.api.spiral.posts.SpiralThreadReadException
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap

/**
 * What a generation thread's drafts know of its live post (I6 § 2.7, § 5.55): the room's read from the server (`Room.spiralPostLivePost`,
 * ordered in Rust), or this screen's own publish.
 */
sealed interface SpiralLivePostRead {
    /**
     * A read runs, and nothing is published meanwhile. [previous] is what the thread had before it (never a read that runs): the card keeps
     * its buttons as they were, off, until it answers; none on the thread's first read, which the card says it checks.
     */
    data class Checking(val previous: SpiralLivePostRead?) : SpiralLivePostRead

    /** The thread holds no marker: «Send». */
    data object None : SpiralLivePostRead

    /** The thread's newest marker, as the server answered or this screen's publish made it: «Update the post». */
    data class Live(val marker: SpiralLivePostMarker) : SpiralLivePostRead

    /** The read failed, whichever way: «Couldn't check», with Retry and «Publish as new», never «Send». */
    data object CouldNotCheck : SpiralLivePostRead
}

/** What «Code» shows: the draft's title and its code. The code is the agent's: never logged. */
class SpiralDraftCode(val title: String, val code: String) {
    override fun toString(): String = "SpiralDraftCode(${code.length} chars)"
}

/**
 * What a draft's buttons and «Code» do, for the room the drafts are in (I6 § 2.5 to § 2.7; iOS `TimelineViewModel+InteractiveDraft`). It
 * keeps what each generation thread knows of its live post: read from the server when the thread's first card looks, read again at
 * «Send»'s tap and on Retry, and set by this screen's own publish, which no read replaces (a marker coming into the room is not read
 * again, as on iOS: Send's own read at the tap finds another device's post). Every read and
 * publish of a thread takes a new generation, and an answer that comes back after its generation is gone (a newer read, a publish, the
 * thread's screen left) is dropped: a send whose read was overtaken sends nothing. One attempt per thread at a time. The publish runs in
 * the room's scope under the blocking «Publishing…» (§ 2.6.2), so it is never cut short. Where the draft goes, what is uploaded and what is
 * sent are [SpiralDraftPublishing]'s; this says what came of it.
 */
@SingleIn(RoomScope::class)
@Inject
class SpiralDraftActions(
    private val room: BaseRoom,
    private val verdicts: SpiralDraftVerdicts,
    private val publishing: SpiralDraftPublishing,
    private val openedThreads: SpiralOpenedThreads,
    private val prompts: SpiralRefusalPrompts,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val postRules: SpiralPostArtifacts,
) {
    /** The room's info, whose encryption decides with a draft's own fact whether it may play and go ([opening]). */
    val roomInfo: StateFlow<RoomInfo> get() = room.roomInfoFlow

    /**
     * Whether a draft whose event [cameInClear] plays and goes in this room, whose encryption is [isEncrypted] (null: not known yet): Rust's
     * answer, as a post's (rings-and-clear-posts-1.0.5 § B2). A failure of the SDK is no «opens»: the draft waits.
     */
    fun opening(cameInClear: Boolean, isEncrypted: Boolean? = room.roomInfoFlow.value.isEncrypted): SpiralPostOpening =
        runCatchingExceptions { postRules.opening(cameInClear, isEncrypted) }.getOrDefault(SpiralPostOpening.RoomNotKnown)

    private val publishingNow = MutableStateFlow<Set<EventId>>(emptySet())

    /** The drafts being published: «Publishing…» blocks the screen meanwhile. */
    val sending: StateFlow<Set<EventId>> = publishingNow.asStateFlow()

    private val reads = MutableStateFlow<Map<EventId, SpiralLivePostRead>>(emptyMap())

    /** What each generation thread, by its root, knows of its live post; nothing for a thread not read yet. */
    val livePosts: StateFlow<Map<EventId, SpiralLivePostRead>> = reads.asStateFlow()

    // Guards the generations and the attempts, with [reads]' updates that depend on them
    private val lock = Any()
    private var lastGeneration = 0L
    private val generations = HashMap<EventId, Long>()
    private val attempts = HashSet<EventId>()

    private val codes = MutableStateFlow<SpiralDraftCode?>(null)

    // What the room says once a thread closing over it is gone: posted earlier, the closing thread's own snackbar would take it and be
    // cut short with it, and the room would say nothing
    private val closingToasts = ConcurrentHashMap<EventId, SnackbarMessage>()

    /** The draft code shown. */
    val code: StateFlow<SpiralDraftCode?> = codes.asStateFlow()

    /**
     * «Code»: the verdicts' code of [draft], the event's or its file's, read now when it isn't yet (iOS `showDraftCode`). A file that
     * can't be read or doesn't open says so; nothing is shown in its place.
     */
    fun showCode(draft: SpiralDraft): Job = room.roomCoroutineScope.launch {
        val code = verdicts.code(draft) ?: return@launch toast(CommonStrings.error_unknown)
        codes.value = SpiralDraftCode(title = draft.title, code = code)
    }

    fun hideCode() {
        codes.value = null
    }

    /** [draft]'s card looks: its thread's live post is read, once per thread, unless it is known or being read. */
    fun look(draft: SpiralDraft) {
        val generation = synchronized(lock) {
            if (draft.threadRoot in reads.value) return
            begin(draft.threadRoot)
        }
        room.roomCoroutineScope.launch { read(draft, generation) }
    }

    /** Retry: reads [draft]'s thread again when it couldn't be checked; nothing otherwise, so a known answer is never read over. */
    fun check(draft: SpiralDraft) {
        val generation = synchronized(lock) {
            if (reads.value[draft.threadRoot] != SpiralLivePostRead.CouldNotCheck) return
            begin(draft.threadRoot)
        }
        room.roomCoroutineScope.launch { read(draft, generation) }
    }

    /** Where [draft] goes over [read]: the posts crate's answer; none when the thread's live post isn't known. */
    fun destination(draft: SpiralDraft, read: SpiralLivePostRead?): SpiralPublishDestination? {
        val live = when (read) {
            SpiralLivePostRead.None -> null
            is SpiralLivePostRead.Live -> read.marker
            is SpiralLivePostRead.Checking, SpiralLivePostRead.CouldNotCheck, null -> return null
        }
        return publishing.destination(draft, room, live, publishRoomId(draft)).getOrNull()
    }

    /** The catalogue's room, for a thread opened from a room's catalogue: its post goes there (I7 § 6, iOS `SpiralPublishRoom`). */
    private fun publishRoomId(draft: SpiralDraft): String? = openedThreads.publishRoom(draft.threadRoot)?.value

    /** Whether [draft] offers «Update the post» over [read]. */
    fun updates(draft: SpiralDraft, read: SpiralLivePostRead?): Boolean = destination(draft, read)?.update != null

    /**
     * The room [draft]'s preview lands in (Q4): the live post's room when it updates one, else the publish room, once the thread's read
     * answers. A failure when it couldn't be checked: never "nobody".
     */
    suspend fun landing(draft: SpiralDraft): Result<RoomId> {
        look(draft)
        val read = reads.map { it[draft.threadRoot] }.first { it != null && it !is SpiralLivePostRead.Checking }
        val destination = destination(draft, read) ?: return Result.failure(SpiralThreadReadException.Unavailable())
        return runCatchingExceptions { RoomId(destination.update?.roomId ?: destination.publishRoomId) }
    }

    /**
     * «Send» or «Update the post», or with [asNew] «Publish as new». Nothing goes while the thread's read runs or before it was read, nor
     * while another attempt of the thread runs; «Send» and «Update» not when it couldn't be checked.
     */
    fun send(draft: SpiralDraft, asNew: Boolean): Job? {
        val thread = draft.threadRoot
        val read = synchronized(lock) {
            val read = reads.value[thread]
            val isAllowed = thread !in attempts && when (read) {
                null, is SpiralLivePostRead.Checking -> false
                SpiralLivePostRead.CouldNotCheck -> asNew
                SpiralLivePostRead.None, is SpiralLivePostRead.Live -> true
            }
            if (!isAllowed) return null
            attempts += thread
            read
        }
        return room.roomCoroutineScope.launch {
            try {
                attempt(draft, asNew, read)
            } finally {
                synchronized(lock) { attempts -= thread }
            }
        }
    }

    private suspend fun attempt(draft: SpiralDraft, asNew: Boolean, read: SpiralLivePostRead?) {
        // A draft that doesn't open here doesn't go either, «Publish as new» included: what came in the clear would go out as the reader's
        // own post, encrypted (rings-and-clear-posts-1.0.5 § B2). Its buttons are off and its card says why: a stray tap does nothing, as on
        // the iPhone (`TimelineViewModel+InteractiveDraft.swift`)
        if (opening(draft.cameInClear) != SpiralPostOpening.Opens) return
        val sendable = when (val verdict = verdicts.verdict(draft)) {
            is SpiralDraftVerdict.Sendable -> verdict
            // A stray tap on the buttons that are off says why (TVD:28-34)
            SpiralDraftVerdict.TooLarge -> return toast(SpiralStrings.screen_room_interactive_post_too_large_to_send)
            SpiralDraftVerdict.BadDigest -> return toast(SpiralStrings.screen_room_interactive_draft_bad_digest)
            SpiralDraftVerdict.Failed -> return toast(CommonStrings.error_unknown)
            SpiralDraftVerdict.FileGone -> return toast(SpiralStrings.screen_room_interactive_draft_file_gone)
            // Its card offers Retry; a tap meanwhile is told what iOS tells it
            SpiralDraftVerdict.Unavailable -> return toast(CommonStrings.error_unknown)
        }
        val live = when {
            asNew -> null
            updates(draft, read) -> (read as SpiralLivePostRead.Live).marker
            // «Send» asks the server first: a live post found is offered instead of a second post, and a failed read says so
            else -> when (val answer = read(draft, synchronized(lock) { begin(draft.threadRoot) })) {
                // Overtaken by a newer read or a publish, or the thread's screen was left: this attempt sends nothing
                null -> {
                    Timber.d("A draft's send was overtaken while its thread was read; nothing sent")
                    return
                }
                SpiralLivePostRead.None -> null
                is SpiralLivePostRead.Live -> if (updates(draft, answer)) return else answer.marker
                is SpiralLivePostRead.Checking, SpiralLivePostRead.CouldNotCheck -> return
            }
        }
        val destination = publishing.destination(draft, room, live, publishRoomId(draft)).getOrElse {
            return toast(CommonStrings.error_unknown)
        }
        publishingNow.update { it + draft.eventId }
        val outcome = try {
            publishing.publish(draft, sendable, room, destination, asNew, prompts)
        } finally {
            publishingNow.update { it - draft.eventId }
        }
        when (outcome) {
            is SpiralDraftOutcome.Published -> {
                published(draft.threadRoot, outcome.livePost)
                // Before the thread closes: the room it was opened over goes to the post once in front (I6 § 2.6.8)
                if (openedThreads.overRoom(draft.threadRoot) == outcome.roomId) openedThreads.published(outcome.roomId, outcome.postId)
                done(draft, SpiralStrings.screen_room_interactive_draft_published, SpiralStrings.screen_room_interactive_draft_published_into, outcome.roomName)
            }
            is SpiralDraftOutcome.Updated -> {
                published(draft.threadRoot, outcome.livePost)
                done(draft, SpiralStrings.screen_room_interactive_post_updated, SpiralStrings.screen_room_interactive_draft_updated_into, outcome.roomName)
            }
            SpiralDraftOutcome.TooLarge -> toast(SpiralStrings.screen_room_interactive_post_too_large)
            SpiralDraftOutcome.PublishTooLarge -> toast(SpiralStrings.screen_room_interactive_post_publish_too_large)
            is SpiralDraftOutcome.NotUpdated -> {
                toast(
                    when (outcome.reason) {
                        SpiralUpdateRefusal.TooLarge -> SpiralStrings.screen_room_interactive_post_update_too_large
                        SpiralUpdateRefusal.Gone -> SpiralStrings.screen_room_interactive_post_update_deleted
                        SpiralUpdateRefusal.NotUpdatable -> SpiralStrings.screen_room_interactive_post_update_not_possible
                        SpiralUpdateRefusal.TryAgain -> CommonStrings.common_something_went_wrong_message
                    }
                )
                // The thread's read is older than the refusal: its post was deleted since, or its room turned encrypted. Read again, as
                // reopening the thread would, so its cards stop offering «Update»
                if (outcome.reason.isLivePostReadAgain) readAgain(draft)
            }
            SpiralDraftOutcome.NotNow -> Unit
            SpiralDraftOutcome.Failed -> toast(CommonStrings.error_unknown)
        }
    }

    // A new generation for [thread], which says it checks. Under the lock
    private fun begin(thread: EventId): Long {
        val generation = ++lastGeneration
        generations[thread] = generation
        reads.update {
            val previous = when (val had = it[thread]) {
                is SpiralLivePostRead.Checking -> had.previous
                else -> had
            }
            it + (thread to SpiralLivePostRead.Checking(previous))
        }
        return generation
    }

    /** [draft]'s thread read from the server under [generation]: its answer, or none when the generation was overtaken meanwhile. */
    private suspend fun read(draft: SpiralDraft, generation: Long): SpiralLivePostRead? {
        val thread = draft.threadRoot
        val answer = try {
            publishing.livePost(draft, room).fold(
                onSuccess = { if (it != null) SpiralLivePostRead.Live(it) else SpiralLivePostRead.None },
                // Every error alike (agreed with iOS, 2026-12-08): none of them is «no live post»
                onFailure = {
                    if (it is CancellationException) throw it
                    SpiralLivePostRead.CouldNotCheck
                },
            )
        } catch (e: CancellationException) {
            // Cut short: the thread is read again by the next card that looks, never left saying it checks
            synchronized(lock) { if (generations[thread] == generation) reads.update { it - thread } }
            throw e
        }
        return synchronized(lock) {
            if (generations[thread] != generation) return null
            reads.update { it + (thread to answer) }
            answer
        }
    }

    /** [draft]'s thread read again now, while its screen is there: a thread whose screen was left meanwhile is read when opened again. */
    private suspend fun readAgain(draft: SpiralDraft) {
        val generation = synchronized(lock) { if (draft.threadRoot in generations) begin(draft.threadRoot) else null } ?: return
        read(draft, generation)
    }

    /** The screen keeps what its publish made as the thread's live post, unless the thread's screen was left meanwhile. */
    private fun published(thread: EventId, marker: SpiralLivePostMarker) = synchronized(lock) {
        if (thread !in generations) return@synchronized
        generations[thread] = ++lastGeneration
        reads.update { it + (thread to SpiralLivePostRead.Live(marker)) }
    }

    /**
     * From a thread opened over a room, back to that room, which says [intoRoom] with [roomName] (RFC:1822-1833: «Published in …», or
     * «Updated in …» for an update, which made no new post); else [message] here.
     */
    private fun done(draft: SpiralDraft, message: Int, intoRoom: Int, roomName: String) {
        if (openedThreads.overRoom(draft.threadRoot) != null) {
            Timber.d("A draft was sent from a thread opened over a room; closing it")
            closingToasts[draft.threadRoot] = message(intoRoom, roomName)
            openedThreads.close(draft.threadRoot)
        } else {
            toast(message)
        }
    }

    /**
     * The thread [threadRoot]'s screen is gone: the room under it says where the post went, if it closed for a send. What the thread knew
     * of its live post goes with it, and a read still running for it is dropped when it answers: opened again, it is read again.
     */
    fun threadGone(threadRoot: EventId) {
        synchronized(lock) {
            generations -= threadRoot
            reads.update { it - threadRoot }
        }
        closingToasts.remove(threadRoot)?.let(snackbarDispatcher::post)
    }

    private fun message(resId: Int, vararg arguments: String) = SpiralSnackbarText.Text(resId, arguments.toList()).toSnackbarMessage()

    private fun toast(resId: Int, vararg arguments: String) {
        snackbarDispatcher.post(message(resId, *arguments))
    }
}
