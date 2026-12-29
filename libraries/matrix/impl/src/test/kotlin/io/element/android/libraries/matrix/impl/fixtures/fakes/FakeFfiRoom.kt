/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.impl.fixtures.fakes

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustRoomInfo
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.simulateLongTask
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import org.matrix.rustcomponents.sdk.InteractivePostContent
import org.matrix.rustcomponents.sdk.LatestEventValue
import org.matrix.rustcomponents.sdk.MatrixRtcSession
import org.matrix.rustcomponents.sdk.NoHandle
import org.matrix.rustcomponents.sdk.RelationTypeFilter
import org.matrix.rustcomponents.sdk.Room
import org.matrix.rustcomponents.sdk.RoomInfo
import org.matrix.rustcomponents.sdk.RoomInfoListener
import org.matrix.rustcomponents.sdk.RoomMembersIterator
import org.matrix.rustcomponents.sdk.SpiralEventObserver
import org.matrix.rustcomponents.sdk.SpiralEventWithRelations
import org.matrix.rustcomponents.sdk.SpiralLivePostMarker
import org.matrix.rustcomponents.sdk.SpiralRingState
import org.matrix.rustcomponents.sdk.SpiralWriteStart
import org.matrix.rustcomponents.sdk.TaskHandle
import org.matrix.rustcomponents.sdk.ThreadListService
import org.matrix.rustcomponents.sdk.Timeline
import org.matrix.rustcomponents.sdk.TimelineConfiguration
import uniffi.matrix_sdk.RoomMemberRole

