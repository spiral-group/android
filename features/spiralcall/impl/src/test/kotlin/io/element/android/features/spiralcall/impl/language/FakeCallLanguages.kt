/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.language

import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map

/** By default a person whose language is never known. */
class FakeCallLanguages(
    private val join: CallLanguage = aCallLanguage(null),
    private val follow: (SessionId) -> Flow<CallLanguage> = { emptyFlow() },
    private val load: suspend () -> Boolean = { false },
) : CallLanguages {
    override val offer = MutableStateFlow<LanguageOffer?>(null)
    val picked = mutableListOf<String>()

    override fun offer(selected: String): Flow<LanguageOffer?> = offer.map { it?.copy(selected = selected) }

    override fun appLanguage() = "uk-UA"

    override suspend fun atJoin() = join

    override fun follow(sessionId: SessionId) = follow.invoke(sessionId)

    override suspend fun load(sessionId: SessionId) = load.invoke()

    override suspend fun pick(code: String) {
        picked += code
    }

    override fun chipCode(language: String) = if (language == "uk") "UA" else language.uppercase()
}

fun aCallLanguage(code: String?, isChosen: Boolean = false, picks: Int = 0) = CallLanguage(code, isChosen, picks)

fun aLanguageOffer(selected: String? = "uk", phone: String? = "en") = LanguageOffer(
    languages = listOf("en" to "English", "pl" to "Polish", "de" to "German", "uk" to "Ukrainian", "fr" to "French", "qqx" to "Newspeak")
        .map { (code, name) -> VoiceLanguage(code, name) },
    suggested = listOf("uk", "en", "pl", "de", "fr"),
    selected = selected,
    phone = phone,
)
