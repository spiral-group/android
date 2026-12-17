/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.session

import android.util.Base64
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.media.MatrixMediaLoader
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.roomMembers
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * What `members.basic.read` answers (W9 § 3.2, iOS `membersPayload`): the people joined to the room, no agents; their disambiguated names;
 * their 64 px avatars as `data:` URLs (the frame has no network). Names and pictures, and nothing else about the room. One per room.
 *
 * Prompt for the shell's handshake (W9 § 3.3a): the roster in hand is answered. A roster of at most one person (a post shown before the
 * roster loaded) is loaded for the room until a load succeeds, within [ROSTER_WAIT]: a room of one stays one, and no later read or write pays a round
 * trip for it. A move never waits for it ([loadedPeople]). Avatars come from memory, or from the media cache, [MAX_AVATAR_LOADS] at a
 * time, within [AVATAR_WAIT]; one not back by then is left out of this answer and asked for again by the next; one that failed isn't asked
 * for again for [AVATAR_RETRY].
 */
@SingleIn(RoomScope::class)
@Inject
class SpiralPostMembers(
    private val mediaLoader: MatrixMediaLoader,
    timeSource: TimeSource,
) {
    private val avatars = ConcurrentHashMap<String, String>()

    // When each failed, on [origin]
    private val failedAvatars = ConcurrentHashMap<String, Duration>()
    private val avatarLoads = Semaphore(MAX_AVATAR_LOADS)
    private val origin = timeSource.markNow()
    private val rosterLoad = Mutex()

    private val rosterLanded = MutableStateFlow(false)

    // A read answered none ([loadedPayload]): the roster that lands after it is told once, even as the people already in hand
    private val isAnswerOwed = MutableStateFlow(false)

    // Under `rosterLoad`: whether the roster landed
    private var loading: Deferred<Boolean>? = null

    /**
     * The joined people's ids the room has loaded now, for a move: never waited for, as a move's send has a second to spare (the room
     * loads its roster when it opens). A roster of at most one is asked for once behind it, so the next move names whom it finds; this
     * one names nobody it doesn't have.
     */
    suspend fun loadedPeople(room: BaseRoom): Set<String> {
        val loaded = people(room.membersStateFlow.value.roomMembers().orEmpty())
        if (loaded.size <= 1 && !rosterLanded.value) loadRoster(room)
        return loaded.map { it.userId.value }.toSet()
    }

    suspend fun payload(room: BaseRoom): JsonObject = payload(people(room) ?: inHand(room))

    /**
     * As [payload], for a room that isn't the post's own (a draft's preview, I6 § 2.9): none when the roster in hand is at most one and its
     * load failed or hasn't landed within [ROSTER_WAIT], since a failure isn't "nobody". [changes] tells the post once it lands.
     */
    suspend fun loadedPayload(room: BaseRoom): JsonObject? = people(room)?.let { payload(it) } ?: null.also { isAnswerOwed.value = true }

    private suspend fun payload(people: List<RoomMember>): JsonObject {
        loadAvatars(people)
        return buildJsonObject {
            put(
                "members",
                JsonArray(
                    people.map { member ->
                        buildJsonObject {
                            put("userId", member.userId.value)
                            if (member.displayName != null) put("displayName", member.disambiguatedDisplayName)
                            avatars[member.avatarUrl ?: return@buildJsonObject]?.let { put("avatarUrl", it) }
                        }
                    }
                ),
            )
        }
    }

    /**
     * The payload each time the people change, while [isLive]; a join or leave also loads the roster again, which the room does only when
     * asked.
     */
    fun changes(room: BaseRoom, isLive: () -> Boolean): Flow<String> {
        val people = room.membersStateFlow
            .map { state -> people(state.roomMembers().orEmpty()).map { it.userId.value }.sorted() }
            .distinctUntilChanged()
            .drop(1)
            .map { }
        val reload = room.roomInfoFlow
            .map { it.joinedMembersCount }
            .distinctUntilChanged()
            .drop(1)
            .onEach { runCatchingExceptions { room.updateMembers() } }
            .filter { false }
            .map { }
        // Whichever comes first, the roster or the answer that said none, and before this flow was collected too
        val owed = combine(rosterLanded, isAnswerOwed) { landed, owed -> landed && owed }
            .filter { it }
            .map { }
        // The roster landing is often a change of the people too: one word for both
        // and the owed word is paid once the landed roster is on its way
        return merge(people, reload, owed).filter { isLive() }.map { payload(room).toString() }.distinctUntilChanged()
            .onEach { if (rosterLanded.value) isAnswerOwed.value = false }
    }

    /** The room's people, its roster loaded if the one in hand is at most one; none when that load failed or hasn't landed in time. */
    private suspend fun people(room: BaseRoom): List<RoomMember>? {
        val loaded = inHand(room)
        if (loaded.size > 1 || rosterLanded.value) return loaded
        val landed = withTimeoutOrNull(ROSTER_WAIT) { loadRoster(room).await() } == true
        return if (landed) inHand(room) else null
    }

    private fun inHand(room: BaseRoom) = people(room.membersStateFlow.value.roomMembers().orEmpty())

    /**
     * The roster's load in the room's scope, one at a time: a slow load still lands (and [changes] tells the post), and once it has, nothing
     * pays for it again. A load that failed (a network blip, the roster left in error) or didn't land in [LOAD_LIMIT] is forgotten, so the
     * next read or move asks again ([SpiralRoster]).
     */
    private suspend fun loadRoster(room: BaseRoom): Deferred<Boolean> = rosterLoad.withLock {
        loading ?: room.roomCoroutineScope.async(start = CoroutineStart.LAZY) {
            val landed = SpiralRoster.load(room, LOAD_LIMIT) != null
            if (landed) rosterLanded.value = true else rosterLoad.withLock { loading = null }
            landed
        }.also {
            loading = it
            it.start()
        }
    }

    private fun people(members: List<RoomMember>) = members.filter { it.membership == RoomMembershipState.JOIN && SpiralAgentId.kind(it.userId.value) == null }

    private suspend fun loadAvatars(people: List<RoomMember>) {
        val now = origin.elapsedNow()
        failedAvatars.entries.removeIf { now - it.value >= AVATAR_RETRY }
        val missing = people.mapNotNull { it.avatarUrl }.filter { !avatars.containsKey(it) && !failedAvatars.containsKey(it) }.distinct()
        if (missing.isEmpty()) return
        coroutineScope {
            val loads = missing.map { url ->
                async {
                    avatarLoads.withPermit {
                        mediaLoader.loadMediaThumbnail(MediaSource(url), AVATAR_PIXELS, AVATAR_PIXELS).fold(
                            onSuccess = { bytes -> avatars[url] = "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP) },
                            onFailure = { failedAvatars[url] = origin.elapsedNow() },
                        )
                    }
                }
            }
            withTimeoutOrNull(AVATAR_WAIT) { loads.forEach { it.await() } }
            loads.forEach { it.cancel() }
        }
    }

    companion object {
        const val AVATAR_PIXELS = 64L
        const val MAX_AVATAR_LOADS = 8
        val AVATAR_WAIT = 1.seconds
        val AVATAR_RETRY = 5.minutes
        val ROSTER_WAIT = 2.seconds

        // A load the room never settles is given up behind the read, so a later one can ask again
        val LOAD_LIMIT = 1.minutes
    }
}
