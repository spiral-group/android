/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.SeatNote
import io.element.android.features.spiralcall.core.TrackSource
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.audio.AudioRoute
import io.element.android.features.spiralcall.impl.audio.AudioRoutes
import io.element.android.features.spiralcall.impl.registry.WaitingRing
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsUiState
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import kotlinx.collections.immutable.toImmutableList

/** Every state of the call screen (W7 § 2), for the previews and the contact sheet. */
class CallScreenStatePreviewParam : PreviewParameterProvider<CallScreenState> {
    override val values = sequenceOf(
        aCallScreenState(status = CallStatus.Connecting(isEncrypted = true), connectedAtMs = null, signalBars = null),
        aCallScreenState(status = CallStatus.Ringing, connectedAtMs = null, signalBars = null),
        aCallScreenState(status = CallStatus.Waiting(agents = 0)),
        aCallScreenState(status = CallStatus.Present(people = 2, agents = 1), isRecording = true),
        aCallScreenState(
            status = CallStatus.Present(people = 2, agents = 0),
            isMuted = true,
            audioRoutes = AudioRoutes(listOf(AudioRoute.Earpiece, AudioRoute.Speaker), AudioRoute.Speaker)
        ),
        aCallScreenState(status = CallStatus.OnHold),
        aCallScreenState(status = CallStatus.Reconnecting, signalBars = 0),
        aCallScreenState(status = CallStatus.Ended(CallEnd.RemoteEnded, durationMs = 252_000), signalBars = null),
        aCallScreenState(status = CallStatus.Ended(CallEnd.Declined, durationMs = null), connectedAtMs = null, signalBars = null),
        aCallScreenState(status = CallStatus.Ended(CallEnd.Unanswered, durationMs = null), connectedAtMs = null, signalBars = null),
        aCallScreenState(
            status = CallStatus.Ended(CallEnd.Failed(CallFailure.COULD_NOT_JOIN), durationMs = null),
            connectedAtMs = null,
            signalBars = null,
            alert = CallAlert.Failed(CallFailure.COULD_NOT_JOIN),
        ),
        aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), isCameraOn = true, remoteVideo = PREVIEW_REMOTE, localVideo = PREVIEW_LOCAL),
        aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), isCameraOn = true, localVideo = PREVIEW_LOCAL),
        aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), didStopCameraInBackground = true),
        aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), alert = CallAlert.CameraDenied),
        aCallScreenState(
            status = CallStatus.Connecting(isEncrypted = false),
            title = "",
            avatarId = "",
            connectedAtMs = null,
            signalBars = null,
            alert = CallAlert.MicrophoneDenied,
        ),
        // Still being set up: nobody to draw yet
        aCallScreenState(status = CallStatus.Connecting(isEncrypted = false), title = "", avatarId = "", connectedAtMs = null, signalBars = null),
        aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), title = "Мирослава Володимирівна Довгопрізвищенко-Коваленко"),
        // The SFU paused the peer's picture (C4): it keeps the stage, veiled, with our camera on and off
        aCallScreenState(
            status = CallStatus.Present(people = 2, agents = 0),
            isCameraOn = true,
            remoteVideo = PREVIEW_REMOTE,
            isRemoteVideoPaused = true,
            localVideo = PREVIEW_LOCAL,
        ),
        aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), remoteVideo = PREVIEW_REMOTE, isRemoteVideoPaused = true),
        // Connected, but the peer's sound has no key yet: «Waiting for encryption…» under the status
        aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), peerNote = SeatNote.WAITING_FOR_KEYS),
        // A ring the SDK refused: the person is named, and one button sets them aside and calls again
        aCallScreenState(
            status = CallStatus.Ended(CallEnd.Failed(CallFailure.RING_REFUSED), durationMs = null),
            connectedAtMs = null,
            signalBars = null,
            alert = CallAlert.RingRefused(CallAlert.RingRefused.Reason.IDENTITY_RESET, name = "Mira Testova"),
        ),
        aCallScreenState(
            status = CallStatus.Ended(CallEnd.Failed(CallFailure.RING_REFUSED), durationMs = null),
            connectedAtMs = null,
            signalBars = null,
            alert = CallAlert.RingRefused(CallAlert.RingRefused.Reason.THEIR_DEVICE, name = "Mira Testova"),
        ),
        // One's own unverified device: no call from here, only «check your devices»
        aCallScreenState(
            status = CallStatus.Ended(CallEnd.Failed(CallFailure.RING_REFUSED), durationMs = null),
            connectedAtMs = null,
            signalBars = null,
            alert = CallAlert.RingRefused(CallAlert.RingRefused.Reason.OWN_DEVICE, name = "Mira Testova"),
        ),
        // «Call anyway» tapped while the screen still acts on it (D9): «Please wait…» until the call is placed
        aCallScreenState(
            status = CallStatus.Ended(CallEnd.Failed(CallFailure.RING_REFUSED), durationMs = null),
            connectedAtMs = null,
            signalBars = null,
            alert = CallAlert.RingRefused(CallAlert.RingRefused.Reason.THEIR_DEVICE, name = "Mira Testova"),
            isCallAnywayBusy = true,
        ),
    )
}

