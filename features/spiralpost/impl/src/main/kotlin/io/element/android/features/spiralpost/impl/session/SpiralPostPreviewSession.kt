/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.session

import android.content.Context
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.spiralpost.api.SpiralAppPostSession
import io.element.android.features.spiralpost.api.SpiralPostCode
import io.element.android.features.spiralpost.api.SpiralPostInstance
import io.element.android.features.spiralpost.api.SpiralPostShared
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.media.MatrixMediaLoader
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPostReader
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPosts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralBridgeCode
import io.element.android.libraries.matrix.api.spiral.posts.SpiralBridgeRequest
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPendingWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostBridge
import io.element.android.libraries.spiral.strings.SpiralLanguage
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import kotlin.time.TimeSource

/**
 * A draft's live preview (I6 § 2.9; iOS `SpiralAppPreviewSession`): a post that isn't one yet, so nothing it does leaves the phone.
 *
 * It folds through the same crate as a real post, every write it took still on its way, so the budget, the owner of `by.<userId>`, the
 * number rule, the action's size and the post's action count hold here as they will once it is published: an app that only grows finds
 * that out on its author's own screen. Its post is [PREVIEW_POST], which no event is; its instance says `preview` and `isPreview`, so an
 * app keeps nothing under a post that doesn't exist. Always ready: it has no history to miss.
 *
 * Its shared and private state live in memory and go with it ([stop]). Its people are those of the room the post would land in, asked
 * when the app asks ([SpiralPostCode.Preview.landing]), never the generation thread's. The feel and the whole screen answer as a post's
 * do ([SpiralPostUiAnswers]).
 */
