/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.events

import io.element.android.libraries.core.extensions.mapFailure
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.events.SpiralEventWithRelations
import io.element.android.libraries.matrix.api.spiral.events.SpiralObservedEvent
import io.element.android.libraries.matrix.api.spiral.events.SpiralRelationType
import io.element.android.libraries.matrix.api.spiral.events.SpiralRoomEvents
import io.element.android.libraries.matrix.api.spiral.events.SpiralWriteStart
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostMarker
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostEditException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostEditRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralThreadReadException
import io.element.android.libraries.matrix.impl.exception.mapClientException
import io.element.android.libraries.matrix.impl.util.cancelAndDestroy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.InteractivePostContent
import org.matrix.rustcomponents.sdk.Room
import org.matrix.rustcomponents.sdk.SpiralEventListener
import org.matrix.rustcomponents.sdk.spiralLostWriteRedactionReason
import org.matrix.rustcomponents.sdk.use
import kotlin.time.Duration.Companion.seconds
import org.matrix.rustcomponents.sdk.SpiralObservedEvent as RustSpiralObservedEvent
import org.matrix.rustcomponents.sdk.SpiralPostEditRefusal as RustSpiralPostEditRefusal
import org.matrix.rustcomponents.sdk.SpiralThreadReadException as RustSpiralThreadReadException
import org.matrix.rustcomponents.sdk.SpiralWriteStart as RustSpiralWriteStart

internal val OBSERVER_CHECK_INTERVAL = 5.seconds