private val PREVIEW_REMOTE = VideoSource(identity = "@mira:spiral.md:PIXEL", trackId = "TR_remote", isLocal = false)
private val PREVIEW_LOCAL = VideoSource(identity = "@me:spiral.md:PHONE", trackId = "TR_local", isLocal = true)

private val PREVIEW_PEER = CallPeer("@mira:spiral.md", isAgent = false)

/** A preview's clock: four minutes and twelve seconds into the call. */
private const val PREVIEW_NOW = 1_000_000L

fun aCallScreenState(
    status: CallStatus,
    title: String = "Mira Testova",
    connectedAtMs: Long? = PREVIEW_NOW - 252_000,
    signalBars: Int? = 3,
    isRecording: Boolean = false,
    isMuted: Boolean = false,
    audioRoutes: AudioRoutes = AudioRoutes(listOf(AudioRoute.Earpiece, AudioRoute.Speaker), AudioRoute.Earpiece),
    isCameraOn: Boolean = false,
    remoteVideo: VideoSource? = null,
    isRemoteVideoPaused: Boolean = false,
    peerNote: SeatNote? = null,
    isPeerMuted: Boolean = false,
    localVideo: VideoSource? = null,
    didStopCameraInBackground: Boolean = false,
    alert: CallAlert? = null,
    isCallAnywayBusy: Boolean = false,
    avatarId: String = "!room:spiral.md",
    group: GroupCallState? = null,
    peer: CallPeer? = PREVIEW_PEER.takeIf { status !is CallStatus.Connecting && status != CallStatus.Ringing && group == null },
    heldCall: HeldCall? = null,
    waitingRing: WaitingRing? = null,
    isOwnPictureMirrored: Boolean = true,
    translate: TranslateButtonState? = null,
    capsule: CapsuleState? = null,
    spokenLanguages: SpokenLanguagePageState? = null,
    neighbourLanguages: SpokenLanguagePageState? = null,
    heardIn: LanguageLabel? = null,
    assistants: AssistantsUiState = AssistantsUiState.NONE,
) = CallScreenState(
    title = title,
    avatarUrl = null,
    avatarId = avatarId,
    peer = peer,
    ownUserId = "@me:spiral.md",
    status = status,
    connectedAtMs = connectedAtMs,
    signalBars = signalBars,
    isRecording = isRecording,
    isEncrypted = true,
    isMuted = isMuted,
    isMicrophoneBlocked = false,
    audioRoutes = audioRoutes,
    isRoutePickerShown = false,
    isCameraOn = isCameraOn,
    remoteVideo = remoteVideo,
    isRemoteVideoPaused = isRemoteVideoPaused,
    peerNote = peerNote,
    isPeerMuted = isPeerMuted,
    localVideo = localVideo,
    isOwnPictureMirrored = isOwnPictureMirrored,
    didStopCameraInBackground = didStopCameraInBackground,
    alert = alert,
    isCallAnywayBusy = isCallAnywayBusy,
    isCameraPermissionRequested = false,
    shouldClose = false,
    heldCall = heldCall,
    waitingRing = waitingRing,
    group = group,
    translate = translate,
    capsule = capsule,
    spokenLanguages = spokenLanguages,
    neighbourLanguages = neighbourLanguages,
    heardIn = heardIn,
    assistants = assistants,
    eventSink = {},
)

