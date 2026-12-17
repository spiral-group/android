/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral

import io.element.android.libraries.matrix.api.spiral.profile.SpiralProfileFieldsService
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.simulateLongTask

class FakeSpiralProfileFieldsService(
    private val canSetResult: (String) -> Result<Boolean> = { lambdaError() },
    private val getResult: (String) -> Result<String?> = { lambdaError() },
    private val setResult: (String, String) -> Result<Unit> = { _, _ -> lambdaError() },
    private val deleteResult: (String) -> Result<Unit> = { lambdaError() },
) : SpiralProfileFieldsService {
    override suspend fun canSet(field: String): Result<Boolean> = simulateLongTask { canSetResult(field) }

    override suspend fun get(field: String): Result<String?> = simulateLongTask { getResult(field) }

    override suspend fun set(field: String, value: String): Result<Unit> = simulateLongTask { setResult(field, value) }

    override suspend fun delete(field: String): Result<Unit> = simulateLongTask { deleteResult(field) }
}
