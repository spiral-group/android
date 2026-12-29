/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.language

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralVoiceLanguages
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralVoiceLanguages.ResolveAsk
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.util.concurrent.Executors

private val UK = VoiceLanguage("uk", "Ukrainian")
private val EN = VoiceLanguage("en", "English")

/**
 * The person's language in a call (W8 § 3.2, 3.5): Rust resolves it over the catalog and the app's and phone's languages, and only its
 * code is handed on; a catalog that can't be read publishes nothing and is read again later.
 */
class CallLanguagesTest {
    private val person = MutableStateFlow(PersonLanguages(app = "uk-UA", device = listOf("en-GB", "uk-UA")))

    /** Rust, as the test gives it: the app's language's base, when the catalog has it. */
    private val rules = FakeSpiralVoiceLanguages(resolvedLambda = { ask -> ask.appLanguage.substringBefore('-').takeIf { it in ask.catalog } })

    @Test
    fun `the join's language is Rust's resolve of the kept catalog, «as on the phone», with the app's and the phone's languages`() = runTest {
        val languages = languages(FakeVoiceLanguageCatalog(kept = listOf(UK, EN)))
        assertThat(languages.atJoin()).isEqualTo(aCallLanguage("uk"))
        assertThat(rules.resolveAsks).containsExactly(ResolveAsk(null, "uk-UA", listOf("en-GB", "uk-UA"), listOf("uk", "en")))
    }

    @Test
    fun `with no catalog ever read the join publishes nothing, and Rust isn't asked`() = runTest {
        assertThat(languages(FakeVoiceLanguageCatalog(kept = null)).atJoin().code).isNull()
        assertThat(rules.resolveAsks).isEmpty()
    }

    @Test
    fun `a language Rust resolves to none publishes nothing, never the raw locale`() = runTest {
        person.value = PersonLanguages(app = "tlh", device = listOf("tlh"))
        val languages = languages(FakeVoiceLanguageCatalog(kept = listOf(UK, EN)))
        assertThat(languages.atJoin().code).isNull()
        val codes = collect(languages)
        runCurrent()
        assertThat(codes).containsExactly(null)
    }

    @Test
    fun `a change to a language Rust can't resolve during a call takes the published one back, once`() = runTest {
        val codes = collect(languages(FakeVoiceLanguageCatalog(kept = listOf(UK, EN))))
        runCurrent()
        person.value = PersonLanguages(app = "tlh", device = listOf("tlh"))
        runCurrent()
        person.value = PersonLanguages(app = "tlh-Latn", device = emptyList())
        runCurrent()
        assertThat(codes).containsExactly("uk", null).inOrder()
    }

    @Test
    fun `no catalog and a failed read give nothing, then the read again later, and its code`() = runTest {
        val catalog = FakeVoiceLanguageCatalog(kept = null, loads = mutableListOf(CatalogLoad(null, isReadFailed = true), CatalogLoad(listOf(EN, UK), false)))
        val codes = collect(languages(catalog))
        runCurrent()
        assertThat(codes).containsExactly(null)
        assertThat(catalog.loadCount).isEqualTo(1)

        advanceTimeBy(CATALOG_RETRY_FIRST.inWholeMilliseconds + 1)
        assertThat(catalog.loadCount).isEqualTo(2)
        assertThat(codes).containsExactly(null, "uk").inOrder()
    }

    @Test
    fun `failed reads wait longer each time, up to the most`() = runTest {
        val catalog = FakeVoiceLanguageCatalog(kept = null, loads = MutableList(20) { CatalogLoad(null, isReadFailed = true) })
        collect(languages(catalog))
        runCurrent()
        advanceTimeBy((CATALOG_RETRY_FIRST + CATALOG_RETRY_FIRST * 2).inWholeMilliseconds + 1)
        assertThat(catalog.loadCount).isEqualTo(3)
        advanceTimeBy(CATALOG_RETRY_MAX.inWholeMilliseconds * 3)
        assertThat(catalog.loadCount).isEqualTo(6)
    }

