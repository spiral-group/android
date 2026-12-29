/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.Theme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.event.SpiralNoticeContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiral.timeline.SpiralNotice
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneOffset

/** The card of a notice that the assistant acted but couldn't reply (1.0.5): iOS's words, a check, and not the failure's red. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpiralNoticeDoneCardTest : RobolectricTest() {
    private var critical = Color.Unspecified
    private var icon: ImageVector? = null
    private var checkCircle: ImageVector? = null

    private fun AndroidComposeUiTest<ComponentActivity>.show(notice: SpiralNotice) {
        setSafeContent {
            ElementPreview(theme = Theme.Light) {
                critical = ElementTheme.colors.bgCriticalPrimary
                icon = notice.icon()
                checkCircle = CompoundIcons.CheckCircle()
                Box(Modifier.testTag(CARD)) {
                    SpiralNoticeCard(
                        event = aTimelineItemEvent(senderId = UserId("@assistant-anna:spiral.md"), senderDisplayName = "Nova"),
                        content = SpiralNoticeContent(notice, plainBody = "fallback"),
                        state = null,
                        ownUserId = UserId("@anna:spiral.md"),
                        onOpenProfile = {},
                        zone = ZoneOffset.UTC,
                    )
                }
            }
        }
    }

    /** How many of the card's pixels are the critical red of the failure's disc. */
    private fun AndroidComposeUiTest<ComponentActivity>.criticalPixels(): Int {
        val pixels = onNodeWithTag(CARD).captureToImage().toPixelMap()
        var count = 0
        for (x in 0 until pixels.width) {
            for (y in 0 until pixels.height) {
                if (pixels[x, y] == critical) count++
            }
        }
        return count
    }

    @Test
    @Config(qualifiers = "en")
    fun `the card says it was done, in iOS's words, and not the event's body`() = runAndroidComposeUiTest<ComponentActivity> {
        show(SpiralNotice.ActionDoneReplyFailed)
        onAllNodesWithText("Done, no reply", useUnmergedTree = true).assertCountEquals(1)
        onAllNodesWithText("Done, but I couldn't reply. No need to send it again.", useUnmergedTree = true).assertCountEquals(1)
        onAllNodesWithText("fallback", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "uk")
    fun `the card says it in the reader's language`() = runAndroidComposeUiTest<ComponentActivity> {
        show(SpiralNotice.ActionDoneReplyFailed)
        onAllNodesWithText("Зроблено, без відповіді", useUnmergedTree = true).assertCountEquals(1)
        onAllNodesWithText("Зроблено, але я не зміг відповісти. Не надсилайте повторно.", useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `the card has a check and none of the failure's red`() = runAndroidComposeUiTest<ComponentActivity> {
        show(SpiralNotice.ActionDoneReplyFailed)
        assertThat(icon).isEqualTo(checkCircle)
        assertThat(criticalPixels()).isEqualTo(0)
    }

    @Test
    fun `the failure's card is red, so the pixels tell the two apart`() = runAndroidComposeUiTest<ComponentActivity> {
        show(SpiralNotice.ReplyFailed)
        assertThat(icon).isNotEqualTo(checkCircle)
        assertThat(criticalPixels()).isGreaterThan(0)
    }

    private companion object {
        const val CARD = "card"
    }
}