class FakeFfiRoom(
    private val roomId: RoomId = A_ROOM_ID,
    private val getMembers: () -> RoomMembersIterator = { lambdaError() },
    private val getMembersNoSync: () -> RoomMembersIterator = { lambdaError() },
    private val leaveLambda: () -> Unit = { lambdaError() },
    private val latestEventLambda: () -> LatestEventValue = { lambdaError() },
    private val suggestedRoleForUserLambda: (String) -> RoomMemberRole = { lambdaError() },
    private val roomInfo: RoomInfo = aRustRoomInfo(id = roomId.value),
    // Required to use subscribeToRoomInfoUpdates, typically the `backgroundScope` of the test.
    private val testScope: CoroutineScope? = null,
    // AGENT-PLATFORM: from here on
    private val inviteUserByIdLambda: (String) -> Unit = { lambdaError() },
    private val timelineWithConfigurationLambda: (TimelineConfiguration) -> Timeline = { lambdaError() },
    private val threadListServiceLambda: () -> ThreadListService = { lambdaError() },
    private val allowStateTypesAtDefaultLevelLambda: (List<String>) -> Boolean = { lambdaError() },
    private val matrixRtcSessionLambda: () -> MatrixRtcSession = { lambdaError() },
    private val sendRawReturningEventIdLambda: (String, String, String?) -> String = { _, _, _ -> lambdaError() },
    private val redactLambda: (String, String?) -> Unit = { _, _ -> lambdaError() },
    // AGENT-PLATFORM: a post's edit as raw content (spiral.29)
    private val spiralPostEditContentLambda: (InteractivePostContent, String, String) -> String = { _, _, _ -> lambdaError() },
    // AGENT-PLATFORM: whether that edit would be refused, before its upload (spiral.34)
    private val spiralPostEditCheckLambda: (InteractivePostContent, String) -> Unit = { _, _ -> lambdaError() },
    private val ignoreDeviceTrustLambda: (Map<String, List<String>>) -> Unit = { lambdaError() },
    private val withdrawVerificationLambda: (List<String>) -> Unit = { lambdaError() },
    private val spiralLoadOrFetchEventWithRelationsLambda: (String, RelationTypeFilter?) -> SpiralEventWithRelations = { _, _ -> lambdaError() },
    private val spiralEventObserverLambda: () -> SpiralEventObserver = { lambdaError() },
    private val spiralPostLivePostLambda: (String, String) -> SpiralLivePostMarker? = { _, _ -> lambdaError() },
    private val canonicalAlias: String? = null, // AGENT-PLATFORM
    private val rawNameLambda: () -> String? = { lambdaError() }, // AGENT-PLATFORM
    private val roomInfoLambda: () -> RoomInfo = { roomInfo }, // AGENT-PLATFORM: a read of the room info can fail
    private val membersNoSyncWait: suspend () -> Unit = {}, // AGENT-PLATFORM: a cached member read still under way
    // AGENT-PLATFORM: a ring's state and its direct decline (26.12.17-spiral.1)
    private val spiralRingStateLambda: (String, ULong, String?) -> SpiralRingState = { _, _, _ -> lambdaError() },
    private val spiralDeclineCallLambda: (String) -> Unit = { lambdaError() },
    // AGENT-PLATFORM: the room-info listener itself, to call it with an equal info too (the flow above drops those)
    private val roomInfoListenerTaker: ((RoomInfoListener) -> Unit)? = null,
) : Room(NoHandle) {
    override fun id(): String {
        return roomId.value
    }

    override fun canonicalAlias(): String? = canonicalAlias // AGENT-PLATFORM

    override fun rawName(): String? = rawNameLambda() // AGENT-PLATFORM

    override suspend fun membersFetchingGlobalProfiles(): RoomMembersIterator {
        return getMembers()
    }

    override suspend fun membersNoSync(): RoomMembersIterator {
        membersNoSyncWait() // AGENT-PLATFORM
        return getMembersNoSync()
    }

    override suspend fun leave() {
        leaveLambda()
    }

    override suspend fun roomInfo(): RoomInfo {
        return roomInfoLambda() // AGENT-PLATFORM
    }

    override suspend fun latestEvent(): LatestEventValue {
        return latestEventLambda()
    }

    override suspend fun suggestedRoleForUser(userId: String): RoomMemberRole {
        return suggestedRoleForUserLambda(userId)
    }

    private val roomInfoUpdatesFlow = MutableStateFlow(roomInfo)
    override fun subscribeToRoomInfoUpdates(listener: RoomInfoListener): TaskHandle {
        // AGENT-PLATFORM: the listener taken as it is
        roomInfoListenerTaker?.let {
            it(listener)
            return FakeFfiTaskHandle()
        }
        testScope ?: error("testScope must be provided to use subscribeToRoomInfoUpdates")
        roomInfoUpdatesFlow
            // Drop the first item to match the SDK's behavior
            .drop(1)
            .onEach { listener.call(it) }
            .launchIn(testScope)
        return FakeFfiTaskHandle()
    }

    fun givenRoomInfoUpdate(newRoomInfo: RoomInfo) {
        roomInfoUpdatesFlow.value = newRoomInfo
    }

    // AGENT-PLATFORM: from here on
    override suspend fun inviteUserById(userId: String) = simulateLongTask { inviteUserByIdLambda(userId) }

    override suspend fun timelineWithConfiguration(configuration: TimelineConfiguration): Timeline = simulateLongTask {
        timelineWithConfigurationLambda(configuration)
    }

    override fun threadListService(): ThreadListService = threadListServiceLambda()

    override suspend fun allowStateTypesAtDefaultLevel(eventTypes: List<String>): Boolean = simulateLongTask {
        allowStateTypesAtDefaultLevelLambda(eventTypes)
    }

    override fun matrixRtcSession(): MatrixRtcSession = matrixRtcSessionLambda()

    /** The start of every raw send, in order. */
    val sendRawStarts = mutableListOf<SpiralWriteStart?>()

    /** The `mayHaveSent` of every raw send, in order. */
    val sendRawMayHaveSent = mutableListOf<Boolean>()

    override suspend fun sendRawReturningEventId(
        eventType: String,
        content: String,
        transactionId: String?,
        start: SpiralWriteStart?,
        mayHaveSent: Boolean,
    ): String =
        simulateLongTask {
            sendRawStarts += start
            sendRawMayHaveSent += mayHaveSent
            sendRawReturningEventIdLambda(eventType, content, transactionId)
        }

    override suspend fun redact(eventId: String, reason: String?) = simulateLongTask { redactLambda(eventId, reason) }

    override suspend fun spiralPostEditContent(post: InteractivePostContent, fileJson: String, eventId: String): String = simulateLongTask {
        spiralPostEditContentLambda(post, fileJson, eventId)
    }

    override suspend fun spiralPostEditCheck(post: InteractivePostContent, eventId: String) = simulateLongTask {
        spiralPostEditCheckLambda(post, eventId)
    }

    override suspend fun ignoreDeviceTrust(devices: Map<String, List<String>>) = simulateLongTask { ignoreDeviceTrustLambda(devices) }

    override suspend fun withdrawVerification(userIds: List<String>) = simulateLongTask { withdrawVerificationLambda(userIds) }

    override suspend fun spiralLoadOrFetchEventWithRelations(eventId: String, filter: RelationTypeFilter?): SpiralEventWithRelations = simulateLongTask {
        spiralLoadOrFetchEventWithRelationsLambda(eventId, filter)
    }

    override suspend fun spiralEventObserver(): SpiralEventObserver = simulateLongTask { spiralEventObserverLambda() }

    override suspend fun spiralPostLivePost(threadRoot: String, draftEventId: String): SpiralLivePostMarker? = simulateLongTask {
        spiralPostLivePostLambda(threadRoot, draftEventId)
    }

    // AGENT-PLATFORM: a ring's state and its direct decline
    override suspend fun spiralRingState(callerUserId: String, ringTs: ULong, ringEventId: String?): SpiralRingState = simulateLongTask {
        spiralRingStateLambda(callerUserId, ringTs, ringEventId)
    }

    override suspend fun spiralDeclineCall(rtcNotificationEventId: String) = simulateLongTask {
        spiralDeclineCallLambda(rtcNotificationEventId)
    }

    override fun close() {
        // No-op
    }
}
