/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.aiconsent.test

import io.element.android.features.aiconsent.api.AiConsent
import io.element.android.features.aiconsent.api.AiConsentRead
import io.element.android.features.aiconsent.api.AiConsentRequirement
import io.element.android.features.aiconsent.api.AiConsentService
import io.element.android.tests.testutils.lambda.lambdaError
import kotlinx.coroutines.flow.MutableStateFlow

class FakeAiConsentService(
    initialRequirement: AiConsentRequirement = AiConsentRequirement.Unknown,
    initialValue: AiConsent? = null,
    private val setResult: suspend (Boolean) -> Result<Unit> = { lambdaError() },
    private val refreshResult: suspend () -> AiConsentRead = { lambdaError() },
) : AiConsentService {
    override val requirement = MutableStateFlow(initialRequirement)
    override val value = MutableStateFlow(initialValue)

    override suspend fun set(granted: Boolean): Result<Unit> = setResult(granted)

    override suspend fun refresh(): AiConsentRead = refreshResult()
}
