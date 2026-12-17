/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.matrix.ui.messages.reply

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.ui.media.contentvalidation.ContentValidationValue
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/**
 * A quote that is still loading (a reply restored from a draft, say) holds the height the loaded one-line quote takes, at any text size, so
 * that the composer and the bubble don't jump when it arrives (the operator's rule: placeholders at their final size).
 */
class InReplyToViewPlaceholderTest : RobolectricTest() {
    @Test
    fun `a loading quote is as tall as the loaded one`() = assertSameHeight(fontScale = 1f)

    @Test
    fun `a loading quote is as tall as the loaded one at 200 percent`() = assertSameHeight(fontScale = 2f)

    private fun assertSameHeight(fontScale: Float) = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                Column {
                    InReplyToView(
                        inReplyTo = InReplyToDetails.Loading(EventId("\$quoted")),
                        hideImage = false,
                        contentValidationValue = ContentValidationValue.Valid,
                        modifier = Modifier.testTag("loading"),
                    )
                    InReplyToView(
                        inReplyTo = aReadyQuote(),
                        hideImage = false,
                        contentValidationValue = ContentValidationValue.Valid,
                        modifier = Modifier.testTag("ready"),
                    )
                }
            }
        }
        val loading = onNodeWithTag("loading").fetchSemanticsNode().size.height
        val ready = onNodeWithTag("ready").fetchSemanticsNode().size.height
        assertThat(loading).isEqualTo(ready)
    }

    private fun aReadyQuote() = InReplyToDetails.Ready(
        eventId = EventId("\$quoted"),
        senderId = UserId("@helena:server"),
        senderProfile = aProfileDetailsReady(displayName = "Helena"),
        eventContent = MessageContent(body = "Friday?", inReplyTo = null, isEdited = false, threadInfo = null, type = TextMessageType("Friday?", null)),
        textContent = "Friday?",
    )
}
