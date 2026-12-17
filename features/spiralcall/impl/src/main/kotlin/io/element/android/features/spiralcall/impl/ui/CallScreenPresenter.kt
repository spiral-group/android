/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallParticipant
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.GroupSeat
import io.element.android.features.spiralcall.core.GroupStageLayout
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.core.fallbackName
import io.element.android.features.spiralcall.core.groupStage
import io.element.android.features.spiralcall.core.note
import io.element.android.features.spiralcall.impl.audio.AudioRoute
import io.element.android.features.spiralcall.impl.audio.CallAudio
import io.element.android.features.spiralcall.impl.registry.CallClock
import io.element.android.features.spiralcall.impl.registry.CallRegistry
import io.element.android.features.spiralcall.impl.registry.CallSnapshot
import io.element.android.libraries.architecture.Presenter
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * The call screen (W7 § 2, § 9, iOS `NativeCallScreenViewModel`): it owns nothing and renders call [callId] as the registry
 * has it, its last state kept once the registry lets the call go, so the end is still said. [callId] is null while the
 * screen still starts its call; [startAlert] is why that start failed. [isOwnCall] is whether the screen started or answered
 * call `id` itself, or showed it before a recreation: such a call's end is said even when it came before the screen's first
 * frame, as iOS's screen says the end of the session it was made for.
 */
