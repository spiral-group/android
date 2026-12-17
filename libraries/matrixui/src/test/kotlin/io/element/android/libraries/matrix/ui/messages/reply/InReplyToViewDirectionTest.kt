/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.matrix.ui.messages.reply

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.ui.media.contentvalidation.ContentValidationValue
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** A quote's text runs the way it is written, detected as a bubble's text is, whatever the screen's direction (A15 L2's review). */
class InReplyToViewDirectionTest : RobolectricTest() {
    @Test
    fun `an English quote on a right-to-left screen runs left to right`() = runAndroidComposeUiTest<ComponentActivity> {
        setQuote(text = ENGLISH, layoutDirection = LayoutDirection.Rtl)
        assertThat(paragraphDirectionOf(ENGLISH)).isEqualTo(ResolvedTextDirection.Ltr)
    }

    @Test
    fun `a Persian quote on a left-to-right screen runs right to left`() = runAndroidComposeUiTest<ComponentActivity> {
        setQuote(text = PERSIAN, layoutDirection = LayoutDirection.Ltr)
        assertThat(paragraphDirectionOf(PERSIAN)).isEqualTo(ResolvedTextDirection.Rtl)
    }

    @Test
    fun `a quote mixing both runs right to left, as a bubble's text does`() = runAndroidComposeUiTest<ComponentActivity> {
        setQuote(text = MIXED, layoutDirection = LayoutDirection.Ltr)
        assertThat(paragraphDirectionOf(MIXED)).isEqualTo(ResolvedTextDirection.Rtl)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setQuote(text: String, layoutDirection: LayoutDirection) {
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                InReplyToView(
                    inReplyTo = InReplyToDetails.Ready(
                        eventId = EventId("\$quoted"),
                        senderId = UserId("@helena:server"),
                        senderProfile = aProfileDetailsReady(displayName = "Helena"),
                        eventContent = MessageContent(body = text, inReplyTo = null, isEdited = false, threadInfo = null, type = TextMessageType(text, null)),
                        textContent = text,
                    ),
                    hideImage = false,
                    contentValidationValue = ContentValidationValue.Valid,
                )
            }
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.paragraphDirectionOf(text: String): ResolvedTextDirection {
        val results = mutableListOf<TextLayoutResult>()
        val action = onNodeWithText(text).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        action.action!!.invoke(results)
        return results.single().getParagraphDirection(0)
    }
}

private const val ENGLISH = "Two minutes' walk. Kayaks included!"
private const val PERSIAN = "دو دقیقه پیاده‌روی"
private const val MIXED = "Kayaks? قایق‌ها"
