/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.roomdetails.impl.spiral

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
import io.element.android.features.roomdetails.impl.RoomDetailsState
import io.element.android.features.roomdetails.impl.RoomDetailsType
import io.element.android.features.roomdetails.impl.aDmLoadingRoomDetailsState
import io.element.android.features.roomdetails.impl.aDmRoomDetailsState
import io.element.android.features.roomdetails.impl.aDmRoomMember
import io.element.android.features.roomdetails.impl.aRoomDetailsState
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.utils.CommonDrawables
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/**
 * The hero's avatar on the page people see (A17-3, moved from Element's view in A16-2), 96 px: the shapes are the ones of Chats, and an
 * agent's badge is whole.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpiralRoomDetailsAvatarTest : RobolectricTest() {
    @Test
    fun `a group is a rounded square, with a picture and without`() {
        listOf(null, "url").forEach { url ->
            // Outside of the circle, inside of the rounded square
            assertThat(draw(aRoomDetailsState(roomAvatarUrl = url))[10, 10]).isNotEqualTo(Color.Black)
        }
    }

    @Test
    fun `a person is round, and an agent has the whole badge`() {
        val person = draw(aDm("@olena:domain"))
        assertThat(person[10, 10]).isEqualTo(Color.Black)
        assertThat(person[88, 88]).isEqualTo(Color.Black)
        val agent = draw(aDm("@agent-x:domain"))
        assertThat(agent[10, 10]).isEqualTo(Color.Black)
        assertThat(agent[88, 88]).isNotEqualTo(Color.Black)
    }

    @Test
    fun `a chat with one is round from the start, before its other member is known`() {
        val hero = MatrixUser(UserId("@olena:domain"), "Olena", "url")
        val unknown = draw(aRoomDetailsState(isDm = true, heroes = listOf(hero), roomType = RoomDetailsType.Room))
        assertThat(unknown[10, 10]).isEqualTo(Color.Black)
        assertThat(draw(aRoomDetailsState(isDm = true, roomType = RoomDetailsType.Room))[10, 10]).isEqualTo(Color.Black)
        assertThat(draw(aDmLoadingRoomDetailsState())[10, 10]).isEqualTo(Color.Black)
    }

    private fun aDm(id: String) = aDmRoomDetailsState().copy(
        roomType = RoomDetailsType.Dm(otherMember = aDmRoomMember(userId = UserId(id), avatarUrl = "url")),
    )

    private fun draw(details: RoomDetailsState): PixelMap {
        var pixels: PixelMap? = null
        runAndroidComposeUiTest<ComponentActivity> {
            setSafeContent {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ElementPreview(theme = Theme.Dark, drawableFallbackForImages = CommonDrawables.sample_avatar) {
                        SpiralRoomDetailsView(
                            state = aSpiralRoomDetailsState(details),
                            goBack = { lambdaError() },
                            onActionClick = { lambdaError() },
                            onShareRoom = { lambdaError() },
                            openRoomMemberList = { lambdaError() },
                            openRoomNotificationSettings = { lambdaError() },
                            invitePeople = { lambdaError() },
                            openAvatarPreview = { _, _ -> lambdaError() },
                            openPollHistory = { lambdaError() },
                            openMediaGallery = { lambdaError() },
                            openAdminSettings = { lambdaError() },
                            onJoinCallClick = { lambdaError() },
                            onPinnedMessagesClick = { lambdaError() },
                            onThreadsClick = { lambdaError() },
                            onSecurityAndPrivacyClick = { lambdaError() },
                            onProfileClick = { lambdaError() },
                            onReportRoomClick = { lambdaError() },
                            onOwnAgentClick = { _, _ -> lambdaError() },
                            onAgentsClick = { lambdaError() },
                            leaveRoomView = {},
                        )
                    }
                }
            }
            waitForIdle()
            pixels = onNodeWithTag(TestTags.roomDetailAvatar.value).captureToImage().toPixelMap()
        }
        return pixels!!
    }
}