/** A group call (W7 § 4.9, § 9): Spotlight without pictures, Focus with them, a screen shared, pages of the strip, the ends. */
class CallScreenStateGroupPreviewParam : PreviewParameterProvider<CallScreenState> {
    override val values = sequenceOf(
        // Faces: Mira speaks on the stage, Taras muted, someone still connecting, me last
        aGroupState(people = 3, agents = 1, isRecording = true, group = aGroup(stage = MIRA.copy(isSpeaking = true), strip = listOf(TARAS, ME))),
        aGroupState(people = 6, agents = 0, group = aGroup(stage = MIRA, strip = listOf(TARAS, OKSANA.copy(note = SeatNote.CONNECTING), BOHDAN, IRYNA, ME))),
        // Pictures: cameras on, one off, the stage's speaker ringed
        aGroupState(
            people = 4,
            agents = 1,
            group = aGroup(
                stage = MIRA.copy(video = picture("mira"), isSpeaking = true),
                strip = listOf(TARAS.copy(video = picture("taras")), OKSANA, ME.copy(video = PREVIEW_LOCAL)),
                hasVideo = true,
            ),
            isCameraOn = true,
        ),
        // Taras shares his screen on the stage; Mira's picture paused, Oksana on hold
        aGroupState(
            people = 4,
            agents = 0,
            group = aGroup(
                stage = TARAS.copy(video = picture("taras", TrackSource.SCREEN_SHARE_VIDEO)),
                strip = listOf(MIRA.copy(video = picture("mira"), isStreamPaused = true), OKSANA.copy(note = SeatNote.ON_HOLD), ME),
                hasVideo = true,
            ),
        ),
        // Eight people: the strip in pages, its dots under it
        aGroupState(
            people = 8,
            agents = 0,
            group = aGroup(
                stage = MIRA.copy(video = picture("mira")),
                strip = listOf(TARAS, OKSANA, BOHDAN.copy(video = picture("bohdan")), IRYNA, LEV, SOFIIA, ME),
                hasVideo = true,
            ),
        ),
        // Alone in the room: me on the stage, waiting
        aGroupState(status = CallStatus.Waiting(agents = 1), group = aGroup(stage = ME, strip = emptyList())),
        aGroupState(
            status = CallStatus.Ended(CallEnd.EveryoneLeft, durationMs = 1_252_000),
            group = aGroup(stage = MIRA, strip = listOf(ME)),
            signalBars = null,
        ),
    )
}

private fun seat(userId: String, name: String?, isMuted: Boolean = false, isLocal: Boolean = false) = SeatState(
    userId = userId,
    name = name,
    avatarName = name ?: "Олена Коваль",
    avatarUrl = null,
    isLocal = isLocal,
    isSpeaking = false,
    isMuted = isMuted,
    note = null,
    video = null,
    isStreamPaused = false,
    heardIn = null,
)

private val MIRA = seat("@mira:spiral.md", "Мирослава Довгопрізвищенко-Коваленко")
private val TARAS = seat("@taras:spiral.md", "Taras", isMuted = true)
private val OKSANA = seat("@oksana:spiral.md", "Oksana Hrytsenko")
private val BOHDAN = seat("@bohdan:spiral.md", "Bohdan")
private val IRYNA = seat("@iryna:spiral.md", "Iryna", isMuted = true)
private val LEV = seat("@lev:spiral.md", "Lev")
private val SOFIIA = seat("@sofiia:spiral.md", "Sofiia")
private val ME = seat("@me:spiral.md", null, isLocal = true)

private fun picture(name: String, source: TrackSource = TrackSource.CAMERA) = VideoSource(
    "@$name:spiral.md:PIXEL",
    "TR_$name",
    isLocal = false,
    source = source
)

private fun aGroup(stage: SeatState, strip: List<SeatState>, hasVideo: Boolean = false) = GroupCallState(stage, strip.toImmutableList(), hasVideo)

private fun aGroupState(
    people: Int = 2,
    agents: Int = 0,
    status: CallStatus = CallStatus.Present(people, agents),
    group: GroupCallState,
    isRecording: Boolean = false,
    isCameraOn: Boolean = false,
    signalBars: Int? = 3,
) = aCallScreenState(
    status = status,
    title = "Сімейний чат",
    isRecording = isRecording,
    isCameraOn = isCameraOn,
    signalBars = signalBars,
    connectedAtMs = if (status is CallStatus.Ended) null else PREVIEW_NOW - 252_000,
    group = group,
)