class RustSpiralRoomEvents(
    private val room: Room,
    private val dispatcher: CoroutineDispatcher,
    // The SDK's own, read on a device by SpiralAppStateVectorsTest; a parameter so a JVM test, which has no SDK library, can see it passed
    private val lostWriteReason: () -> String = ::spiralLostWriteRedactionReason,
) : SpiralRoomEvents {
    override suspend fun sendRaw(
        eventType: String,
        contentJson: String,
        transactionId: String?,
        start: SpiralWriteStart?,
        mayHaveSent: Boolean,
    ): Result<EventId> = withContext(dispatcher) {
        runCatchingExceptions {
            val ffiStart = start?.let { RustSpiralWriteStart(startedAt = it.startedAt, nowS = it.nowSeconds) }
            EventId(room.sendRawReturningEventId(eventType, contentJson, transactionId, ffiStart, mayHaveSent))
        }.mapFailure { it.mapRawSendException() }
    }

    override suspend fun postEditContent(eventId: EventId, post: SpiralPostContent, fileJson: String): Result<String> = withContext(dispatcher) {
        runCatchingExceptions {
            room.spiralPostEditContent(post.toFfi(fileJson), fileJson, eventId.value)
        }.mapFailure { (it as? RustSpiralPostEditRefusal)?.map() ?: it.mapClientException() }
    }

    override suspend fun postEditCheck(eventId: EventId, post: SpiralPostContent): Result<Unit> = withContext(dispatcher) {
        runCatchingExceptions {
            room.spiralPostEditCheck(post.toFfi(fileJson = null), eventId.value)
        }.mapFailure { (it as? RustSpiralPostEditRefusal)?.map() ?: it.mapClientException() }
    }

    override suspend fun redactLostMove(eventId: EventId): Result<Unit> = withContext(dispatcher) {
        runCatchingExceptions { room.redact(eventId.value, lostWriteReason()) }.mapFailure { it.mapClientException() }
    }

    override suspend fun ignoreDeviceTrust(devices: Map<UserId, List<DeviceId>>): Result<Unit> = withContext(dispatcher) {
        runCatchingExceptions {
            room.ignoreDeviceTrust(
                devices.entries.associate { (userId, deviceIds) -> userId.value to deviceIds.map { it.value } }
            )
        }.mapFailure { it.mapClientException() }
    }

    override suspend fun withdrawVerification(userIds: List<UserId>): Result<Unit> = withContext(dispatcher) {
        runCatchingExceptions {
            room.withdrawVerification(userIds.map { it.value })
        }.mapFailure { it.mapClientException() }
    }

    override suspend fun loadOrFetchEventWithRelations(
        eventId: EventId,
        relationType: SpiralRelationType?,
    ): Result<SpiralEventWithRelations> = withContext(dispatcher) {
        runCatchingExceptions {
            room.spiralLoadOrFetchEventWithRelations(eventId.value, relationType?.map()).map()
        }.mapFailure { it.mapClientException() }
    }

    override suspend fun livePost(threadRoot: EventId, draftEventId: EventId): Result<SpiralLivePostMarker?> = withContext(dispatcher) {
        runCatchingExceptions {
            room.spiralPostLivePost(threadRoot.value, draftEventId.value)?.let { SpiralLivePostMarker(it.roomId, it.eventId, it.roomName) }
        }.mapFailure { (it as? RustSpiralThreadReadException)?.map() ?: it.mapClientException() }
    }

    override fun observe(eventTypes: Set<String>): Flow<List<SpiralObservedEvent>> = callbackFlow {
        val listener = object : SpiralEventListener {
            override fun onEvents(events: List<RustSpiralObservedEvent>) {
                trySend(events.map { it.map() })
            }
        }
        // Not mxCallbackFlow: it swallows a failed subscription, and a post would then miss its actions in silence.
        try {
            room.spiralEventObserver().use { observer ->
                val taskHandle = observer.subscribe(eventTypes.toList(), listener)
                try {
                    // The Rust task stops when it can't read the cache any more, and says it in no other way
                    while (!taskHandle.isFinished()) delay(OBSERVER_CHECK_INTERVAL)
                    error("The event observer stopped")
                } finally {
                    taskHandle.cancelAndDestroy()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw e.mapClientException()
        }
    }
        // The listener must never lose a batch to a slow collector
        .buffer(Channel.UNLIMITED)
        .flowOn(dispatcher)
}

// The kind alone: `Unavailable`'s words are the server's and may name the room, so they go nowhere
private fun RustSpiralThreadReadException.map(): SpiralThreadReadException = when (this) {
    is RustSpiralThreadReadException.Unavailable -> SpiralThreadReadException.Unavailable()
    is RustSpiralThreadReadException.Undecryptable -> SpiralThreadReadException.Undecryptable()
    is RustSpiralThreadReadException.Incomplete -> SpiralThreadReadException.Incomplete()
    is RustSpiralThreadReadException.TooLong -> SpiralThreadReadException.TooLong()
}

private fun SpiralPostContent.toFfi(fileJson: String?) = InteractivePostContent(
    body = body,
    appId = appId,
    runtime = runtime,
    title = title,
    aspect = aspect,
    stateChannel = stateChannel,
    sha256 = sha256,
    url = null,
    fileJson = fileJson,
)

// The kind alone, as the SDK names it
private fun RustSpiralPostEditRefusal.map(): SpiralPostEditException = SpiralPostEditException(
    when (this) {
        is RustSpiralPostEditRefusal.InvalidEventId -> SpiralPostEditRefusal.InvalidEventId
        is RustSpiralPostEditRefusal.NotAPost -> SpiralPostEditRefusal.NotAPost
        is RustSpiralPostEditRefusal.TooLarge -> SpiralPostEditRefusal.TooLarge
        is RustSpiralPostEditRefusal.NotFound -> SpiralPostEditRefusal.NotFound
        is RustSpiralPostEditRefusal.ReadFailed -> SpiralPostEditRefusal.ReadFailed
        is RustSpiralPostEditRefusal.NotAuthor -> SpiralPostEditRefusal.NotAuthor
        is RustSpiralPostEditRefusal.Redacted -> SpiralPostEditRefusal.Redacted
        is RustSpiralPostEditRefusal.NotEditable -> SpiralPostEditRefusal.NotEditable
    }
)
