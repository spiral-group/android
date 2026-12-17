/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.fixtures.fakes

import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.simulateLongTask
import org.matrix.rustcomponents.sdk.MatrixRtcCallIntent
import org.matrix.rustcomponents.sdk.MatrixRtcJoinConfiguration
import org.matrix.rustcomponents.sdk.MatrixRtcMembership
import org.matrix.rustcomponents.sdk.MatrixRtcSession
import org.matrix.rustcomponents.sdk.MatrixRtcSessionListener
import org.matrix.rustcomponents.sdk.MatrixRtcSessionUpdate
import org.matrix.rustcomponents.sdk.MatrixRtcTransportCredentials
import org.matrix.rustcomponents.sdk.NoHandle
import org.matrix.rustcomponents.sdk.TaskHandle

class FakeFfiMatrixRtcSession(
    private val isJoinedResult: () -> Boolean = { lambdaError() },
    private val joinResult: suspend (MatrixRtcJoinConfiguration) -> Unit = { lambdaError() },
    private val leaveResult: suspend () -> Unit = {},
    private val rtcNotificationEventIdResult: () -> String? = { lambdaError() },
    private val updateCallIntentResult: suspend (MatrixRtcCallIntent) -> Unit = { lambdaError() },
    private val updateLanguageResult: suspend (String?) -> Unit = { lambdaError() },
    private val transportCredentialsResult: () -> MatrixRtcTransportCredentials = { lambdaError() },
    private val membershipsResult: () -> List<MatrixRtcMembership> = { lambdaError() },
    private val cancelResult: () -> Unit = {},
    private val destroyResult: () -> Unit = {},
) : MatrixRtcSession(NoHandle) {
    private var listener: MatrixRtcSessionListener? = null

    fun emit(update: MatrixRtcSessionUpdate) = listener!!.onUpdate(update)

    override fun ownIdentity(): String = "@alice:server.org:DEVICE"

    override fun subscribe(listener: MatrixRtcSessionListener): TaskHandle {
        this.listener = listener
        return FakeFfiTaskHandle(cancelResult = cancelResult)
    }

    override suspend fun isJoined(): Boolean = simulateLongTask { isJoinedResult() }

    override suspend fun join(configuration: MatrixRtcJoinConfiguration) = simulateLongTask { joinResult(configuration) }

    override suspend fun leave() = simulateLongTask { leaveResult() }

    override suspend fun rtcNotificationEventId(): String? = simulateLongTask { rtcNotificationEventIdResult() }

    override suspend fun updateCallIntent(callIntent: MatrixRtcCallIntent) = simulateLongTask { updateCallIntentResult(callIntent) }

    override suspend fun updateLanguage(language: String?) = simulateLongTask { updateLanguageResult(language) }

    override suspend fun transportCredentials(): MatrixRtcTransportCredentials = simulateLongTask { transportCredentialsResult() }

    override suspend fun memberships(): List<MatrixRtcMembership> = simulateLongTask { membershipsResult() }

    override fun destroy() = destroyResult()
}
