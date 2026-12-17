/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiral.strings.SpiralStrings
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class StringsTest {
    @Test
    @Config(qualifiers = "uk")
    fun `the chat's tools speak Ukrainian in Ukrainian, also the words copied from Element`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        assertThat(context.getString(SpiralStrings.spiral_screen_bottom_sheet_manage_room_member_member_user_info)).isEqualTo("Переглянути профіль")
        assertThat(context.getString(SpiralStrings.screen_agent_tools_list_live_translate_later)).startsWith("Переклад дзвінків")
    }
}