    @Test
    fun `a stale catalog serves while its read fails, and isn't swapped for nothing`() = runTest {
        val catalog = FakeVoiceLanguageCatalog(kept = listOf(UK), loads = mutableListOf(CatalogLoad(listOf(UK), isReadFailed = true)))
        val codes = collect(languages(catalog))
        runCurrent()
        assertThat(codes).containsExactly("uk")
    }

    @Test
    fun `the app's language changed in a call gives its code once, and the same code again gives nothing`() = runTest {
        val codes = collect(languages(FakeVoiceLanguageCatalog(kept = listOf(UK, EN))))
        runCurrent()
        person.value = PersonLanguages(app = "en-US", device = listOf("uk-UA"))
        runCurrent()
        person.value = PersonLanguages(app = "en-GB", device = listOf("uk-UA"))
        runCurrent()
        assertThat(codes).containsExactly("uk", "en").inOrder()
    }

    @Test
    fun `a catalog read during the call gives its code`() = runTest {
        val catalog = FakeVoiceLanguageCatalog(kept = listOf(EN), loads = mutableListOf(CatalogLoad(listOf(EN, UK), isReadFailed = false)))
        val codes = collect(languages(catalog))
        runCurrent()
        assertThat(codes.last()).isEqualTo("uk")
        assertThat(catalog.loadCount).isEqualTo(1)
    }

    // region The person's own pick (W8 § 3.2)

    @Test
    fun `a pick is the calls' at once and the device's, over the app's language, and a new process has it`() = runTest {
        val store = InMemoryMyLanguageStore()
        val languages = languages(FakeVoiceLanguageCatalog(kept = listOf(UK, EN)), store, chosenRules)
        val seen = mutableListOf<CallLanguage>()
        backgroundScope.launch { languages.follow(A_SESSION_ID).collect { seen += it } }
        runCurrent()
        languages.pick("en")
        runCurrent()
        assertThat(seen).containsExactly(CallLanguage("uk", isChosen = false, picks = 0), CallLanguage("en", isChosen = true, picks = 1)).inOrder()
        assertThat(store.kept).isEqualTo(PickedLanguage("en", isPicked = true))

        val later = languages(FakeVoiceLanguageCatalog(kept = listOf(UK, EN)), store, chosenRules)
        assertThat(later.atJoin()).isEqualTo(CallLanguage("en", isChosen = true, picks = 0))
    }

    @Test
    fun `picking the phone's language is «as on the phone», chosen, and follows the phone from then on`() = runTest {
        val store = InMemoryMyLanguageStore(PickedLanguage("en", isPicked = true))
        val languages = languages(FakeVoiceLanguageCatalog(kept = listOf(UK, EN)), store, chosenRules)
        languages.pick("uk")
        assertThat(store.kept).isEqualTo(PickedLanguage(null, isPicked = true))
        assertThat(languages.atJoin()).isEqualTo(CallLanguage("uk", isChosen = true, picks = 1))
        person.value = PersonLanguages(app = "en-GB", device = emptyList())
        assertThat(languages.atJoin().code).isEqualTo("en")
    }

    @Test
    fun `the same language picked again is a pick, so the capsule needn't ask any more`() = runTest {
        val languages = languages(FakeVoiceLanguageCatalog(kept = listOf(UK, EN)), rules = chosenRules)
        languages.pick("uk")
        assertThat(languages.atJoin().isChosen).isTrue()
    }

    @Test
    fun `the lists offer the catalog, Rust's suggestions of the selected, the phone's and the keyboards', and the phone's own`() = runTest {
        val languages = languages(FakeVoiceLanguageCatalog(kept = listOf(UK, EN)), InMemoryMyLanguageStore(PickedLanguage("en", isPicked = true)), chosenRules)
        val offer = checkNotNull(languages.offer.first())
        assertThat(offer.languages).containsExactly(UK, EN).inOrder()
        assertThat(offer.selected).isEqualTo("en")
        assertThat(offer.phone).isEqualTo("uk")
        assertThat(offer.suggested).containsExactly("en", "en-GB", "uk-UA", "pl", "5").inOrder()
    }

