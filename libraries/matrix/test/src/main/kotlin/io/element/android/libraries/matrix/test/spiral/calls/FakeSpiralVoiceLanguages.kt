/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral.calls

import io.element.android.libraries.matrix.api.spiral.calls.SpiralVoiceLanguages
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage
import io.element.android.tests.testutils.lambda.lambdaError

/** Rust's answers as the test gives them; [resolveAsks] holds every resolve asked, in order. */
class FakeSpiralVoiceLanguages(
    private val parseCatalogLambda: (String) -> List<VoiceLanguage>? = { lambdaError() },
    private val resolvedLambda: (ResolveAsk) -> String? = { lambdaError() },
    private val suggestedLambda: (SuggestAsk) -> List<String> = { lambdaError() },
    private val chipCodeLambda: (String) -> String = { lambdaError() },
) : SpiralVoiceLanguages {
    data class ResolveAsk(val chosen: String?, val appLanguage: String, val deviceLanguages: List<String>, val catalog: List<String>)

    data class SuggestAsk(val selected: String?, val preferred: List<String>, val keyboards: List<String>, val catalog: List<String>, val limit: Int)

    val resolveAsks = mutableListOf<ResolveAsk>()

    override fun parseCatalog(body: String): List<VoiceLanguage>? = parseCatalogLambda(body)

    override fun resolved(chosen: String?, appLanguage: String, deviceLanguages: List<String>, catalog: List<String>): String? =
        ResolveAsk(chosen, appLanguage, deviceLanguages, catalog).let { ask ->
            resolveAsks += ask
            resolvedLambda(ask)
        }

    override fun suggested(selected: String?, preferred: List<String>, keyboards: List<String>, catalog: List<String>, limit: Int): List<String> =
        suggestedLambda(SuggestAsk(selected, preferred, keyboards, catalog, limit))

    override fun chipCode(language: String): String = chipCodeLambda(language)
}
