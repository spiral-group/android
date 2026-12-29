/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.language

import android.app.Application
import android.content.res.Configuration
import android.os.LocaleList
import android.view.inputmethod.InputMethodInfo
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.impl.BuildConfig
import io.mockk.every
import io.mockk.mockk
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.Locale

/**
 * The app's language is the one its strings are shown in (iOS's app locale, the input Rust's resolve was made for): a phone in a
 * language the app doesn't ship is shown, and resolved, in the default strings' English. The phone's languages go to Rust as they are.
 */
@RunWith(RobolectricTestRunner::class)
class DeviceLanguagesTest {
    private val shipped = shippedLocales("de,en,en-rUS,in,pt,pt-rBR,uk,zh-rCN,zh-rTW")

    @Test
    fun `a phone language the app has no strings for gives the default strings' language`() {
        assertThat(shownLanguage(listOf(Locale.forLanguageTag("th-TH")), shipped)).isEqualTo("en")
        assertThat(shownLanguage(emptyList(), shipped)).isEqualTo("en")
    }

    @Test
    fun `the first of the person's languages the app ships is shown, as the app ships it`() {
        assertThat(shownLanguage(listOf(Locale.forLanguageTag("uk-UA")), shipped)).isEqualTo("uk")
        assertThat(shownLanguage(listOf(Locale.forLanguageTag("th-TH"), Locale.forLanguageTag("de-AT")), shipped)).isEqualTo("de")
        assertThat(shownLanguage(listOf(Locale.forLanguageTag("pt-BR")), shipped)).isEqualTo("pt-BR")
        assertThat(shownLanguage(listOf(Locale.forLanguageTag("pt-PT")), shipped)).isEqualTo("pt")
        assertThat(shownLanguage(listOf(Locale.forLanguageTag("en-GB")), shipped)).isEqualTo("en")
        assertThat(shownLanguage(listOf(Locale.forLanguageTag("id-ID")), shipped)).isEqualTo(Locale.forLanguageTag("in").toLanguageTag())
    }

    @Test
    fun `Chinese is shown in the script its region writes`() {
        assertThat(shownLanguage(listOf(Locale.forLanguageTag("zh-HK")), shipped)).isEqualTo("zh-TW")
        assertThat(shownLanguage(listOf(Locale.forLanguageTag("zh-Hant")), shipped)).isEqualTo("zh-TW")
        assertThat(shownLanguage(listOf(Locale.forLanguageTag("zh-SG")), shipped)).isEqualTo("zh-CN")
    }

    @Test
    fun `a locale that names its script matches the shipped strings of that script, as Android's resources do`() {
        val withUzbek = shipped + shippedLocales("uz")
        assertThat(shownLanguage(listOf(Locale.forLanguageTag("uz-Latn-UZ")), withUzbek)).isEqualTo("uz")
        assertThat(shownLanguage(listOf(Locale.forLanguageTag("uz-Cyrl-UZ")), withUzbek)).isEqualTo("en")
        // The app ships no Serbian today; Android's plain `sr` strings are Cyrillic, so Latin Serbian falls back while Cyrillic is shown
        assertThat(shownLanguage(listOf(Locale.forLanguageTag("sr-Latn")), shippedLocales(BuildConfig.SHIPPED_LOCALES))).isEqualTo("en")
        val withSerbian = shipped + shippedLocales("sr")
        assertThat(shownLanguage(listOf(Locale.forLanguageTag("sr-Latn")), withSerbian)).isEqualTo("en")
        assertThat(shownLanguage(listOf(Locale.forLanguageTag("sr-Cyrl-RS")), withSerbian)).isEqualTo("sr")
        assertThat(shownLanguage(listOf(Locale.forLanguageTag("sr-RS")), withSerbian)).isEqualTo("sr")
    }

    @Test
    fun `the app's shipped locales are its localeFilters`() {
        assertThat(shippedLocales(BuildConfig.SHIPPED_LOCALES).map { it.toLanguageTag() }).containsAtLeast("en", "en-US", "uk", "zh-TW")
    }

    @Test
    fun `a per-app language changed while the app runs reaches the languages, and the phone's go as Android gives them`() {
        val application = RuntimeEnvironment.getApplication() as Application
        // Robolectric's application starts in en-US, which the app ships
        val languages = AndroidDeviceLanguages(application, shipped, { LocaleList.forLanguageTags("th-TH,und,uk-UA") })
        assertThat(languages.current.value).isEqualTo(PersonLanguages(app = "en-US", device = listOf("th-TH", "und", "uk-UA")))

        application.onConfigurationChanged(configuration("uk-UA"))
        assertThat(languages.current.value.app).isEqualTo("uk")

        application.onConfigurationChanged(configuration("th-TH"))
        assertThat(languages.current.value.app).isEqualTo("en")
    }

    @Test
    fun `the languages of the keyboards turned on are read, blank and doubled ones left out`() {
        val application = RuntimeEnvironment.getApplication() as Application
        val manager = mockk<InputMethodManager>()
        val (gboard, other) = mockk<InputMethodInfo>() to mockk<InputMethodInfo>()
        every { manager.enabledInputMethodList } returns listOf(gboard, other)
        every { manager.getEnabledInputMethodSubtypeList(gboard, true) } returns listOf(subtype("uk"), subtype(""), subtype("en-US"))
        every { manager.getEnabledInputMethodSubtypeList(other, true) } returns listOf(subtype("uk"))
        val languages = AndroidDeviceLanguages(application, shipped, { LocaleList.getEmptyLocaleList() }, manager)
        assertThat(languages.keyboards()).containsExactly("uk", "en-US").inOrder()

        every { manager.enabledInputMethodList } throws SecurityException()
        assertThat(languages.keyboards()).isEmpty()
    }

    private fun subtype(tag: String) = InputMethodSubtype.InputMethodSubtypeBuilder().setLanguageTag(tag).build()

    private fun configuration(tags: String) = Configuration(RuntimeEnvironment.getApplication().resources.configuration).apply {
        setLocales(LocaleList.forLanguageTags(tags))
    }
}
