/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.textcomposer

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.element.android.libraries.designsystem.components.media.WaveFormSamples
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.ui.messages.reply.InReplyToDetails
import io.element.android.libraries.textcomposer.model.MessageComposerMode
import io.element.android.libraries.textcomposer.model.TextEditorState
import io.element.android.libraries.textcomposer.model.VoiceMessageState
import io.element.android.libraries.textcomposer.model.aTextEditorStateMarkdown
import io.element.android.wysiwyg.display.TextDisplay
import kotlinx.collections.immutable.ImmutableList
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The composer bar in each state of A15 § 9.3's table that it draws itself, one under the other. */
@Preview(name = "Day", heightDp = 900)
@Preview(name = "Night", heightDp = 900, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SpiralComposerPreview() = ElementPreview {
    val reply = InReplyToDetails.Ready(
        eventId = EventId("\$event"),
        eventContent = MessageContent("Who's in for Friday?", null, false, null, TextMessageType("Who's in for Friday?", null)),
        senderId = UserId("@helena:spiral.md"),
        senderProfile = ProfileDetails.Ready(displayName = "Helena Ortiz", displayNameAmbiguous = false, avatarUrl = null, displayedStatus = null),
        textContent = "Who's in for Friday?",
    )
    val waveform = WaveFormSamples.realisticWaveForm
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(
            Triple(aTextEditorStateMarkdown(""), VoiceMessageState.Idle, MessageComposerMode.Normal),
            Triple(aTextEditorStateMarkdown("See you at ten"), VoiceMessageState.Idle, MessageComposerMode.Normal),
            Triple(aTextEditorStateMarkdown(""), VoiceMessageState.Idle, MessageComposerMode.Reply(replyToDetails = reply, hideImage = false)),
            Triple(aTextEditorStateMarkdown("Count me in"), VoiceMessageState.Idle, MessageComposerMode.Reply(replyToDetails = reply, hideImage = false)),
            Triple(aTextEditorStateMarkdown("Booked it"), VoiceMessageState.Idle, aMessageComposerModeEdit(content = "Booked it")),
            Triple(aTextEditorStateMarkdown("The lake"), VoiceMessageState.Idle, aMessageComposerModeEditCaption(content = "The lake")),
            Triple(aTextEditorStateMarkdown(""), VoiceMessageState.Recording(duration = 7.seconds, levels = waveform), MessageComposerMode.Normal),
            Triple(
                aTextEditorStateMarkdown(""),
                aVoicePreview(isSending = false, time = 0.seconds, waveform = waveform),
                MessageComposerMode.Normal,
            ),
            Triple(
                aTextEditorStateMarkdown(""),
                aVoicePreview(isSending = true, time = 7.seconds, waveform = waveform),
                MessageComposerMode.Normal,
            ),
        ).forEach { (state, voice, mode) ->
            Box(modifier = Modifier.height(IntrinsicSize.Min)) {
                SpiralComposerSample(state, voice, mode)
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun SpiralComposerSample(state: TextEditorState, voiceMessageState: VoiceMessageState, composerMode: MessageComposerMode) {
    TextComposer(
        state = state,
        voiceMessageState = voiceMessageState,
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

private fun aVoicePreview(isSending: Boolean, time: Duration, waveform: ImmutableList<Float>) = VoiceMessageState.Preview(
    isSending = isSending,
    isPlaying = false,
    showCursor = false,
    playbackProgress = 0f,
    time = time,
    duration = 7.seconds,
    waveform = waveform,
)
