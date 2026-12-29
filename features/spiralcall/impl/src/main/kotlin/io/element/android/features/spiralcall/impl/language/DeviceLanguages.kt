/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.language

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.icu.util.ULocale
import android.os.LocaleList
import android.view.inputmethod.InputMethodManager
import androidx.core.content.getSystemService
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralcall.impl.BuildConfig
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import java.util.Locale

/** The languages a person's language is resolved from (W8 § 3.2), as BCP 47 tags (`Locale.toLanguageTag()`, never `getLanguage()`). */
data class PersonLanguages(
    /** The language the app's strings are shown in (iOS's app locale): one the app ships, else [DEFAULT_STRINGS_LANGUAGE]. */
    val app: String,
    /** The phone's own languages, most wanted first, as Android gives them: Rust reads them, nothing is left out here. */
    val device: List<String>,
)

/** The language of the app's default strings (`values/`): what a phone in a language the app doesn't ship is shown. */
const val DEFAULT_STRINGS_LANGUAGE = "en"

/** The app's and the phone's languages now, and each change of them while the app runs (a per-app language set in Settings). */
interface DeviceLanguages {
    val current: StateFlow<PersonLanguages>

    /**
     * The languages of the keyboards the person turned on, as tags; read when a list shows and kept on the device. Android may leave out a
     * keyboard this app doesn't see, whose languages then aren't suggested.
     */
    fun keyboards(): List<String>
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidDeviceLanguages(
    context: Context,
    private val shipped: List<Locale>,
    private val systemLocales: () -> LocaleList,
    private val inputMethods: InputMethodManager? = context.getSystemService(),
) : DeviceLanguages {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        context = context,
        shipped = shippedLocales(BuildConfig.SHIPPED_LOCALES),
        systemLocales = { Resources.getSystem().configuration.locales },
    )

    private val state = MutableStateFlow(read(context.resources.configuration))
    override val current: StateFlow<PersonLanguages> = state.asStateFlow()

    override fun keyboards(): List<String> = runCatchingExceptions {
        inputMethods?.run { enabledInputMethodList.flatMap { getEnabledInputMethodSubtypeList(it, true) } }
            .orEmpty()
            .map { it.languageTag }
            .filter { it.isNotBlank() }
            .distinct()
    }.onFailure { Timber.w("The keyboards' languages couldn't be read: %s", it.javaClass.simpleName) }.getOrDefault(emptyList())

    init {
        // A per-app language changed in Settings reaches the process as a configuration change; the process keeps running
        context.registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                state.value = read(newConfig)
            }

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Unit
        })
    }

    private fun read(configuration: Configuration) = PersonLanguages(
        app = shownLanguage(configuration.locales.toList(), shipped),
        device = systemLocales().toList().map { it.toLanguageTag() },
    )
}

private fun LocaleList.toList(): List<Locale> = (0 until size()).map { get(it) }

/** The app's `localeFilters` (`extension.locales`, `values-<x>` qualifiers such as `en-rUS`) as locales. */
internal fun shippedLocales(qualifiers: String): List<Locale> =
    qualifiers.split(',').filter { it.isNotBlank() }.map { Locale.forLanguageTag(it.replace("-r", "-")) }

/**
 * The language the app's strings are shown in, as Android picks resources (API 24+): the first of the person's [locales] with a
 * shipped locale of its language (and script), that shipped locale, its region preferred; else the default strings'.
 */
internal fun shownLanguage(locales: List<Locale>, shipped: List<Locale>): String {
    for (wanted in locales) {
        val sameLanguage = shipped.filter { languageOf(it) == languageOf(wanted) && scriptOf(it) == scriptOf(wanted) }
        val match = sameLanguage.firstOrNull { it.country == wanted.country }
            ?: sameLanguage.firstOrNull { it.country.isEmpty() }
            ?: sameLanguage.firstOrNull()
        if (match != null) return match.toLanguageTag()
    }
    return DEFAULT_STRINGS_LANGUAGE
}

/** The language subtag, with the withdrawn codes Android's resources still use (`in`, `iw`, `ji`) read as today's. */
private fun languageOf(locale: Locale) = when (val language = locale.language) {
    "in" -> "id"
    "iw" -> "he"
    "ji" -> "yi"
    else -> language
}

/**
 * The script, or the language's likely one when the locale names none (`uz` is Latin, `sr` Cyrillic, `zh-TW` Traditional), as Android
 * fills it before matching resources: `uz-Latn-UZ` meets the app's `values-uz`, `sr-Latn` doesn't meet a Cyrillic `values-sr`.
 */
private fun scriptOf(locale: Locale): String = locale.script.ifEmpty { ULocale.addLikelySubtags(ULocale.forLocale(locale)).script }
