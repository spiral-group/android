/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.runtime.Immutable
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.SeatNote
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.audio.AudioRoute
import io.element.android.features.spiralcall.impl.audio.AudioRoutes
import io.element.android.features.spiralcall.impl.registry.WaitingRing
import io.element.android.features.spiralcall.impl.session.CallSessionState
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsEvent
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsUiState
import kotlinx.collections.immutable.ImmutableList

/** What the call's status line says (W7 § 2). */
@Immutable
sealed interface CallStatus {
    /** «Connecting…», and «Setting up encryption» under it in an encrypted room. */
    data class Connecting(val isEncrypted: Boolean) : CallStatus

    /** An outgoing 1:1 rings out: «Calling…». */
    data object Ringing : CallStatus

    /** Connected, and I am the only person: «Waiting for others…», with the agents after it. */
    data class Waiting(val agents: Int) : CallStatus

    /** Connected with others: the people, then the agents. A call with one's assistant counts only its agents. */
    data class Present(val people: Int, val agents: Int) : CallStatus

    data object OnHold : CallStatus
    data object Reconnecting : CallStatus

    /** [durationMs]: how long it was connected, when it was. */
    data class Ended(val end: CallEnd, val durationMs: Long?) : CallStatus
}

/** What the screen asks the person, one at a time (W7 § 2, § 9). */
@Immutable
sealed interface CallAlert {
    /** «Call failed» and why; OK, or gone by itself after 3 s. */
    data class Failed(val failure: CallFailure) : CallAlert

    /**
     * Nobody was rung: [name]'s verified identity or device is in question. One button sets it aside, in every chat, and calls again; the
     * other leaves. For one's own device there is no call from here, only «check your devices» (operator, 2026-12-20). Nothing closes it by
     * itself: the person decides.
     */
    data class RingRefused(val reason: Reason, val name: String) : CallAlert {
        enum class Reason { IDENTITY_RESET, THEIR_DEVICE, OWN_DEVICE }
    }

    /** The camera permission was refused: «Open Settings». */
    data object CameraDenied : CallAlert

    /** A video call's camera didn't start: it goes on as audio, said once. */
    data object CameraFailed : CallAlert

    /** The microphone permission was refused: nothing joins (W7 § 9, Q4). */
    data object MicrophoneDenied : CallAlert

    /** A phone call has the audio: no call starts (K1–K3 § 6.6, Q2). */
    data object PhoneCallActive : CallAlert
}

sealed interface CallScreenEvent {
    data object ToggleMicrophone : CallScreenEvent
    data object ToggleCamera : CallScreenEvent
    data object SwitchCamera : CallScreenEvent

    /** Without a device besides the phone's own the button toggles the speaker; with one it opens the picker (W7 § 5.5). */
    data object ToggleSpeaker : CallScreenEvent
    data class SelectRoute(val route: AudioRoute) : CallScreenEvent
    data object DismissRoutes : CallScreenEvent
    data object HangUp : CallScreenEvent
    data object DismissAlert : CallScreenEvent

    /** Of [CallAlert.RingRefused]: what it names is set aside, and the call is placed again. */
    data object CallAnyway : CallScreenEvent

    /** The camera permission's answer, after [CallScreenState.isCameraPermissionRequested]. */
    data class CameraPermission(val isGranted: Boolean) : CallScreenEvent

    /** The pill: the held call and this one change places (W7 § 8.4). */
    data object Swap : CallScreenEvent

    /** The banner of a ring during the call: answered, this call held (S2); declined, nothing else changes (S4). */
    data object AnswerWaiting : CallScreenEvent
    data object DeclineWaiting : CallScreenEvent

    /** The 文A menu shows its languages (W8 § 7.2): none of them is new any more. */
    data object TranslateMenuShown : CallScreenEvent

    /** Hear the call in [language], or the original voices when null; at once, for this call. */
    data class Listen(val language: String?) : CallScreenEvent

    /** «Continue» on a language that stopped, and one's own translation: the [OwnAssistant]'s. */
    data class ContinueTranslation(val language: String) : CallScreenEvent
    data object OpenOwnAssistant : CallScreenEvent

