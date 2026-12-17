/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.userprofile.shared

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.Theme
import io.element.android.features.userprofile.api.UserProfileVerificationState
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.utils.CommonDrawables
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/** 96 px, where the badge of an agent crosses the circle. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpiralUserProfileAvatarTest : RobolectricTest() {
    @Test
    fun `an agent's badge is whole, and a person has none`() {
        // Outside of the circle, on the badge
        assertThat(draw("@agent-x:domain")[88, 88]).isNotEqualTo(Color.Black)
        assertThat(draw("@olena:domain")[88, 88]).isEqualTo(Color.Black)
    }

    private fun draw(id: String): PixelMap {
        var pixels: PixelMap? = null
        runAndroidComposeUiTest<ComponentActivity> {
            setSafeContent {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ElementPreview(theme = Theme.Dark, drawableFallbackForImages = CommonDrawables.sample_avatar) {
                        UserProfileHeaderSection(
                            avatarUrl = "url",
                            userId = UserId(id),
                            userName = "Olena",
                            verificationState = UserProfileVerificationState.UNKNOWN,
                            openAvatarPreview = {},
                            onUserIdClick = {},
                            withdrawVerificationClick = {},
                            displayedStatus = null,
                        )
                    }
                }
            }
            waitForIdle()
            pixels = onNodeWithTag(TestTags.memberDetailAvatar.value).captureToImage().toPixelMap()
        }
        return pixels!!
    }
}