    @Test
    fun `a list for a chat's own language asks Rust with that one picked, and the person's stays theirs`() = runTest {
        val languages = languages(FakeVoiceLanguageCatalog(kept = listOf(UK, EN)), InMemoryMyLanguageStore(PickedLanguage("uk", isPicked = true)), chosenRules)
        val offer = checkNotNull(languages.offer("en").first())
        assertThat(offer.selected).isEqualTo("en")
        assertThat(offer.suggested.first()).isEqualTo("en")
        assertThat(languages.offer.first()?.selected).isEqualTo("uk")
    }

    @Test
    fun `with no catalog there is nothing to offer, until a read brings one`() = runTest {
        val catalog = FakeVoiceLanguageCatalog(kept = null, loads = mutableListOf(CatalogLoad(null, isReadFailed = true), CatalogLoad(listOf(EN), false)))
        val languages = languages(catalog, rules = chosenRules)
        val offers = mutableListOf<LanguageOffer?>()
        backgroundScope.launch { languages.offer.collect { offers += it } }
        runCurrent()
        assertThat(languages.load(A_SESSION_ID)).isFalse()
        runCurrent()
        assertThat(offers).containsExactly(null)
        assertThat(languages.load(A_SESSION_ID)).isTrue()
        runCurrent()
        assertThat(offers.last()?.languages).containsExactly(EN)
    }

    // Review (B9): reading them asks another process
    @Test
    fun `the keyboards are read off the thread that shows the list`() = runTest {
        val io = Executors.newSingleThreadExecutor { Thread(it, "io") }.asCoroutineDispatcher()
        val languages = languages(
            FakeVoiceLanguageCatalog(kept = listOf(UK, EN)),
            rules = chosenRules,
            dispatchers = testCoroutineDispatchers().copy(io = io),
        )
        checkNotNull(languages.offer.filterNotNull().first())
        io.close()
        assertThat(keyboardThreads.toSet().map { it.substringBefore(' ') }).containsExactly("io")
    }

    // endregion

    private val keyboardThreads = mutableListOf<String>()

    /** Rust, as the test gives it: the pick, else the app's language's base; and what it was asked to suggest from, in a row. */
    private val chosenRules = FakeSpiralVoiceLanguages(
        resolvedLambda = { ask -> ask.chosen ?: ask.appLanguage.substringBefore('-').takeIf { it in ask.catalog } },
        suggestedLambda = { ask -> listOfNotNull(ask.selected) + ask.preferred + ask.keyboards + "${ask.limit}" },
    )

    private fun TestScope.languages(
        catalog: VoiceLanguageCatalog,
        store: MyLanguageStore = InMemoryMyLanguageStore(),
        rules: FakeSpiralVoiceLanguages = this@CallLanguagesTest.rules,
        dispatchers: CoroutineDispatchers = testCoroutineDispatchers(),
    ) = DefaultCallLanguages(
        catalog,
        rules,
        object : DeviceLanguages {
            override val current = person

            override fun keyboards() = listOf("pl").also { keyboardThreads += Thread.currentThread().name }
        },
        store,
        dispatchers,
    )

    private class InMemoryMyLanguageStore(var kept: PickedLanguage = PickedLanguage(null, isPicked = false)) : MyLanguageStore {
        override suspend fun read() = kept

        override suspend fun keep(picked: PickedLanguage) {
            kept = picked
        }
    }

    private fun TestScope.collect(languages: CallLanguages): List<String?> {
        val codes = mutableListOf<String?>()
        backgroundScope.launch { languages.follow(A_SESSION_ID).collect { codes += it.code } }
        return codes
    }

    private class FakeVoiceLanguageCatalog(
        private var kept: List<VoiceLanguage>?,
        private val loads: MutableList<CatalogLoad> = mutableListOf(),
    ) : VoiceLanguageCatalog {
        var loadCount = 0

        override suspend fun kept() = kept

        override suspend fun load(sessionId: SessionId): CatalogLoad {
            loadCount++
            val load = loads.removeFirstOrNull() ?: CatalogLoad(kept, isReadFailed = false)
            load.languages?.let { kept = it }
            return load
        }
    }
}
