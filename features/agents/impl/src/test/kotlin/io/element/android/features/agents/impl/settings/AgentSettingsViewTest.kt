/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.features.agents.impl.common.AgentSettingsSection
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class AgentSettingsViewTest : RobolectricTest() {
    @Test
    fun `an own tone being typed keeps its field when it reads as a preset`() = runAndroidComposeUiTest<ComponentActivity> {
        // The server holds an own tone; the person has typed «Calm» into it
        setContent { AgentSettingsView(state = anAgentSettingsState(AgentSettingsSection.Character, tone = "Calm", savedTone = "Calmer, please"), onDone = {}) }
        onNodeWithTag(TestTags.spiralAgentSettingsToneText.value).assertExists()
    }

    @Test
    fun `a tone the server holds as a preset shows the preset, without the field`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { AgentSettingsView(state = anAgentSettingsState(AgentSettingsSection.Character, tone = "Calm"), onDone = {}) }
        onNodeWithTag(TestTags.spiralAgentSettingsToneText.value).assertDoesNotExist()
    }
}
