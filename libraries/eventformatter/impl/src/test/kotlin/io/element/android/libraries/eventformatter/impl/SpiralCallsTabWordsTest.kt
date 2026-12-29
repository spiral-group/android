/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.eventformatter.impl

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The Calls tab's words as Android resolves them (iOS's tables through `tools/spiral/strings`), before its screens. */
class SpiralCallsTabWordsTest : RobolectricTest() {
    private val resources get() = (RuntimeEnvironment.getApplication() as Context).resources

    @Test
    @Config(qualifiers = "uk")
    fun `a row of several calls is counted in Ukrainian's forms`() {
        mapOf(
            1 to "Видалити цей 1 дзвінок?",
            2 to "Видалити ці 2 дзвінки?",
            4 to "Видалити ці 4 дзвінки?",
            5 to "Видалити ці 5 дзвінків?",
            11 to "Видалити ці 11 дзвінків?",
            21 to "Видалити цей 21 дзвінок?",
            22 to "Видалити ці 22 дзвінки?",
        ).forEach { (count, words) ->
            assertThat(resources.getQuantityString(SpiralPlurals.screen_calls_delete_several_title, count, count)).isEqualTo(words)
        }
    }

    // The system's own name for its Settings where iOS's differs (`settings_label` of com.android.settings, Android 17)
    @Test
    fun `where an access is turned on is named as Android names it`() {
        mapOf("et" to "seade", "fr" to "paramètres", "in" to "Setelan", "pt-rBR" to "Configurações").forEach { (qualifiers, name) ->
            RuntimeEnvironment.setQualifiers(qualifiers)
            listOf(
                SpiralStrings.screen_contacts_denied_message,
                SpiralStrings.screen_native_call_camera_denied_message,
                SpiralStrings.screen_native_call_camera_denied_settings,
            ).forEach { assertWithMessage(qualifiers).that(resources.getString(it)).contains(name) }
        }
    }
}
