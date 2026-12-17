/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.textcomposer

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.ui.messages.reply.InReplyToDetails
import io.element.android.libraries.textcomposer.model.MessageComposerMode
import io.element.android.libraries.textcomposer.model.VoiceMessageState
import io.element.android.libraries.textcomposer.model.aTextEditorStateMarkdown
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.wysiwyg.display.TextDisplay
import org.junit.Test

/**
 * The composer's "+" (A15 § 9.3): offered while writing or replying, never while editing a message, as on iOS, nor in a generation thread
 * opened over a room (I6 § 2.2 step 7).
 */
class SpiralComposerAddButtonTest : RobolectricTest() {
    @Test
    fun `editing a message offers no attachment`() = runAndroidComposeUiTest {
        setTextComposer(composerMode = aMessageComposerModeEdit())
        onNodeWithContentDescription(addAttachment()).assertDoesNotExist()
    }

    @Test
    fun `writing a message offers an attachment`() = runAndroidComposeUiTest {
        setTextComposer(composerMode = MessageComposerMode.Normal)
        onNodeWithContentDescription(addAttachment()).assertIsDisplayed()
    }

    @Test
    fun `replying offers an attachment`() = runAndroidComposeUiTest {
        setTextComposer(composerMode = aMessageComposerModeReply(replyToDetails = InReplyToDetails.Loading(EventId("\$anEventId"))))
        onNodeWithContentDescription(addAttachment()).assertIsDisplayed()
    }

    @Test
    fun `a generation thread opened over a room offers no attachment`() = runAndroidComposeUiTest {
        setTextComposer(composerMode = MessageComposerMode.Normal, attaches = false)
        onNodeWithContentDescription(addAttachment()).assertDoesNotExist()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.addAttachment(): String {
        return activity!!.getString(R.string.rich_text_editor_a11y_add_attachment)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setTextComposer(composerMode: MessageComposerMode, attaches: Boolean = true) {
        setContent {
            CompositionLocalProvider(LocalSpiralComposerAttaches provides attaches) {
                TextComposer(
                    state = aTextEditorStateMarkdown(initialText = "Some text", initialFocus = true),
                    voiceMessageState = VoiceMessageState.Idle,
                    composerMode = composerMode,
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
}