class CallScreenPresenter(
    private val callId: StateFlow<String?>,
    private val startAlert: StateFlow<CallAlert?>,
    private val registry: CallRegistry,
    private val audio: CallAudio,
    private val clock: CallClock,
    private val hasCameraPermission: () -> Boolean,
    /** End while the call still starts: the screen gives its start up, so it never rings anybody after the person hung up. */
    private val onEndWhileStarting: () -> Unit,
    /** Accept on the banner of ring [id]: the screen answers it from its visible activity, and shows that call once it is on. */
    private val onAnswerWaiting: (id: String) -> Unit = {},
    /** A group's names and pictures. */
    private val members: CallMembers = CallMembers { _, _ -> flowOf(emptyMap()) },
    private val isOwnCall: (id: String) -> Boolean = { false },
) : Presenter<CallScreenState> {
    @Composable
    override fun present(): CallScreenState {
        val coroutineScope = rememberCoroutineScope()
        val id by callId.collectAsState()
        val calls by registry.calls.collectAsState()
        val ended by registry.ended.collectAsState()
        val startProblem by startAlert.collectAsState()
        val routes by audio.routes.collectAsState()
        val slots by registry.slots.collectAsState()
        val ringing by registry.waitingRing.collectAsState()
        val isSilenced by audio.isMicrophoneSilenced.collectAsState()

        // Plain memory, not state: what the screen saw last and when it ended are read where they are written
        val memory = remember(id) { Memory() }
        // A call this screen followed, or its own, that ended and was let go between two frames says its end from the registry's
        // last ones; a stale notification's or bar's screen, opened on a call that ended before it saw it, says nothing and closes
        val live = id?.let { calls[it] ?: ended[it]?.takeIf { memory.lastSeen != null || isOwnCall(it.id) } }
        if (live != null) memory.lastSeen = live
        val call = live ?: memory.lastSeen

        // Each call's own: a screen that comes to show another call (a swap, an answer, the held one resumed) starts afresh
        var shouldClose by remember(id) { mutableStateOf(false) }
        var isRoutePickerShown by remember(id) { mutableStateOf(false) }
        var isCameraPermissionRequested by remember(id) { mutableStateOf(false) }
        var isCameraDenied by remember(id) { mutableStateOf(false) }
        var isDowngradeSaid by remember(id) { mutableStateOf(false) }

        val session = call?.state
        val end = session?.end
        if (end != null && memory.endedAtMs == null) memory.endedAtMs = clock.now()

        // How long the end is said (W7 § 2); a failure leaves with its alert, after OK or 3 s
        LaunchedEffect(end) {
            if (end == null) return@LaunchedEffect
            delay(end.lingerMs() ?: FAILED_ALERT_MS)
            shouldClose = true
        }
        // A start that failed says why; there is no call to stay for, so the screen leaves when it is read
        LaunchedEffect(startProblem) {
            if (startProblem is CallAlert.Failed) {
                delay(FAILED_ALERT_MS)
                shouldClose = true
            }
        }

        val alert = when {
            startProblem != null -> startProblem
            end is CallEnd.Failed -> CallAlert.Failed(end.failure)
            isCameraDenied -> CallAlert.CameraDenied
            session?.didDowngradeToAudio == true && !isDowngradeSaid -> CallAlert.CameraFailed
            else -> null
        }

        fun setCamera(enabled: Boolean) {
            val callId = id ?: return
            coroutineScope.launch { registry.session(callId)?.setCamera(enabled) }
        }

        fun handle(event: CallScreenEvent) {
            val callId = id
            when (event) {
                CallScreenEvent.ToggleMicrophone -> if (callId != null && session != null) {
                    coroutineScope.launch { registry.session(callId)?.setMicrophone(!session.isMicrophoneWanted) }
                }
                CallScreenEvent.ToggleCamera -> when {
                    session == null -> Unit
                    session.isCameraEnabled -> setCamera(false)
                    // The camera is asked for at the first video (W7 § 10.2)
                    !hasCameraPermission() -> isCameraPermissionRequested = true
                    else -> setCamera(true)
                }
                is CallScreenEvent.CameraPermission -> {
                    isCameraPermissionRequested = false
                    if (event.isGranted) setCamera(true) else isCameraDenied = true
                }
                CallScreenEvent.SwitchCamera -> if (callId != null) coroutineScope.launch { registry.session(callId)?.switchCamera() }
                CallScreenEvent.ToggleSpeaker -> if (routes.hasExternal) {
                    isRoutePickerShown = true
                } else {
                    audio.selectRoute(if (routes.selected == AudioRoute.Speaker) AudioRoute.Earpiece else AudioRoute.Speaker)
                }
                is CallScreenEvent.SelectRoute -> {
                    isRoutePickerShown = false
                    audio.selectRoute(event.route)
                }
                CallScreenEvent.DismissRoutes -> isRoutePickerShown = false
                CallScreenEvent.HangUp -> if (callId != null) {
                    // A call already over, or gone, has nothing left to hang up: End leaves its screen
                    if (calls[callId]?.state?.isOver == false) registry.hangUp(callId) else shouldClose = true
                } else {
                    onEndWhileStarting()
                    shouldClose = true
                }
                CallScreenEvent.Swap -> registry.swap()
                CallScreenEvent.AnswerWaiting -> ringing?.let { onAnswerWaiting(it.id) }
                CallScreenEvent.DeclineWaiting -> ringing?.let { ring -> coroutineScope.launch { registry.decline(ring.id, null) } }
                CallScreenEvent.DismissAlert -> when (alert) {
                    is CallAlert.Failed, CallAlert.MicrophoneDenied, CallAlert.PhoneCallActive -> shouldClose = true
                    CallAlert.CameraDenied -> isCameraDenied = false
                    CallAlert.CameraFailed -> isDowngradeSaid = true
                    null -> Unit
                }
            }
        }

        // The pill only on the active call's screen, naming the call parked behind it (W7 § 8.4)
        val active = slots.active?.takeUnless { it.id in slots.ending }
        val parked = slots.held?.takeUnless { it.id in slots.ending }
        val heldCall = parked?.takeIf { id != null && active?.id == id && end == null }?.let { calls[it.id] }?.let { HeldCall(it.title) }
        val scope = call?.scope ?: CallScope.DIRECT
        val tiles = session?.derived?.videoTiles.orEmpty()
        // A group's stage is the session's (GroupStage.kt): the screen draws whom the top layer goes to, never its own pick
        val layout = session?.derived?.takeIf { scope == CallScope.GROUP }?.let { groupStage(it.participants, it.videoTiles, session.stagedUserId) }
        // Followed, not read once: in a room opened cold a name comes after the roster, and replaces the id's fallback
        val sessionId = call?.sessionId
        val roomId = call?.roomId?.takeIf { scope == CallScope.GROUP }
        val profiles by remember(sessionId, roomId) {
            if (sessionId != null && roomId != null) members.profiles(sessionId, roomId) else flowOf(emptyMap())
        }.collectAsState(emptyMap())
        fun seat(seat: GroupSeat) = seat.toState(profiles, isLive = end == null)
        // A 1:1 peer's picture keeps the stage while the SFU pauses it, veiled, so the call stays a video call (iOS's tile keeps
        // its source); a group's PiP picks among pictures that aren't paused
        val peerTile = tiles.firstOrNull { !it.participant.isLocal && it.participant.isVideoEnabled && it.source != null }.takeIf { layout == null }
        val remoteVideo = if (layout != null) {
            pipVideo(layout) ?: tiles.firstOrNull { !it.participant.isLocal && it.participant.isVideoEnabled && !it.isStreamPaused }?.source
        } else {
            peerTile?.source
        }
        return CallScreenState(
            title = call?.title.orEmpty(),
            avatarUrl = call?.avatarUrl,
            avatarId = call?.roomId?.value.orEmpty(),
            status = call?.let { it.state.status(scope, it.isRoomEncrypted, memory.endedAtMs) } ?: CallStatus.Connecting(isEncrypted = false),
            connectedAtMs = session?.connectedAtMs,
            signalBars = session?.derived?.connectionQuality?.signalBars?.takeIf { session.state == CallState.CONNECTED && end == null },
            isRecording = session?.derived?.isRecording == true && end == null,
            isEncrypted = call?.isRoomEncrypted == true,
            isMuted = session?.isMicrophoneWanted == false,
            isMicrophoneBlocked = isSilenced && session?.isMicrophoneWanted == true,
            audioRoutes = routes,
            isRoutePickerShown = isRoutePickerShown,
            isCameraOn = session?.isCameraEnabled == true,
            remoteVideo = remoteVideo.takeIf { end == null },
            isRemoteVideoPaused = peerTile?.isStreamPaused == true && end == null,
            // The peer by the call's kind, as the call's own presence reads it (CallLifecycle.onPresence): a person in a person's call,
            // the assistant in one's assistant call. An assistant that joins a person's call has its own key; its wait isn't the peer's
            isPeerWaitingForKeys = layout == null && end == null && session?.state == CallState.CONNECTED &&
                session.derived?.participants.orEmpty().any {
                    !it.isLocal && it.isAgent == (scope == CallScope.ASSISTANT) && it.mediaState == CallParticipant.MediaState.WAITING_FOR_KEYS
                },
            localVideo = tiles.firstOrNull { it.participant.isLocal }?.source.takeIf { session?.isCameraEnabled == true && end == null },
            isOwnPictureMirrored = session?.isFrontCamera != false,
            didStopCameraInBackground = session?.didStopCameraInBackground == true && end == null,
            alert = alert,
            isCameraPermissionRequested = isCameraPermissionRequested,
            // A screen opened for a call that is over and gone (a stale notification or bar) has nothing to show
            shouldClose = shouldClose || id != null && call == null,
            heldCall = heldCall,
            waitingRing = ringing.takeIf { id != null && end == null },
            group = layout?.let { GroupCallState(it.stage?.let(::seat), it.strip.map(::seat).toImmutableList(), hasVideo = it.hasVideo && end == null) },
            eventSink = ::handle,
        )
    }

    /**
     * What a group's PiP window shows (iOS `pictureInPictureContent`): the stage's picture, else a speaking person's, else
     * anyone's; never one's own. None leaves the window to the room's face.
     */
    private fun pipVideo(layout: GroupStageLayout): VideoSource? {
        val pictures = (listOfNotNull(layout.stage) + layout.strip).filter { !it.participant.isLocal && it.video != null && !it.isStreamPaused }
        val staged = layout.stage?.takeIf { it in pictures }
        return (staged ?: pictures.firstOrNull { it.participant.isSpeaking } ?: pictures.firstOrNull())?.video
    }

    private fun GroupSeat.toState(profiles: Map<String, MemberProfile>, isLive: Boolean): SeatState {
        val name = profiles[participant.userId]?.displayName ?: fallbackName(participant.userId)
        return SeatState(
            userId = participant.userId,
            name = name.takeUnless { participant.isLocal },
            avatarName = name,
            avatarUrl = profiles[participant.userId]?.avatarUrl,
            isLocal = participant.isLocal,
            isSpeaking = participant.isSpeaking && isLive,
            // A hold outranks the muted mark: the microphone is muted under it
            isMuted = !participant.isAudioEnabled && !participant.isOnHold,
            note = participant.note,
            // Over, the pictures go: their renderers are let go with the call
            video = video.takeIf { isLive },
            isStreamPaused = isStreamPaused,
        )
    }

    private class Memory {
        var lastSeen: CallSnapshot? = null
        var endedAtMs: Long? = null
    }
}