    /** «I speak»: [language] is the person's own from now on, in every call. */
    data class Speak(val language: String) : CallScreenEvent
    data object ShowSpokenLanguages : CallScreenEvent
    data object DismissSpokenLanguages : CallScreenEvent
    data object RetryLanguages : CallScreenEvent

    /** The button of capsule event [CapsuleState.id]. */
    data class RunCapsuleAction(val id: Long) : CallScreenEvent

    /** The other's language of the interpreter, picked on its page: it starts, or moves to [language]. */
    data class PickNeighbour(val language: String) : CallScreenEvent
    data object DismissNeighbourLanguages : CallScreenEvent

    /** The assistants' pill and sheet. */
    data class Assistants(val event: AssistantsEvent) : CallScreenEvent
}

/** One person of a group call as the screen draws them (W7 § 9; iOS `NativeCallVideoTileView`, `NativeCallStripFace`). */
@Immutable
data class SeatState(
    val userId: String,
    /** Their display name, else their id's local part; null for oneself, who reads «You». */
    val name: String?,
    /** Whose initial the avatar shows without a picture: their name, oneself's too. */
    val avatarName: String,
    val avatarUrl: String?,
    val isLocal: Boolean,
    val isSpeaking: Boolean,
    val isMuted: Boolean,
    val note: SeatNote?,
    /** Their picture, a screen share before a camera; null with the camera off, or before its picture comes. */
    val video: VideoSource?,
    val isStreamPaused: Boolean,
    /** The language they are heard in, while a translation of them is chosen (W8 § 7.1). */
    val heardIn: LanguageLabel?,
)

/** A group call (W7 § 4.9, § 9): the staged person large, everyone else in the strip, oneself last. Agents sit nowhere. */
@Immutable
data class GroupCallState(
    val stage: SeatState?,
    val strip: ImmutableList<SeatState>,
    /** Somebody's camera or screen is on: the stage and the strip are pictures (Focus), else faces (Spotlight). */
    val hasVideo: Boolean,
)

/** The call parked behind this one (W7 § 8.4): the pill names it. */
@Immutable
data class HeldCall(val title: String)

/** The other side of a 1:1 call: a person, or the assistant it is with. */
@Immutable
data class CallPeer(val userId: String, val isAgent: Boolean)