/** Two calls (W7 § 8.4): the held call's pill, a ring's banner during the call, both, over video. */
class CallScreenStateTwoCallsPreviewParam : PreviewParameterProvider<CallScreenState> {
    override val values = sequenceOf(
        aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), heldCall = HeldCall("Marta Illienko")),
        aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), waitingRing = WaitingRing("ring", "Marta Illienko", null, isVideo = false)),
        aCallScreenState(
            status = CallStatus.Present(people = 2, agents = 0),
            heldCall = HeldCall("Мирослава Володимирівна Довгопрізвищенко-Коваленко"),
            waitingRing = WaitingRing("ring", "Сімейний чат — Мирослава Володимирівна Довгопрізвищенко-Коваленко", null, isVideo = true),
        ),
        aCallScreenState(
            status = CallStatus.Present(people = 2, agents = 0),
            isCameraOn = true,
            remoteVideo = PREVIEW_REMOTE,
            localVideo = PREVIEW_LOCAL,
            heldCall = HeldCall("Marta Illienko"),
        ),
    )
}

@PreviewsDayNight
@Composable
internal fun CallScreenTwoCallsPreview(@PreviewParameter(CallScreenStateTwoCallsPreviewParam::class) state: CallScreenState) = ElementPreview {
    CallScreenView(
        state = state,
        onMinimise = {},
        onOpenSettings = {},
        video = { source, _, modifier -> Box(modifier.background(if (source.isLocal) Color(0xFF556070) else Color(0xFF3A4458))) }, // raw: a stand-in
        elapsedRealtime = { PREVIEW_NOW },
    )
}

/** The PiP window (K3-7): the peer's picture, or who and how long, at a phone's PiP size. */
class CallScreenStatePipPreviewParam : PreviewParameterProvider<CallScreenState> {
    override val values = sequenceOf(
        aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), isCameraOn = true, remoteVideo = PREVIEW_REMOTE, localVideo = PREVIEW_LOCAL),
        aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), isCameraOn = true, localVideo = PREVIEW_LOCAL),
        aCallScreenState(
            status = CallStatus.Present(people = 2, agents = 0),
            title = "Мирослава Володимирівна Довгопрізвищенко-Коваленко",
            localVideo = PREVIEW_LOCAL,
        ),
        // The peer's picture paused (C4): who and how long, not a frozen frame
        aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), remoteVideo = PREVIEW_REMOTE, isRemoteVideoPaused = true),
        // Their photo, blurred behind them; the call is recorded
        aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), isRecording = true, isPeerMuted = true, localVideo = PREVIEW_LOCAL)
            .copy(avatarUrl = PHOTO),
        aCallScreenState(status = CallStatus.Reconnecting, localVideo = PREVIEW_LOCAL),
        aCallScreenState(status = CallStatus.OnHold, localVideo = PREVIEW_LOCAL),
        aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), peerNote = SeatNote.WAITING_FOR_KEYS, localVideo = PREVIEW_LOCAL),
        aCallScreenState(
            status = CallStatus.Present(people = 0, agents = 1),
            title = "Помічник",
            avatarId = "@assistant-olena:spiral.md",
            peer = CallPeer("@assistant-olena:spiral.md", isAgent = true),
            localVideo = PREVIEW_LOCAL,
        ),
        // A group: whoever has the stage, the others small under them
        aGroupState(
            people = 7,
            agents = 1,
            group = aGroup(stage = TARAS, strip = listOf(MIRA.copy(avatarUrl = PHOTO), OKSANA, BOHDAN.copy(avatarUrl = PHOTO), IRYNA, LEV, ME)),
            isCameraOn = true,
        ),
        aGroupState(people = 3, group = aGroup(stage = OKSANA.copy(note = SeatNote.RECONNECTING), strip = listOf(TARAS, ME)), isCameraOn = true),
        aGroupState(status = CallStatus.Waiting(agents = 1), group = aGroup(stage = ME, strip = emptyList()), isCameraOn = true),
    )
}

@PreviewsDayNight
@Composable
internal fun CallScreenPipPreview(@PreviewParameter(CallScreenStatePipPreviewParam::class) state: CallScreenState) = ElementPreview {
    PipWindow(state, width = 180.dp, height = 320.dp)
}

/** Any address draws the previews' one photo. */
private const val PHOTO = "mxc://spiral.md/photo"

