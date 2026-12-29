/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.spiral.posts.SpiralPostCardState
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.posts.SpiralPostFallback
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Rule
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** W9 § 9: what TalkBack hears of the fallback card, and where its Update goes. */
class SpiralPostFallbackCardTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val content = SpiralPostContent(
        title = "Where shall we eat on Friday?",
        appId = "tpl-poll",
        displayAspect = 4.0 / 3,
        runtime = "1.2",
        isRuntimeSupported = true,
        plainBody = "Poll",
        eventId = null,
        senderId = UserId("@alice:server.org"),
    )

    private fun state(fallback: SpiralPostFallback) =
        SpiralPostCardState(
            line = null,
            countdownToMs = null,
            writerName = null,
            verdict = SpiralPostCardState.Verdict.NotRead,
            fallback = fallback,
            waitsForRoom = false
        )

    @Test
    fun `the reason is in the card's label, and Update is a node of its own that names what it updates`() = with(rule) {
        setContent { SpiralPostView(content, state(SpiralPostFallback.NeedsWebViewUpdate("com.android.webview")), onContentLayoutChange = {}) }
        val reason = activity.getString(SpiralStrings.spiral_app_needs_newer_webview)
        val updateLabel = activity.getString(SpiralStrings.a11y_spiral_app_update_webview)
        val card = onNode(hasContentDescription(reason, substring = true)).fetchSemanticsNode()
        assertThat(card.config.getOrNull(SemanticsProperties.ContentDescription)?.single()).contains("Where shall we eat on Friday?")
        // The button is not merged into the card: the card has no click and no «Update» of its own
        assertThat(card.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text })
            .doesNotContain(activity.getString(SpiralStrings.spiral_app_update_webview))
        onNode(hasContentDescription(reason, substring = true) and hasClickAction()).assertDoesNotExist()
        onNode(hasContentDescription(updateLabel) and hasClickAction()).performClick()
        assertThat(shadowOf(activity).nextStartedActivity.dataString).isEqualTo("market://details?id=com.android.webview")
        Unit
    }

    @Test
    fun `a card waiting to know its room's encryption tells TalkBack it is loading, as its spinner shows`() = with(rule) {
        var state by mutableStateOf(SpiralPostCardState.NotRead.copy(waitsForRoom = true))
        setContent { SpiralPostView(content, state, onContentLayoutChange = {}) }
        val card = { onNode(hasContentDescription("Where shall we eat on Friday?", substring = true)).fetchSemanticsNode() }
        assertThat(card().config.getOrNull(SemanticsProperties.StateDescription)).isEqualTo(activity.getString(CommonStrings.common_loading))
        // Known, and refused: no longer loading
        state = state(SpiralPostFallback.SentInClear)
        waitForIdle()
        assertThat(card().config.getOrNull(SemanticsProperties.StateDescription)).isNull()
    }

    @Test
    fun `a phone that can't play has its reason in the label and no button`() = with(rule) {
        setContent { SpiralPostView(content, state(SpiralPostFallback.PhoneCannotPlay), onContentLayoutChange = {}) }
        onNode(hasContentDescription(activity.getString(SpiralStrings.spiral_app_phone_cannot_play), substring = true)).assertExists()
        onNode(hasContentDescription(activity.getString(SpiralStrings.a11y_spiral_app_update_webview))).assertDoesNotExist()
        Unit
    }
}
