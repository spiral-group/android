/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral

import android.content.ComponentCallbacks
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import java.util.Locale
import kotlin.time.Duration.Companion.seconds

/** The wiring of [AndroidSpiralStringsLanguage]: the app's configuration changes reach its cache, so the room list is worded again. */
class AndroidSpiralStringsLanguageTest : RobolectricTest() {
    @Test
    fun `a configuration change to another language is told once, through the callbacks it registered`() = runTest(timeout = 5.seconds) {
        val context = LanguageContext("en-US")
        val language = AndroidSpiralStringsLanguage(context)
        assertThat(context.callbacks).hasSize(1)
        assertThat(language.current()).isEqualTo("en")

        val told = async { language.changes.first() }
        runCurrent()
        context.tag = "uk-UA"
        context.callbacks.single().onConfigurationChanged(context.resources.configuration)
        runCurrent()
        assertThat(told.await()).isEqualTo("uk")
        assertThat(language.current()).isEqualTo("uk")
    }

    /**
     * The app's context in the locale [tag], recording the callbacks registered on it. This module's tests have no resources: a string
     * reads in Ukrainian under a Ukrainian locale and in English otherwise, as Spiral's strings do.
     */
    private class LanguageContext(var tag: String) : ContextWrapper(RuntimeEnvironment.getApplication()) {
        val callbacks = mutableListOf<ComponentCallbacks>()

        override fun registerComponentCallbacks(callback: ComponentCallbacks) {
            callbacks += callback
        }

        override fun getResources(): Resources = TextResources(baseContext.resources, Locale.forLanguageTag(tag))

        override fun createConfigurationContext(overrideConfiguration: Configuration): Context = object : ContextWrapper(baseContext) {
            override fun getResources(): Resources = TextResources(baseContext.resources, overrideConfiguration.locales[0])
        }
    }

    @Suppress("DEPRECATION")
    private class TextResources(base: Resources, private val locale: Locale) :
        Resources(base.assets, base.displayMetrics, Configuration(base.configuration).apply { setLocale(locale) }) {
        override fun getText(id: Int): CharSequence = if (locale.language == "uk") "Ваш хід" else "Your move"
    }
}
