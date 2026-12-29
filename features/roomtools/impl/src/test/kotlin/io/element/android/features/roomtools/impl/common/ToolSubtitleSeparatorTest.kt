/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.common

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomtools.api.words.toolSubtitleText
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.ToolMoment
import io.element.android.libraries.agents.api.tools.ToolRowSubtitle
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config

/** A tool's «Every message · for everyone» joins with the language's separator: a «·» reads as a zero beside a Persian digit. */
@OptIn(ExperimentalTestApi::class)
class ToolSubtitleSeparatorTest : RobolectricTest() {
    private val runs = ToolRowSubtitle.Runs(ToolMoment.Messages, AudienceScope.Anyone)
    private val notEditable = ToolRowSubtitle.RunsNotEditable(ToolMoment.Messages, AudienceScope.Anyone)

    @Test
    @Config(qualifiers = "fa")
    fun `a tool's subtitle is a Persian list`() {
        assertThat(read(runs).split("\u060C ")).hasSize(2)
        assertThat(read(notEditable).split("\u060C ")).hasSize(3)
        assertThat(read(runs) + read(notEditable)).doesNotContain("\u00B7")
    }

    @Test
    fun `in English it keeps the dot`() {
        assertThat(read(runs).split(" \u00B7 ")).hasSize(2)
        assertThat(read(notEditable).split(" \u00B7 ")).hasSize(3)
    }

    private fun read(subtitle: ToolRowSubtitle): String {
        var read: String? = null
        runAndroidComposeUiTest<ComponentActivity> { setContent { read = toolSubtitleText(subtitle) } }
        return read!!
    }
}
