/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.utils.snackbar

import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.ui.strings.CommonPlurals
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class SpiralSnackbarTextTest : RobolectricTest() {
    private val named = SpiralSnackbarText.Text(CommonStrings.a11y_duration, listOf("Ann"))
    private val counted = SpiralSnackbarText.Plural(CommonPlurals.common_member_count, 3)

    @Test
    fun `a text takes its arguments, a plural its count, and two are joined`() = runAndroidComposeUiTest<ComponentActivity> {
        val texts = mutableListOf<String>()
        setContent {
            texts.clear()
            listOf(named, counted, SpiralSnackbarText.Joined(named, counted)).forEach { texts += it.string() }
        }
        waitForIdle()
        assertThat(texts[0]).contains("Ann")
        assertThat(texts[1]).contains("3")
        assertThat(texts[2]).isEqualTo("${texts[0]} ${texts[1]}")
    }

    @Test
    fun `the snackbar says it, and any other message its string`() = runAndroidComposeUiTest<ComponentActivity> {
        val dispatcher = SnackbarDispatcher()
        lateinit var withText: SnackbarHostState
        lateinit var plain: SnackbarHostState
        setContent {
            CompositionLocalProvider(LocalSnackbarDispatcher provides dispatcher) {
                withText = rememberSnackbarHostState(counted.toSnackbarMessage())
                plain = rememberSnackbarHostState(SnackbarMessage(CommonStrings.common_error))
            }
        }
        waitForIdle()
        assertThat(withText.currentSnackbarData?.visuals?.message).isEqualTo("3 Members")
        assertThat(plain.currentSnackbarData?.visuals?.message).isEqualTo("Error")
    }
}
