/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.events

import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.exception.ClientException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostMarker
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostEditException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralThreadReadException
import kotlinx.coroutines.flow.Flow

/**
 * Events as JSON, for the types the timeline doesn't show.
 */
interface SpiralRoomEvents {
    /**
     * Sends [contentJson] past the send queue and gives the new event's id. Fails with a [SpiralRawSendException].
     *
     * Under [transactionId] when given (a post's move, as the SDK numbered it): every try of the same move is then one event at the server,
     * even a try whose answer was lost. Without one the SDK makes a fresh id per call.
     *
     * A post's write (`spiral-write-`) answers within 29 s of [start], when the host started on it (none: the call's own start); past it,
     * or when any try may have reached the server, it fails with [SpiralRawSendException.MaybeSent]. When no try could have (every one
     * failed to connect, as offline, or the server refused it), it fails as not sent ([SpiralRawSendException.Other]). A [start] already
     * 29 s back sends nothing and fails with [SpiralRawSendException.Other]. Any other send doesn't use [start].
     *
     * [mayHaveSent]: an earlier call under the same [transactionId] failed with [SpiralRawSendException.MaybeSent]. Then this call never
     * fails as not sent: any failure but an encryption refusal is [SpiralRawSendException.MaybeSent] (SDK spiral.26). Ignored without a
     * [transactionId].
     */
    suspend fun sendRaw(
        eventType: String,
        contentJson: String,
        transactionId: String? = null,
        start: SpiralWriteStart? = null,
        mayHaveSent: Boolean = false,
    ): Result<EventId>

    /**
     * Redacts our own lost move [eventId] the room's own way (a redaction request, not the timeline's, which knows only the events it
     * shows), with the SDK's reason that marks a lost move, so every client hides it instead of showing a removed message.
     */
    suspend fun redactLostMove(eventId: EventId): Result<Unit>

    /**
     * The `m.room.message` content, as JSON text, of the edit (`m.replace`) replacing our own post [eventId] in this room with [post]
     * carrying [fileJson], the new upload's `EncryptedFile` (`Room.spiral_post_edit_content`, spiral.29): built and checked by the SDK as
     * `timeline.edit` would, after reading the event. The caller sends it with [sendRaw], so an encryption refusal reaches the person
     * instead of an edit queued and left wedged. Fails with a [SpiralPostEditException] for the SDK's refusals, else with a
     * [ClientException].
     */
    suspend fun postEditContent(eventId: EventId, post: SpiralPostContent, fileJson: String): Result<String>

    /**
     * Whether [postEditContent] would refuse to replace [eventId] with [post], asked before the new artifact is uploaded
     * (`Room.spiral_post_edit_check`, spiral.34): it reads the event the same way and fails the same way.
     */
    suspend fun postEditCheck(eventId: EventId, post: SpiralPostContent): Result<Unit>

    /** The user's answer to [SpiralRawSendException.InsecureDevices]. The caller then sends again. */
    suspend fun ignoreDeviceTrust(devices: Map<UserId, List<DeviceId>>): Result<Unit>

    /** The user's answer to [SpiralRawSendException.IdentityViolations]. The caller then sends again. */
    suspend fun withdrawVerification(userIds: List<UserId>): Result<Unit>

    /**
     * The event and everything related to it, from the cache or the server. With no [relationType], every relation.
     */
    suspend fun loadOrFetchEventWithRelations(eventId: EventId, relationType: SpiralRelationType? = null): Result<SpiralEventWithRelations>

    /**
     * The newest of the person's own live-post markers in the generation thread whose root is [threadRoot], read from the server for the
     * draft [draftEventId] (`Room.spiralPostLivePost`, spiral.21): none when the thread holds none. The order is Rust's (the server's,
     * newest first), and so is every rule of what counts; it pages the thread, so the caller shows that it checks. Fails
     * with a [SpiralThreadReadException] on anything it can't vouch for, never with none. It assumes read-after-write: a marker this device
     * sent counts once its send returned.
     */
    suspend fun livePost(threadRoot: EventId, draftEventId: EventId): Result<SpiralLivePostMarker?>

    /**
     * The room's events of [eventTypes] (exact types): first those in the cache, then each new one. An event may come again,
     * e.g. once its key arrives, so callers upsert by id. Batches are never dropped.
     * The flow fails with a [ClientException] if the cache can't be read, also later on (seen within seconds). It never completes.
     *
     * Collecting keeps the room's events in memory, so collect only while the room is open.
     */
    fun observe(eventTypes: Set<String>): Flow<List<SpiralObservedEvent>>
}

/**
 * When the host started on a post's write, for its send's bound (the SDK's `SpiralWriteStart`): [startedAt] the write's start (its
 * `apply`), [nowSeconds] the call's time. Both seconds of the touches' monotonic clock (`SystemClock.elapsedRealtime()`), never the wall clock.
 */
data class SpiralWriteStart(val startedAt: Double, val nowSeconds: Double)

enum class SpiralRelationType {
    REFERENCE,
    ANNOTATION,
    REPLACEMENT,
    THREAD,
}

/**
 * @property eventJson the event as in a sync response, decrypted.
 * @property relationsJson in no useful order: sort by `origin_server_ts` first.
 */
data class SpiralEventWithRelations(
    val eventJson: String,
    val relationsJson: List<String>,
)

/**
 * @property eventId the event's id.
 * @property eventType the event's type, as decrypted.
 * @property eventJson the event as in a sync response, decrypted unless [isUnableToDecrypt].
 * @property timestamp `origin_server_ts`. Events don't come in its order.
 * @property origin where the event was seen.
 * @property isUnableToDecrypt whether [eventJson] is the encrypted event, which could not be decrypted.
 */
data class SpiralObservedEvent(
    val eventId: EventId,
    val eventType: String,
    val eventJson: String,
    val timestamp: Long?,
    val origin: SpiralEventOrigin,
    val isUnableToDecrypt: Boolean,
)

enum class SpiralEventOrigin {
    SYNC,
    PAGINATION,

    /** The first snapshot, or an event that has just been decrypted. */
    CACHE,
}
