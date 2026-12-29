/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.spiral

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.generated.SemanticColors
import io.element.android.libraries.designsystem.theme.roomListRoomMessage
import io.element.android.libraries.eventformatter.api.SpiralCallWords
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall

/**
 * A call's icon at the start of its line, in the room list and in the Calls tab (1.0.5, the room list design's concept A; iOS
 * `RoomListCallLine`). Compound has no incoming arrow, so a call someone else rang that was answered takes the plain handset.
 */
@Composable
fun SpiralCall.lineIcon(): ImageVector = when (SpiralCallWords.icon(this)) {
    SpiralCallWords.Icon.Running -> if (isVoice) CompoundIcons.VoiceCallSolid() else CompoundIcons.VideoCallSolid()
    SpiralCallWords.Icon.Incoming,
    SpiralCallWords.Icon.Plain -> if (isVoice) CompoundIcons.VoiceCall() else CompoundIcons.VideoCall()
    SpiralCallWords.Icon.Outgoing -> if (isVoice) CompoundIcons.VoiceCallOutgoingSolid() else CompoundIcons.VideoCallOutgoingSolid()
    SpiralCallWords.Icon.Missed -> if (isVoice) CompoundIcons.VoiceCallMissedSolid() else CompoundIcons.VideoCallMissedSolid()
    SpiralCallWords.Icon.Declined -> if (isVoice) CompoundIcons.VoiceCallDeclinedSolid() else CompoundIcons.VideoCallDeclinedSolid()
}

private val SpiralCall.isVoice get() = kind == SpiralCall.Kind.Voice

/** The icon and the words in one colour: a missed call critical, a ringing or live one green, the rest as any message. */
fun SpiralCallWords.Tone.color(colors: SemanticColors) = when (this) {
    SpiralCallWords.Tone.Critical -> colors.textCriticalPrimary
    SpiralCallWords.Tone.Success -> colors.textSuccessPrimary
    SpiralCallWords.Tone.Secondary -> colors.roomListRoomMessage
}
