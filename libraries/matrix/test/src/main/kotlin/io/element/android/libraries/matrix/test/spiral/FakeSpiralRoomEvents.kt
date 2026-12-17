/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral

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
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.simulateLongTask
import kotlinx.coroutines.flow.Flow

class FakeSpiralRoomEvents(
    private val sendRawResult: (String, String, String?) -> Result<EventId> = { _, _, _ -> lambdaError() },
    private val redactLostMoveResult: (EventId) -> Result<Unit> = { lambdaError() },
    private val postEditContentResult: (EventId, SpiralPostContent, String) -> Result<String> = { _, _, _ -> lambdaError() },
    private val postEditCheckResult: (EventId, SpiralPostContent) -> Result<Unit> = { _, _ -> Result.success(Unit) },
    private val ignoreDeviceTrustResult: (Map<UserId, List<DeviceId>>) -> Result<Unit> = { lambdaError() },
    private val withdrawVerificationResult: (List<UserId>) -> Result<Unit> = { lambdaError() },
    private val loadOrFetchEventWithRelationsResult: (EventId, SpiralRelationType?) -> Result<SpiralEventWithRelations> = { _, _ -> lambdaError() },
    private val observeResult: (Set<String>) -> Flow<List<SpiralObservedEvent>> = { lambdaError() },
    private val livePostResult: suspend (EventId, EventId) -> Result<SpiralLivePostMarker?> = { _, _ -> lambdaError() },
) : SpiralRoomEvents {
    /** The [SpiralWriteStart] of every send, in order. */
    val sendStarts: MutableList<SpiralWriteStart?> = java.util.Collections.synchronizedList(mutableListOf())

    /** The `mayHaveSent` of every send, in order. */
    val sendMayHaveSent: MutableList<Boolean> = java.util.Collections.synchronizedList(mutableListOf())

    override suspend fun sendRaw(
        eventType: String,
        contentJson: String,
        transactionId: String?,
        start: SpiralWriteStart?,
        mayHaveSent: Boolean,
    ): Result<EventId> =
        simulateLongTask {
            sendStarts += start
            sendMayHaveSent += mayHaveSent
            sendRawResult(eventType, contentJson, transactionId)
        }

    override suspend fun redactLostMove(eventId: EventId): Result<Unit> = simulateLongTask {
        redactLostMoveResult(eventId)
    }

    override suspend fun postEditContent(eventId: EventId, post: SpiralPostContent, fileJson: String): Result<String> = simulateLongTask {
        postEditContentResult(eventId, post, fileJson)
    }

    override suspend fun postEditCheck(eventId: EventId, post: SpiralPostContent): Result<Unit> = simulateLongTask {
        postEditCheckResult(eventId, post)
    }

    override suspend fun ignoreDeviceTrust(devices: Map<UserId, List<DeviceId>>): Result<Unit> = simulateLongTask {
        ignoreDeviceTrustResult(devices)
    }

    override suspend fun withdrawVerification(userIds: List<UserId>): Result<Unit> = simulateLongTask {
        withdrawVerificationResult(userIds)
    }

    override suspend fun loadOrFetchEventWithRelations(
        eventId: EventId,
        relationType: SpiralRelationType?,
    ): Result<SpiralEventWithRelations> = simulateLongTask {
        loadOrFetchEventWithRelationsResult(eventId, relationType)
    }

    override suspend fun livePost(threadRoot: EventId, draftEventId: EventId): Result<SpiralLivePostMarker?> = simulateLongTask {
        livePostResult(threadRoot, draftEventId)
    }

    override fun observe(eventTypes: Set<String>): Flow<List<SpiralObservedEvent>> = observeResult(eventTypes)
}
