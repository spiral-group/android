/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcCredentials
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcJoinConfiguration
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcMembership
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcSession
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcUpdate
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.simulateLongTask
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

class FakeSpiralRtcSession(
    override val ownIdentity: String = "@alice:server.org:DEVICE",
    private val isJoinedResult: () -> Result<Boolean> = { lambdaError() },
    private val joinResult: (SpiralRtcJoinConfiguration) -> Result<Unit> = { lambdaError() },
    private val leaveResult: () -> Result<Unit> = { lambdaError() },
    private val notificationEventIdResult: () -> Result<EventId?> = { lambdaError() },
    private val updateCallIntentResult: (CallIntent) -> Result<Unit> = { lambdaError() },
    private val updateLanguageResult: (String?) -> Result<Unit> = { lambdaError() },
    private val transportCredentialsResult: () -> Result<SpiralRtcCredentials> = { lambdaError() },
    private val membershipsResult: () -> Result<List<SpiralRtcMembership>> = { lambdaError() },
) : SpiralRtcSession {
    private val channel = Channel<SpiralRtcUpdate>(Channel.UNLIMITED)

    var isClosed = false
        private set

    override val updates: Flow<SpiralRtcUpdate> = channel.receiveAsFlow()

    fun givenUpdate(update: SpiralRtcUpdate) {
        channel.trySend(update)
    }

    override suspend fun isJoined(): Result<Boolean> = simulateLongTask { isJoinedResult() }

    override suspend fun join(configuration: SpiralRtcJoinConfiguration): Result<Unit> = simulateLongTask { joinResult(configuration) }

    override suspend fun leave(): Result<Unit> = simulateLongTask { leaveResult() }

    override suspend fun notificationEventId(): Result<EventId?> = simulateLongTask { notificationEventIdResult() }

    override suspend fun updateCallIntent(callIntent: CallIntent): Result<Unit> = simulateLongTask { updateCallIntentResult(callIntent) }

    override suspend fun updateLanguage(language: String?): Result<Unit> = simulateLongTask { updateLanguageResult(language) }

    override suspend fun transportCredentials(): Result<SpiralRtcCredentials> = simulateLongTask { transportCredentialsResult() }

    override suspend fun memberships(): Result<List<SpiralRtcMembership>> = simulateLongTask { membershipsResult() }

    override fun close() {
        isClosed = true
        channel.close()
    }
}