data class CallScreenState(
    /** Empty while the call is still being set up: the space stays. */
    val title: String,
    val avatarUrl: String?,
    val avatarId: String,
    /**
     * Whom a 1:1 call is with, whose voice its stage draws: from when they are here, and still once they went, so that nothing blinks while a
     * link drops. Null before, and in a group, whose seats have their own.
     */
    val peer: CallPeer?,
    /** One's own user id, whose voice the edge of one's own small picture draws. */
    val ownUserId: String?,
    val status: CallStatus,
    /** `elapsedRealtime` of the first `connected`: the timer counts from it, and stops at the end. */
    val connectedAtMs: Long?,
    /** 0–3 while connected, else null (W7 § 2). */
    val signalBars: Int?,
    val isRecording: Boolean,
    val isEncrypted: Boolean,
    val isMuted: Boolean,
    /** Android records silence for us: the microphone is shown blocked, not live (W7 § 10.2). */
    val isMicrophoneBlocked: Boolean,
    val audioRoutes: AudioRoutes,
    val isRoutePickerShown: Boolean,
    val isCameraOn: Boolean,
    /** The peer's picture for the stage, if any. */
    val remoteVideo: VideoSource?,
    /**
     * A 1:1 call's peer picture is paused by the SFU to save the channel (iOS `NativeCallVideoTileView`): it keeps the stage under
     * a veil saying so, and the call stays a video call. Never set for a group, whose seats carry their own.
     */
    val isRemoteVideoPaused: Boolean,
    /**
     * What of a 1:1 call's peer (the person, or in a call with one's assistant the assistant) isn't there: their connection, their key, which
     * leaves only silence, or they put us on hold. As a group's seat says it, and iOS's face. Null for a group, and for an assistant that
     * joined a person's call.
     */
    val peerNote: SeatNote?,
    /** A 1:1 call's person is on the call with their microphone off. Never an assistant, nor a group. */
    val isPeerMuted: Boolean,
    /** Our own camera's picture, small, if it is on. */
    val localVideo: VideoSource?,
    /** Our own picture is drawn mirrored: the front camera's is, the back camera's isn't (W7 § 9). */
    val isOwnPictureMirrored: Boolean,
    /** Android stopped our camera in the background (Android 14+): said until the camera is on again. */
    val didStopCameraInBackground: Boolean,
    val alert: CallAlert?,
    /** The alert's «Call anyway» was tapped and its work is under way: the button shows progress and takes no second tap. */
    val isCallAnywayBusy: Boolean,
    /** The camera was asked for; the screen launches the permission and answers with [CallScreenEvent.CameraPermission]. */
    val isCameraPermissionRequested: Boolean,
    /** The call is over and its screen has said so long enough: it leaves. */
    val shouldClose: Boolean,
    /** The call parked behind this one, while this one is the active call; null otherwise. */
    val heldCall: HeldCall?,
    /** A ring during this call, shown as a banner while the screen is in front. */
    val waitingRing: WaitingRing?,
    /** A group call's people; null for a 1:1 call, whose stage is the peer's. */
    val group: GroupCallState?,
    /** The 文A button and its menu; null while there is nothing to choose. */
    val translate: TranslateButtonState?,
    /** What the translation tells, for a moment. */
    val capsule: CapsuleState?,
    /** The language page, while it is open. */
    val spokenLanguages: SpokenLanguagePageState?,
    /** The page of the other's languages, while it is open: only in the call with one's assistant. */
    val neighbourLanguages: SpokenLanguagePageState?,
    /** The language a 1:1 call's peer is heard in; a group's seats carry their own. */
    val heardIn: LanguageLabel?,
    /** «Assistant» among the controls, the assistants' pill over them, and their sheet while it is open. */
    val assistants: AssistantsUiState,
    val eventSink: (CallScreenEvent) -> Unit,
) {
    val isOver: Boolean get() = status is CallStatus.Ended
    val isSpeakerOn: Boolean get() = audioRoutes.selected == AudioRoute.Speaker
    val isVideoLive: Boolean get() = !isOver && (remoteVideo != null || localVideo != null)
}

/** The status of a call's state (W7 § 2): agents apart from people; a call with one's assistant never waits for others. */
fun CallSessionState.status(scope: CallScope, isEncrypted: Boolean, endedAtMs: Long?): CallStatus {
    end?.let { return CallStatus.Ended(it, connectedAtMs?.let { start -> endedAtMs?.let { (it - start).coerceAtLeast(0) } }) }
    return when (state) {
        CallState.CONNECTING -> CallStatus.Connecting(isEncrypted)
        CallState.RINGING -> CallStatus.Ringing
        CallState.ON_HOLD -> CallStatus.OnHold
        CallState.RECONNECTING -> CallStatus.Reconnecting
        CallState.CONNECTED, CallState.ENDED -> {
            val participants = derived?.participants.orEmpty()
            val people = participants.count { !it.isAgent }
            val agents = participants.count { it.isAgent }
            when {
                // A person who joined it is counted, as in any call
                scope == CallScope.ASSISTANT && people <= 1 -> CallStatus.Present(people = 0, agents = agents)
                people <= 1 -> CallStatus.Waiting(agents)
                else -> CallStatus.Present(people, agents)
            }
        }
    }
}

/** How long the screen stays after the end (W7 § 2): at once after my own hang-up, else 1.5 s; a failure waits for its alert. */
fun CallEnd.lingerMs(): Long? = when (this) {
    CallEnd.UserHungUp -> 0
    is CallEnd.Failed -> null
    else -> ENDED_LINGER_MS
}

const val ENDED_LINGER_MS = 1_500L

/** A failure's alert goes by itself after this long, also while the call is on its bar (W7 § 2). */
const val FAILED_ALERT_MS = 3_000L