@AssistedInject
class SpiralPostPreviewSession(
    @Assisted private val preview: SpiralPostCode.Preview,
    private val client: MatrixClient,
    private val posts: SpiralAppPosts,
    private val bridge: SpiralPostBridge,
    private val clock: SystemClock,
    private val mediaLoader: MatrixMediaLoader,
    private val timeSource: TimeSource,
    @ApplicationContext private val context: Context,
) : SpiralAppPostSession {
    @AssistedFactory
    fun interface Factory {
        fun create(preview: SpiralPostCode.Preview): SpiralPostPreviewSession
    }

    override val postEventId: EventId = PREVIEW_POST

    private val lock = Mutex()

    // Under `lock`; read bare by the members' relay
    private var reader: SpiralAppPostReader? = null

    @Volatile
    private var isStopped = false
    private val written = mutableListOf<SpiralPendingWrite>()
    private var privateState: String? = null

    // The landing room, held while the preview lives so its roster loads once. One the draft no longer lands in is closed with the preview,
    // not when it is swapped: a read or the relay may still be using it (rare, the person changed where the post goes)
    private val landing = MutableStateFlow<Landing?>(null)
    private val retired = mutableListOf<BaseRoom>()

    /** A landing room with its own roster reader: what one room's roster has loaded says nothing of the next's (iOS makes one per room too). */
    private class Landing(val room: BaseRoom, val members: SpiralPostMembers)

    private val mutableShared = MutableStateFlow<SpiralPostShared>(SpiralPostShared.NotRead)
    override val shared: StateFlow<SpiralPostShared> = mutableShared.asStateFlow()

    override suspend fun start() {
        val language = SpiralLanguage.of(context)
        lock.withLock {
            if (isStopped || reader != null) return
            val fold = posts.newPostReader(PREVIEW_POST, client.sessionId)
            // An empty post's state as the crate gives it; a fold that can't say it is a start that failed
            val snapshot = fold.snapshot(language).getOrElse {
                fold.close()
                throw it
            }
            reader = fold
            mutableShared.value = SpiralPostShared.Vouched(snapshot.stateJson, snapshot.highestSeq, isReady = true)
        }
    }

    override suspend fun stop() {
        withContext(NonCancellable) {
            lock.withLock {
                isStopped = true
                reader?.close()
                reader = null
                written.clear()
                privateState = null
                (retired + listOfNotNull(landing.value?.room)).forEach { it.close() }
                retired.clear()
                landing.value = null
            }
        }
    }

    // Nothing to read again: everything is here
    override fun readIfStale() = Unit

    override fun markStale() = Unit

    override fun personAsked() = Unit

    // The landing room's people as they change, once the app has asked for them: a roster that lands after a read that said it couldn't
    // be read reaches the app this way
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun membersChanges(): Flow<String> = landing.filterNotNull().flatMapLatest { it.members.changes(it.room) { !isStopped } }

    override suspend fun answer(method: String, argsJson: String, instance: SpiralPostInstance): String {
        val request = bridge.request(method, argsJson, instance.granted.values)
        if (request is SpiralBridgeRequest.Refused) return request.replyJson
        if (lock.withLock { isStopped }) return bridge.failure(SpiralBridgeCode.Gone, "this app is no longer mounted")
        return when (request) {
            SpiralBridgeRequest.AppContext -> bridge.ok(
                buildJsonObject {
                    put("instanceId", PREVIEW_INSTANCE)
                    put("userId", client.sessionId.value)
                    put("isPreview", true)
                }.toString()
            )
            SpiralBridgeRequest.Members -> membersRead()
            SpiralBridgeRequest.SharedRead -> when (val shown = mutableShared.value) {
                is SpiralPostShared.Vouched -> bridge.ok("""{"state":${shown.stateJson},"seq":${shown.seq}}""")
                SpiralPostShared.Failed, SpiralPostShared.NotRead -> bridge.failure(SpiralBridgeCode.Unavailable, "this post's state could not be read")
            }
            is SpiralBridgeRequest.SharedWrite -> sharedWrite(request)
            SpiralBridgeRequest.PrivateRead -> bridge.ok("""{"state":${lock.withLock { privateState } ?: "{}"}}""")
            is SpiralBridgeRequest.PrivateWrite -> {
                lock.withLock { if (!isStopped) privateState = request.stateJson }
                bridge.ok(null)
            }
            // No action is known, so nothing to stay after
            SpiralBridgeRequest.Time -> bridge.time(clock.epochMillis(), 0L)
            is SpiralBridgeRequest.Haptic -> SpiralPostUiAnswers.haptic(request.strength, instance, bridge)
            SpiralBridgeRequest.Expand -> SpiralPostUiAnswers.expand(instance, bridge)
            is SpiralBridgeRequest.Refused -> request.replyJson
        }
    }

    /**
     * Folded over the writes before it, its summary read as a post's would be (touched: as written; nobody to push), built as a post's
     * action would be to check its size, kept here and never sent.
     */
    private suspend fun sharedWrite(request: SpiralBridgeRequest.SharedWrite): String = lock.withLock {
        val fold = reader ?: return@withLock bridge.failure(SpiralBridgeCode.Unavailable, "this post is not open")
        // The summary before the op, as a post's write (posts crate P6, agreed with iOS)
        val said = fold.writeSummary(request.summaryJson, touched = true, joined = emptyList(), pending = written.toList())
            .getOrElse { return@withLock refused(it) }
        val prepared = fold.prepareWrite(request.opJson, written.toList()).getOrElse { return@withLock refused(it) }
        posts.buildAction(PREVIEW_POST, request.opJson, prepared.seq, said.summaryJson, said.mentions).getOrElse { return@withLock refused(it) }
        written += SpiralPendingWrite(
            opJson = request.opJson,
            seq = prepared.seq,
            transactionId = prepared.transactionId,
            mentions = said.mentions,
            answers = said.answers,
        )
        mutableShared.value = SpiralPostShared.Vouched(prepared.echoStateJson, prepared.seq, isReady = true)
        bridge.ok(null)
    }

    private fun refused(cause: Throwable): String {
        val (code, reason) = SpiralPostUiAnswers.refusal(cause)
        Timber.w("A draft's preview refused a write ($code): $reason")
        return bridge.failure(code, reason)
    }

    /**
     * The landing room's people. A landing that can't be said, a room this device doesn't have or the person hasn't joined, or a roster
     * that couldn't be loaded is no answer, never "nobody" ([SpiralPostMembers.loadedPayload]).
     */
    private suspend fun membersRead(): String {
        val roomId = preview.landing.roomId().getOrElse {
            Timber.w("A draft's preview couldn't say where it lands: ${it.javaClass.simpleName}")
            return landingUnread()
        }
        val landing = landingRoom(roomId) ?: return landingUnread()
        return landing.members.loadedPayload(landing.room)?.let { bridge.ok(it.toString()) } ?: landingUnread()
    }

    private fun landingUnread() = bridge.failure(SpiralBridgeCode.Unavailable, "the room this post is for could not be read")

    private suspend fun landingRoom(roomId: RoomId): Landing? = lock.withLock {
        if (isStopped) return@withLock null
        landing.value?.takeIf { it.room.roomId == roomId }?.let { return@withLock it }
        val room = client.getRoom(roomId) ?: return@withLock null.also { Timber.w("A draft's landing room isn't on this device") }
        if (room.info().currentUserMembership != CurrentUserMembership.JOINED) {
            Timber.w("A draft's landing room isn't one the person has joined")
            room.close()
            return@withLock null
        }
        landing.value?.let { retired += it.room }
        Landing(room, SpiralPostMembers(mediaLoader, timeSource)).also { landing.value = it }
    }

    companion object {
        /** What the preview's actions would relate to. No event has this id. */
        val PREVIEW_POST = EventId("\$preview")

        /** The instance id the app is told: honestly not an event id, so nothing it keeps outlives the preview. */
        const val PREVIEW_INSTANCE = "preview"
    }
}
