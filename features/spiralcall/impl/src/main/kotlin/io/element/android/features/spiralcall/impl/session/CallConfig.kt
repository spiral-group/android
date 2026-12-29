/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.session

import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.DerivedState
import io.element.android.features.spiralcall.core.FreshCall
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantsState
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallParty
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslationState
import kotlinx.coroutines.flow.Flow

/** What a call is from its start (iOS `NativeCallConfiguration` and the session's arguments). */
data class CallConfig(
    val scope: CallScope,
    val media: CallMedia,
    /** The person answered a ring: it never rings, and it waits for the caller (W7 § 4.6). */
    val isAnswer: Boolean = false,
    val isRoomEncrypted: Boolean,
    /** The room shows a running call as this one opens: the start reads who is in it and asks Rust whether it rings or joins. */
    val hasRoomCall: Boolean,
    /** What the join sends to the room when the start rings; a start that joins sends nothing. */
    val freshCall: FreshCall,
)

/** What a call's screen, bar and notification show. */
data class CallSessionState(
    val state: CallState,
    /** Why it ends, from the moment it stops; the state stays under it until the teardown is over. */
    val end: CallEnd?,
    /** `elapsedRealtime` of the first `connected`: the timer and the notification's chronometer count from it. */
    val connectedAtMs: Long?,
    val derived: DerivedState?,
    /** The engine's, read back, never the request. */
    val isMicrophoneEnabled: Boolean,
    /** The person's wish: what Mute shows, and what a hold or a rejoin gives back. */
    val isMicrophoneWanted: Boolean,
    val isCameraEnabled: Boolean,
    /**
     * What the camera's button shows: the engine's; while the call is held, and until the resume has given the camera back, the person's
     * wish.
     */
    val isCameraOn: Boolean,
    /** Android records silence for us (another app has the microphone, or its quick-settings switch is off): «blocked». */
    val isMicrophoneSilenced: Boolean,
    /** A video call's camera didn't start: it goes on as audio and says so once in the call, whichever way its screen is opened again. */
    val didDowngradeToAudio: Boolean,
    /** Android refused the camera in the background (Android 14+): it was stopped, and the screen says so until it is on again. */
    val didStopCameraInBackground: Boolean,
    /** A group's staged person (W7 § 4.9): the screen's stage, and the camera given the top layer. Null in a 1:1 call. */
    val stagedUserId: String?,
    /** Our camera faces us: our own picture is mirrored; after a flip to the back camera it isn't (W7 § 9). */
    val isFrontCamera: Boolean,
    /** Whom the ring was refused over, of a call that ended as `RING_REFUSED`. */
    val ringRefusal: RingRefusal?,
    /** What can be heard translated, what the person chose and who is quiet for it; null before the first look at the call. */
    val translation: SpiralCallTranslationState?,
    /** What the translation tells now, for a moment; null while it tells nothing. */
    val capsule: ShownCapsuleEvent?,
    /** The assistants in it and the person's own; null until they are known, and in a call that shows none. */
    val assistants: CallAssistantsState?,
    /** Whom the call is with, from the first frame as far as it is known. */
    val party: SpiralCallParty,
    /** Nor will they be: the Agent Center couldn't start, and the call goes on without it. */
    val isWithoutAssistants: Boolean,
) {
    val isOver: Boolean get() = end != null

    companion object {
        /** Before anything happened. */
        val INITIAL = CallSessionState(
            state = CallState.CONNECTING,
            end = null,
            connectedAtMs = null,
            derived = null,
            isMicrophoneEnabled = false,
            isMicrophoneWanted = true,
            isCameraEnabled = false,
            isCameraOn = false,
            isMicrophoneSilenced = false,
            didDowngradeToAudio = false,
            didStopCameraInBackground = false,
            stagedUserId = null,
            isFrontCamera = true,
            ringRefusal = null,
            translation = null,
            capsule = null,
            assistants = null,
            party = SpiralCallParty(),
            isWithoutAssistants = false,
        )
    }
}

/** Who declines the ring [eventId] sent (MSC4310), from the room. */
fun interface CallDeclines {
    suspend fun of(eventId: EventId): Flow<UserId>
}
