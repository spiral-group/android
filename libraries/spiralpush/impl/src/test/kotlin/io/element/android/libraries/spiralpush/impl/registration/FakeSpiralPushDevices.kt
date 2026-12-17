/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.registration

import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.SessionId

class FakeSpiralPushDevices(
    private val setPushKeyResult: (MatrixClient, String?) -> Unit = { _, _ -> },
    private val removePushKeyResult: (MatrixClient, String) -> Unit = { _, _ -> },
    private val reconcileResult: (MatrixClient) -> Unit = {},
    private val reconcileOnceResult: (MatrixClient) -> SpiralPushDevices.Outcome = { SpiralPushDevices.Outcome.Done },
    private val laterResult: (SessionId) -> Unit = {},
    private val endSessionResult: (MatrixClient) -> Unit = {},
    private val sessionStaysResult: (SessionId) -> Unit = {},
    private val isSigningOutResult: (SessionId) -> Boolean = { false },
) : SpiralPushDevices {
    override suspend fun setPushKey(matrixClient: MatrixClient, pushKey: String?) = setPushKeyResult(matrixClient, pushKey)

    override suspend fun removePushKey(matrixClient: MatrixClient, pushKey: String) = removePushKeyResult(matrixClient, pushKey)

    override suspend fun reconcile(matrixClient: MatrixClient) = reconcileResult(matrixClient)

    override suspend fun reconcileOnce(matrixClient: MatrixClient): SpiralPushDevices.Outcome = reconcileOnceResult(matrixClient)

    override suspend fun later(sessionId: SessionId) = laterResult(sessionId)

    override suspend fun endSession(matrixClient: MatrixClient) = endSessionResult(matrixClient)

    override fun sessionStays(sessionId: SessionId) = sessionStaysResult(sessionId)

    override fun isSigningOut(sessionId: SessionId): Boolean = isSigningOutResult(sessionId)
}
