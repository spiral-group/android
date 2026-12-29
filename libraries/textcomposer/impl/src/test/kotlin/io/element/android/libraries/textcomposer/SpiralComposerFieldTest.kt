/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.textcomposer

import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.ui.messages.reply.InReplyToDetails
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.textcomposer.model.MessageComposerMode
import io.element.android.libraries.textcomposer.model.TextEditorState
import io.element.android.libraries.textcomposer.model.VoiceMessageState
import io.element.android.libraries.textcomposer.model.aTextEditorStateMarkdown
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.wysiwyg.display.TextDisplay
import org.junit.Test

/**
 * The composer's text box as TalkBack and a finger meet it: the hint is said once, as the field's hint and not also as its
 * description, and a tap anywhere in the field's row puts the cursor in it, not only on the one line of text.
 */
class SpiralComposerFieldTest : RobolectricTest() {
    @Test
    fun `the hint is the field's hint and not also its description`() = runAndroidComposeUiTest {
        setTextComposer(aTextEditorStateMarkdown(initialText = "", initialFocus = false))
        val field = editText()
        assertThat(field.hint?.toString()).isEqualTo(activity!!.getString(R.string.rich_text_editor_composer_placeholder))
        assertThat(field.contentDescription).isNull()
    }

    @Test
    fun `a tap in the field's row outside the line of text focuses the field`() = runAndroidComposeUiTest {
        setTextComposer(aTextEditorStateMarkdown(initialText = "", initialFocus = false))
        // Under Robolectric 4.18 the EditText comes out of its style not focusable in touch mode, which a device's is (and the
        // field itself would take no tap): made so here, the tap's path is what this test is about
        runOnUiThread { editText().isFocusableInTouchMode = true }
        assertThat(editText().isFocused).isFalse()
        // The row's top edge, above the one line of text the EditText covers
        onNodeWithTag(TestTags.textEditor.value).performTouchInput { click(Offset(centerX, 1f)) }
        waitForIdle()
        assertThat(editText().isFocused).isTrue()
    }

    @Test
    fun `a tap on the emoji button leaves the field unfocused`() =
        assertTapLeavesFieldUnfocused(MessageComposerMode.Normal) { activity!!.getString(R.string.rich_text_editor_a11y_add_emoji) }

    @Test
    fun `a tap on the reply's close button leaves the field unfocused`() = assertTapLeavesFieldUnfocused(
        aMessageComposerModeReply(replyToDetails = InReplyToDetails.Loading(EventId("\$anEventId"))),
    ) { activity!!.getString(CommonStrings.action_close) }

    @Test
    fun `a tap on the caption warning leaves the field unfocused`() =
        assertTapLeavesFieldUnfocused(MessageComposerMode.Attachment) { activity!!.getString(CommonStrings.a11y_info) }

    @Test
    fun `TalkBack meets no clickable node around the field, only the field`() = runAndroidComposeUiTest {
        setTextComposer(aTextEditorStateMarkdown(initialText = "", initialFocus = false))
        onAllNodes(hasClickAction() and hasAnyDescendant(hasTestTag(TestTags.textEditor.value)), useUnmergedTree = true).assertCountEquals(0)
        onAllNodes(hasTestTag(TestTags.textEditor.value) and hasClickAction(), useUnmergedTree = true).assertCountEquals(0)
    }

    private fun assertTapLeavesFieldUnfocused(composerMode: MessageComposerMode, label: AndroidComposeUiTest<ComponentActivity>.() -> String) =
        runAndroidComposeUiTest<ComponentActivity> {
            setTextComposer(aTextEditorStateMarkdown(initialText = "", initialFocus = false), composerMode = composerMode, onAddEmoji = {})
            onNodeWithContentDescription(label()).performClick()
            waitForIdle()
            assertThat(editText().isFocused).isFalse()
        }

    private fun AndroidComposeUiTest<ComponentActivity>.editText(): EditText {
        return activity!!.window.decorView.findViewWithTag(TestTags.plainTextEditor.value)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setTextComposer(
        state: TextEditorState,
        composerMode: MessageComposerMode = MessageComposerMode.Normal,
        onAddEmoji: (() -> Unit)? = null,
    ) {
        setContent {
            TextComposer(
                state = state,
                voiceMessageState = VoiceMessageState.Idle,
                composerMode = composerMode,
                onAddEmoji = onAddEmoji,
                onRequestFocus = {},
                onSendMessage = {},
                onResetComposerMode = {},
                onAddAttachment = {},
                onDismissTextFormatting = {},
                onVoiceRecorderEvent = {},
                onVoicePlayerEvent = {},
                onSendVoiceMessage = {},
                onDeleteVoiceMessage = {},
                onError = {},
                onTyping = {},
                onReceiveSuggestion = {},
                onSelectRichContent = null,
                resolveMentionDisplay = { _, _ -> TextDisplay.Plain },
                resolveAtRoomMentionDisplay = { TextDisplay.Plain },
            )
        }
    }
}