/** The same window as the person may have it: the smallest, stretched, and of a stage that lies on its side. */
@PreviewsDayNight
@Composable
internal fun CallScreenPipSizesPreview() = ElementPreview {
    val state = aCallScreenState(status = CallStatus.Present(people = 2, agents = 0), title = "Олена Коваль", isCameraOn = true, localVideo = PREVIEW_LOCAL)
    val group = aGroupState(people = 7, agents = 1, group = aGroup(stage = TARAS, strip = listOf(MIRA, OKSANA, BOHDAN, IRYNA, LEV, ME)), isCameraOn = true)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PipWindow(state, width = 108.dp, height = 192.dp)
            PipWindow(state.copy(status = CallStatus.Reconnecting), width = 108.dp, height = 192.dp)
            PipWindow(group, width = 108.dp, height = 192.dp)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PipWindow(state.copy(avatarUrl = PHOTO), width = 240.dp, height = 380.dp)
            PipWindow(state, width = 240.dp, height = 135.dp)
            PipWindow(group, width = 257.dp, height = 108.dp)
        }
    }
}

@Composable
private fun PipWindow(state: CallScreenState, width: Dp, height: Dp) = Box(Modifier.size(width, height)) {
    CallScreenView(
        state = state,
        onMinimise = {},
        onOpenSettings = {},
        isInPip = true,
        video = { source, _, modifier -> Box(modifier.background(if (source.isLocal) Color(0xFF556070) else Color(0xFF3A4458))) }, // raw: a stand-in
        elapsedRealtime = { PREVIEW_NOW },
    )
}

@PreviewsDayNight
@Composable
internal fun CallScreenGroupPreview(@PreviewParameter(CallScreenStateGroupPreviewParam::class) state: CallScreenState) = ElementPreview {
    CallScreenView(
        state = state,
        onMinimise = {},
        onOpenSettings = {},
        video = { source, _, modifier -> Box(modifier.background(previewPicture(source))) },
        elapsedRealtime = { PREVIEW_NOW },
    )
}

/** A stand-in for a picture: the previews have no camera; a shared screen is lighter. */
private fun previewPicture(source: VideoSource) = when {
    source.isLocal -> Color(0xFF556070) // raw: a stand-in
    source.source == TrackSource.SCREEN_SHARE_VIDEO -> Color(0xFF8C96A8) // raw: a stand-in
    else -> Color(0xFF3A4458) // raw: a stand-in
}

@PreviewsDayNight
@Composable
internal fun CallScreenViewPreview(@PreviewParameter(CallScreenStatePreviewParam::class) state: CallScreenState) = ElementPreview {
    CallScreenView(
        state = state,
        onMinimise = {},
        onOpenSettings = {},
        // A stand-in for a picture: the previews have no camera
        video = { source, _, modifier -> Box(modifier.background(if (source.isLocal) Color(0xFF556070) else Color(0xFF3A4458))) }, // raw: a stand-in
        elapsedRealtime = { PREVIEW_NOW },
    )
}

class CallBarStatePreviewParam : PreviewParameterProvider<CallBarState> {
    override val values = sequenceOf(
        CallBarState(
            title = "Mira Testova",
            connectedAtMs = PREVIEW_NOW - 252_000,
            end = null,
            isMuted = false,
            isMicrophoneBlocked = false,
            isRecording = false
        ),
        CallBarState(
            title = "Design team",
            connectedAtMs = PREVIEW_NOW - 3_752_000,
            end = null,
            isMuted = true,
            isMicrophoneBlocked = false,
            isRecording = true
        ),
        CallBarState(title = "Mira Testova", connectedAtMs = null, end = null, isMuted = false, isMicrophoneBlocked = false, isRecording = false),
        CallBarState(
            title = "Mira Testova",
            connectedAtMs = PREVIEW_NOW - 252_000,
            end = CallEnd.RemoteEnded,
            isMuted = false,
            isMicrophoneBlocked = false,
            isRecording = false
        ),
        // Android records silence for us (C6): the same mark as muted
        CallBarState(
            title = "Mira Testova",
            connectedAtMs = PREVIEW_NOW - 252_000,
            end = null,
            isMuted = false,
            isMicrophoneBlocked = true,
            isRecording = false
        ),
        // Ended while muted: the mark goes with the call
        CallBarState(
            title = "Mira Testova",
            connectedAtMs = PREVIEW_NOW - 252_000,
            end = CallEnd.RemoteEnded,
            isMuted = true,
            isMicrophoneBlocked = false,
            isRecording = false
        ),
    )
}

@PreviewsDayNight
@Composable
internal fun CallBarPreview(@PreviewParameter(CallBarStatePreviewParam::class) state: CallBarState) = ElementPreview {
    CallBar(state = state, onClick = {}, elapsedRealtime = { PREVIEW_NOW })
}
