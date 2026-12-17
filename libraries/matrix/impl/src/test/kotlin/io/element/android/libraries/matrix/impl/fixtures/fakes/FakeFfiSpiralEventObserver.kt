/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.fixtures.fakes

import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.simulateLongTask
import org.matrix.rustcomponents.sdk.NoHandle
import org.matrix.rustcomponents.sdk.SpiralEventListener
import org.matrix.rustcomponents.sdk.SpiralEventObserver
import org.matrix.rustcomponents.sdk.TaskHandle

class FakeFfiSpiralEventObserver(
    private val subscribeResult: (List<String>, SpiralEventListener) -> TaskHandle = { _, _ -> lambdaError() },
    private val destroyResult: () -> Unit = {},
) : SpiralEventObserver(NoHandle) {
    override suspend fun subscribe(eventTypes: List<String>, listener: SpiralEventListener): TaskHandle = simulateLongTask {
        subscribeResult(eventTypes, listener)
    }

    override fun destroy() = destroyResult()
}
