/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.language

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralVoiceLanguages
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The first wait before a failed catalog read is tried again, doubled after each failure up to [CATALOG_RETRY_MAX]. */
val CATALOG_RETRY_FIRST: Duration = 30.seconds
val CATALOG_RETRY_MAX: Duration = 5.minutes

/** How many languages a list puts first; the menu shows the first [SUGGESTED_IN_MENU] of them (W8 § 3.4). */
const val SUGGESTED_LANGUAGES = 5
const val SUGGESTED_IN_MENU = 4

/** The person's language as a call has it. */
data class CallLanguage(
    /** The catalog code to publish; null when Rust resolves none. */
    val code: String?,
    /** They picked it themselves, «as on the phone» included. */
    val isChosen: Boolean,
    /** How often they picked one since the app started: a pick is told from a code that moved with the catalog or the phone's languages. */
    val picks: Int,
)

/** What a list of languages offers. */
data class LanguageOffer(
    /** The voice catalog's, in its own order. */
    val languages: List<VoiceLanguage>,
    /** The codes put first, at most [SUGGESTED_LANGUAGES]. */
    val suggested: List<String>,
    /** The person's language now. */
    val selected: String?,
    /** What «as on the phone» comes to. */
    val phone: String?,
)

/**
 * The person's language in a call, published with the membership (W8 § 3.2 and 3.5, ADR-0094 A.1 and D1): Rust's resolve over the
 * language they picked, the voice catalog and the app's and phone's languages. Only a catalog code is ever handed on; when Rust resolves
 * none, none is.
 */
interface CallLanguages {
    /** The language the app shows, as a tag: what stands for the person's language while no code does. Not a code: never published. */
    fun appLanguage(): String

    /** The language to join with, from the kept catalog however old; its code is null when none was ever read, or Rust resolves none. */
    suspend fun atJoin(): CallLanguage

    /**
     * The language, and each new one for as long as it is collected: once [sessionId] has read a catalog older than a day or missing (a
     * failed read is tried again, the kept catalog serving meanwhile), whenever the person picks, and whenever the app's or the phone's
     * language changes. A null code when Rust resolves none: what was published is taken back, never replaced by a raw locale.
     */
    fun follow(sessionId: SessionId): Flow<CallLanguage>

    /** What the lists offer; null while no catalog was ever read. */
    val offer: Flow<LanguageOffer?>

    /** [offer] of a list where [selected] is picked instead of the person's own language: a chat's call translation. */
    fun offer(selected: String): Flow<LanguageOffer?>

    /** Reads the catalog if a read is owed; whether there is one now. */
    suspend fun load(sessionId: SessionId): Boolean

    /** The person picked [code] of [offer]. The phone's own means «as on the phone», so that it follows the phone from then on. */
    suspend fun pick(code: String)

    /** [language] as the button and the badges show it: `uk` is «UA». */
    fun chipCode(language: String): String
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultCallLanguages(
    private val catalog: VoiceLanguageCatalog,
    private val rules: SpiralVoiceLanguages,
    private val languages: DeviceLanguages,
    private val store: MyLanguageStore,
    private val dispatchers: CoroutineDispatchers,
) : CallLanguages {
    private data class Picked(val language: String?, val isPicked: Boolean, val picks: Int)

    /** Null until read from the device. */
    private val known = MutableStateFlow<List<VoiceLanguage>?>(null)
    private val picked = MutableStateFlow<Picked?>(null)

    override fun appLanguage(): String = languages.current.value.app

    override suspend fun atJoin(): CallLanguage {
        readKept()
        return language(known.value, picked.filterNotNull().first(), languages.current.value)
    }

    override fun follow(sessionId: SessionId): Flow<CallLanguage> = channelFlow {
        readKept()
        launch {
            var wait = CATALOG_RETRY_FIRST
            while (read(sessionId).isReadFailed) {
                delay(wait)
                wait = minOf(wait * 2, CATALOG_RETRY_MAX)
            }
        }
        combine(known, picked.filterNotNull(), languages.current, ::language)
            .distinctUntilChanged()
            .collect { send(it) }
    }

    override val offer: Flow<LanguageOffer?> = offers { picked, person, codes -> resolve(picked.language, person, codes) }

    override fun offer(selected: String): Flow<LanguageOffer?> = offers { _, _, _ -> selected }

    private fun offers(
        selected: (Picked, PersonLanguages, codes: List<String>) -> String?,
    ): Flow<LanguageOffer?> = combine(known, picked.filterNotNull(), languages.current) { languages, picked, person ->
        if (languages == null) return@combine null
        val codes = languages.map { it.code }
        val selected = selected(picked, person, codes)
        LanguageOffer(
            languages = languages,
            suggested = rules.suggested(selected, person.device, this.languages.keyboards(), codes, SUGGESTED_LANGUAGES),
            selected = selected,
            phone = resolve(chosen = null, person, codes),
        )
    }
        // The keyboards are asked of another process
        .flowOn(dispatchers.io)
        .onStart { readKept() }

    override suspend fun load(sessionId: SessionId): Boolean = read(sessionId).languages != null

    override suspend fun pick(code: String) {
        readKept()
        val phone = known.value?.let { resolve(chosen = null, languages.current.value, it.map { language -> language.code }) }
        val language = code.takeIf { it != phone }
        // The calls and the lists have it at once; the device after them
        picked.update { Picked(language, isPicked = true, picks = (it?.picks ?: 0) + 1) }
        withContext(NonCancellable) { store.keep(PickedLanguage(language, isPicked = true)) }
    }

    override fun chipCode(language: String): String = rules.chipCode(language)

    /** What the device keeps, read once; a pick or a catalog that came meanwhile is newer and stays. */
    private suspend fun readKept() {
        if (known.value == null) catalog.kept()?.let { kept -> known.compareAndSet(null, kept) }
        if (picked.value == null) store.read().let { kept -> picked.compareAndSet(null, Picked(kept.language, kept.isPicked, picks = 0)) }
    }

    private suspend fun read(sessionId: SessionId): CatalogLoad =
        catalog.load(sessionId).also { load -> load.languages?.let { known.value = it } }

    private fun language(catalog: List<VoiceLanguage>?, picked: Picked, person: PersonLanguages) = CallLanguage(
        code = catalog?.let { resolve(picked.language, person, it.map { language -> language.code }) },
        isChosen = picked.isPicked,
        picks = picked.picks,
    )

    private fun resolve(chosen: String?, person: PersonLanguages, catalog: List<String>): String? =
        rules.resolved(chosen = chosen, appLanguage = person.app, deviceLanguages = person.device, catalog = catalog)
}
