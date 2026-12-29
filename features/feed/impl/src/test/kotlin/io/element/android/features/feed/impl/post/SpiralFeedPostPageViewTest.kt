/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.post

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import io.element.android.libraries.feed.test.aFeedComment
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test

/** The comment field with a draft that comes back. */
class SpiralFeedPostPageViewTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val comment = aFeedComment(id = "c1")
    private var field by mutableStateOf(FeedCommentField(text = "", replyTo = null, counter = null, canSend = false, dailyCap = null))

    @Test
    fun `typing goes on after a draft that came back, and into an empty field once it was sent`(): Unit = with(rule) {
        field = field.copy(text = "Half a thought")
        setPage()
        onNodeWithTag(TAG).performTextInput(" more")
        onNodeWithTag(TAG).assertTextEquals("Half a thought more")
        field = field.copy(text = "")
        onNodeWithTag(TAG).performTextInput("Another")
        onNodeWithTag(TAG).assertTextEquals("Another")
    }

    @Test
    fun `a reply that came back opens no keyboard, tapping Reply does`(): Unit = with(rule) {
        field = field.copy(text = "Half a thought", replyTo = comment)
        setPage()
        onNodeWithTag(TAG).assertIsNotFocused()
        // The row is one node: its Reply button is its action too
        val hasReply = SemanticsMatcher("has Reply") { node -> node.replyAction() != null }
        onNodeWithTag(TestTags.spiralFeedPostPage.value).performScrollToNode(hasReply)
        val reply = onNode(hasReply).fetchSemanticsNode().replyAction()
        runOnUiThread { reply?.action?.invoke() }
        onNodeWithTag(TAG).assertIsFocused()
    }

    private fun setPage() = rule.setContent {
        SpiralFeedPostPageView(
            state = aFeedPostPageState(
                items = persistentListOf(FeedCommentItem.Comment(comment = comment, isNested = false, replyingTo = null, canReply = true)),
                field = field,
            ).copy(eventSink = { event -> if (event is FeedPostEvent.TextChanged) field = field.copy(text = event.text) }),
            onBack = {},
            onOpen = {},
        )
    }

    private fun SemanticsNode.replyAction() = config.getOrNull(SemanticsActions.CustomActions)?.firstOrNull { it.label == "Reply" }

    private companion object {
        val TAG = TestTags.spiralFeedCommentField.value
    }
}
