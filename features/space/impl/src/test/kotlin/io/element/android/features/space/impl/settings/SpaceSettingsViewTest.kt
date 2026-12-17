/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.space.impl.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.paragraphDirectionsOf
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

class SpaceSettingsViewTest : RobolectricTest() {
    /** A space whose name falls back to its alias: the header reads it left to right on an RTL screen. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a space named by its alias reads left to right on a right-to-left screen`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                SpaceSettingsView(
                    state = aSpaceSettingsState(name = "#garden:server.org", alias = null),
                    onBackClick = {},
                    onSpaceInfoClick = {},
                    onMembersClick = {},
                    onRolesAndPermissionsClick = {},
                    onSecurityAndPrivacyClick = {},
                    onLeaveSpaceClick = {},
                )
            }
        }
        assertThat(paragraphDirectionsOf("#garden:server.org")).containsExactly(ResolvedTextDirection.Ltr)
    }
}
