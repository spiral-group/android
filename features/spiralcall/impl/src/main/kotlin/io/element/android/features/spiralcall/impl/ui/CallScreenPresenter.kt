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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.CallParticipant
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.GroupSeat
import io.element.android.features.spiralcall.core.GroupStageLayout
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.core.fallbackName
import io.element.android.features.spiralcall.core.groupStage
import io.element.android.features.spiralcall.core.note
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantControls
import io.element.android.features.spiralcall.impl.audio.AudioRoute
import io.element.android.features.spiralcall.impl.audio.CallAudio
import io.element.android.features.spiralcall.impl.language.CallLanguages
import io.element.android.features.spiralcall.impl.language.NeighbourLanguages
import io.element.android.features.spiralcall.impl.registry.CallClock
import io.element.android.features.spiralcall.impl.registry.CallRegistry
import io.element.android.features.spiralcall.impl.registry.CallSnapshot
import io.element.android.features.spiralcall.impl.session.RingRefusals
import io.element.android.features.spiralcall.impl.session.ShownCapsuleEvent
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsCall
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsEvent
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsSection
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsUi
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsUiState
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallParty
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCapsuleEvent
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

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
    /** Whether the person has already said no to the camera's question: it is then asked only at a tap on the camera's button. */
    private val isCameraRefused: () -> Boolean = { false },
    /** Whether the phone is unlocked: the system's question isn't shown over the lock screen. */
    private val isUnlocked: StateFlow<Boolean> = MutableStateFlow(true),
    /** End while the call still starts: the screen gives its start up, so it never rings anybody after the person hung up. */
    private val onEndWhileStarting: () -> Unit,
    /** Accept on the banner of ring [id]: the screen answers it from its visible activity, and shows that call once it is on. */
    private val onAnswerWaiting: (id: String) -> Unit = {},
    /** A group's names and pictures. */
    private val members: CallMembers = CallMembers { _, _ -> flowOf(emptyMap()) },
    private val isOwnCall: (id: String) -> Boolean = { false },
    /** Sets a refused ring's person aside, on [CallScreenEvent.CallAnyway]. */
    private val refusals: RingRefusals = RingRefusals { _, _, _ -> Result.failure(IllegalStateException("Nothing to set aside with")) },
    /** The call that rang nobody, placed again. */
    private val onCallAgain: (CallSnapshot) -> Unit = {},
    /** A refused call's end from its notification (D9), shown while the screen has no call: the registry let that end go. */
    private val endNotice: StateFlow<EndNotice?> = MutableStateFlow(null),
    /** «Call anyway» on [endNotice]'s alert: a fresh call to its room, through the normal start. */
    private val onCallAgainFromNotice: (EndNotice) -> Unit = {},
    /** «Call anyway» on [endNotice]'s alert was tapped and waits for the notice's account and room to be checked. */
    private val isNoticeTapWaiting: StateFlow<Boolean> = MutableStateFlow(false),
    /** The alert of a refused call's end shows, for that call's account and room; null once none does. */
    private val onEndAlertShown: (Pair<SessionId, RoomId>?) -> Unit = {},
    /** The person's own language and what the lists offer. */
    private val languages: CallLanguages,
    /** The Agent Center's side of the translation, for a test; null is the call's own [assistants]. */
    private val assistant: OwnAssistant? = null,
    /** The assistants' pill and sheet; null in a test of a call without them. */
    private val assistants: AssistantsSection? = null,
    /** The interpreter's other languages; null in a test of a call without it. */
    private val neighbours: NeighbourLanguages? = null,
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
        val notice by endNotice.collectAsState()
        val isNoticeTapPending by isNoticeTapWaiting.collectAsState()
        val isPhoneUnlocked by isUnlocked.collectAsState()

        // Plain memory, not state: what the screen saw last and when it ended are read where they are written
        val memory = remember(id) { Memory() }
        // A call this screen followed, or its own, that ended and was let go between two frames says its end from the registry's
        // last ones; a stale notification's or bar's screen, opened on a call that ended before it saw it, says nothing and closes
        val live = id?.let { calls[it] ?: ended[it]?.takeIf { memory.lastSeen != null || isOwnCall(it.id) } }
        if (live != null) memory.lastSeen = live
        val call = live ?: memory.lastSeen
        val shownNotice = notice?.takeIf { id == null }

        // Each call's own: a screen that comes to show another call (a swap, an answer, the held one resumed) starts afresh
        var shouldClose by remember(id) { mutableStateOf(false) }
        var isRoutePickerShown by remember(id) { mutableStateOf(false) }
        var isCameraPermissionRequested by remember(id) { mutableStateOf(false) }
        // The person's own tap asks, and the system may answer it without a question: it asks no more after two refusals
        var isCameraTapped by remember(id) { mutableStateOf(false) }
        var isCameraDenied by remember(id) { mutableStateOf(false) }
        var isDowngradeSaid by remember(id) { mutableStateOf(false) }
        var isSettingAside by remember(id) { mutableStateOf(false) }
        var isSetAsideFailed by remember(id) { mutableStateOf(false) }

        val session = call?.state
        val end = session?.end
        if (end != null && memory.endedAtMs == null) memory.endedAtMs = clock.now()

        // Whom the ring was refused over, until the person calling decided
        val refusal = session?.ringRefusal.takeIf { end == CallEnd.Failed(CallFailure.RING_REFUSED) && !isSetAsideFailed }

        // How long the end is said (W7 § 2); a failure leaves with its alert, after OK or 3 s. A ring that couldn't be placed says what to do
        // about it, so it waits to be read: for the decision, or for Close
        LaunchedEffect(end, refusal) {
            if (end == null || refusal != null || end == CallEnd.Failed(CallFailure.RING_KEYS_NOT_SHARED)) return@LaunchedEffect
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

        val scope = call?.scope ?: CallScope.DIRECT
        // Followed, not read once: in a room opened cold a name comes after the roster, and replaces the id's fallback
        val sessionId = call?.sessionId
        // A 1:1 call's screen names somebody besides its peer only for a translation. Its assistants are there before it tells anything, so
        // that whose they are is known by then
        val translation = session?.translation?.takeIf { end == null }
        val participants = session?.derived?.participants.orEmpty()
        val hasAssistants = participants.any { it.isAgent }
        // My own assistant's page from the first frame, before anybody answered, so that nothing moves when it does; a person who joins makes
        // it a call with them (iOS question 383), and one with somebody else's assistant is an ordinary call. Whom the call is with is Rust's
        val party = session?.party ?: SpiralCallParty()
        val isAssistantPage = party.areOwn && participants.none { !it.isLocal && !it.isAgent }
        if (scope != CallScope.GROUP) peerOf(participants, party)?.let { memory.peer = it }
        if (hasAssistants || translation?.isButtonVisible == true || session?.capsule != null) memory.namesOthers = true
        val roomId = call?.roomId?.takeIf { scope == CallScope.GROUP || memory.namesOthers }
        val profiles by remember(sessionId, roomId) {
            if (sessionId != null && roomId != null) members.profiles(sessionId, roomId) else flowOf(emptyMap())
        }.collectAsState(emptyMap())

        var isLanguagePageShown by rememberSaveable(id) { mutableStateOf(false) }
        var isNeighbourPageShown by rememberSaveable(id) { mutableStateOf(false) }
        var languageReads by remember(id) { mutableIntStateOf(0) }
        var isLanguageReadFailed by remember(id) { mutableStateOf(false) }
        // It doesn't come up again once that person leaves
        LaunchedEffect(call != null && !isAssistantPage) { if (call != null && !isAssistantPage) isNeighbourPageShown = false }
        val isAnyLanguagePageShown = isLanguagePageShown || isNeighbourPageShown
        val wantsLanguages = memory.namesOthers || isAnyLanguagePageShown
        val offer by remember(wantsLanguages) { if (wantsLanguages) languages.offer else flowOf(null) }.collectAsState(null)
        // The call reads the catalog by itself; the page asks for a read of its own when it opens with nothing to show, and at Retry
        LaunchedEffect(isAnyLanguagePageShown, languageReads, sessionId) {
            if (!isAnyLanguagePageShown || sessionId == null || offer != null) return@LaunchedEffect
            isLanguageReadFailed = false
            isLanguageReadFailed = !languages.load(sessionId)
        }
        val names = remember(profiles, offer) { CallNames(profiles, offer, languages) }
        val capsule = session?.capsule?.takeIf { end == null }
        val capsuleNames = capsule?.let { namesFor(it, names) }
        val controls = id?.let(registry::translationOf)
        val assistantControls = id?.let(registry::assistantsOf)
        val assistantsUi = assistants?.present(
            callId = id,
            call = AssistantsCall(
                assistants = session?.assistants?.takeIf { end == null },
                translation = translation,
                isAwaited = when {
                    end != null -> memory.hasButton
                    // The screen still starts its call: «Assistant» has its place, or hang-up would move once the call is there
                    id == null -> shownNotice == null
                    else -> assistantControls != null && session?.assistants == null && session?.isWithoutAssistants != true
                },
                keepsPillPlace = end != null && memory.hasPill,
                isRinging = session?.connectedAtMs == null,
                controls = assistantControls,
                listenTo = { controls?.listenTo(it) },
                showLanguages = { isLanguagePageShown = true },
                isAssistantPage = isAssistantPage,
                showNeighbourLanguages = { isNeighbourPageShown = true },
            ),
            names = names,
        )
        if (end == null) {
            memory.hasButton = assistantsUi?.state?.run { button != null || stage?.hasButton == true } == true
            memory.hasPill = assistantsUi?.state?.pill != null
        }
        val neighbour = session?.assistants?.pocket?.neighbour
        val neighbourOffer by remember(isNeighbourPageShown, neighbour) {
            if (isNeighbourPageShown) neighbours?.offer(neighbour) ?: flowOf(null) else flowOf(null)
        }.collectAsState(null)
        val assistant = this.assistant ?: assistantsUi?.takeIf { it.state.button?.isEnabled == true }?.let { CallOwnAssistant(it, assistantControls) }

        // Told to the call as well: a screen made anew for it (from the bar, the notification) neither asks nor says it again
        fun downgradeSaid() {
            isDowngradeSaid = true
            id?.let(registry::session)?.downgradeSaid()
        }

        // A video call that came on without its camera because nobody asked for it yet: a ring answered from a headset, a banner or the
        // lock screen, or with the microphone allowed in an earlier call. It is asked for here, whichever way the call was answered,
        // rather than called broken
        val isCameraUnsaid = session?.didDowngradeToAudio == true && !isDowngradeSaid && end == null
        val isCameraUnasked = isCameraUnsaid && !hasCameraPermission() && !isCameraRefused()
        LaunchedEffect(id, isCameraUnasked, isPhoneUnlocked) {
            if (isCameraUnasked && isPhoneUnlocked) isCameraPermissionRequested = true
        }
        // Refused before: the person knows, and their button shows it off. A tap on it says where the access is (as iPhone, 2026-12-28)
        val isCameraKnownRefused = isCameraUnsaid && !isCameraUnasked && !hasCameraPermission()
        LaunchedEffect(id, isCameraKnownRefused) {
            if (isCameraKnownRefused) downgradeSaid()
        }

        val alert = when {
            startProblem != null -> startProblem
            shownNotice != null -> shownNotice.alert
            isSetAsideFailed -> CallAlert.Failed(CallFailure.COULD_NOT_CONNECT_TO_CALL)
            refusal != null && call != null -> refusal.alert(call, profiles)
            end is CallEnd.Failed -> CallAlert.Failed(end.failure)
            // Hung up while the question stood: its answer says nothing over the call's end
            isCameraDenied && end == null -> CallAlert.CameraDenied
            // Allowed, but the system's answer isn't here yet: the question still stands for it
            isCameraUnsaid && !isCameraPermissionRequested && hasCameraPermission() -> CallAlert.CameraFailed
            else -> null
        }

        // The person sees a refused call's end here: its notification has had its say (D9)
        val endAlertRoom = when {
            alert !is CallAlert.RingRefused && alert != CallAlert.Failed(CallFailure.RING_KEYS_NOT_SHARED) -> null
            call != null -> call.sessionId to call.roomId
            else -> shownNotice?.let { it.sessionId to it.roomId }
        }
        LaunchedEffect(endAlertRoom) { onEndAlertShown(endAlertRoom) }

        fun setCamera(enabled: Boolean) {
            val callId = id ?: return
            coroutineScope.launch { registry.session(callId)?.setCamera(enabled) }
        }

        fun callAnyway() {
            if (call == null) {
                shownNotice?.takeIf { it.canCallAnyway }?.let(onCallAgainFromNotice)
                return
            }
            if (refusal == null || isSettingAside) return
            // One's own unverified device is looked at in Settings, never accepted from here
            if (refusal.isOwnDevice(call)) return
            isSettingAside = true
            coroutineScope.launch {
                refusals.setAside(call.sessionId, call.roomId, refusal)
                    .onSuccess { onCallAgain(call) }
                    .onFailure {
                        Timber.w("The refused ring couldn't be set aside: %s", it.javaClass.simpleName)
                        isSetAsideFailed = true
                    }
                isSettingAside = false
            }
        }

        fun runCapsuleAction(capsuleId: Long) {
            val shown = session?.capsule?.takeIf { it.id == capsuleId } ?: return
            controls?.capsuleDone(capsuleId)
            when (val event = shown.event) {
                is SpiralCapsuleEvent.Available -> controls?.listenTo(event.language)
                is SpiralCapsuleEvent.Stopped -> assistant?.continueTranslation(event.language)
                is SpiralCapsuleEvent.ToolSwitchedOn -> assistant?.undoTool()
                is SpiralCapsuleEvent.TranslatingYou -> isLanguagePageShown = true
                is SpiralCapsuleEvent.OwnTranslating -> Unit
            }
        }

        fun handle(event: CallScreenEvent) {
            val callId = id
            when (event) {
                CallScreenEvent.ToggleMicrophone -> if (callId != null && session != null) {
                    coroutineScope.launch { registry.session(callId)?.setMicrophone(!session.isMicrophoneWanted) }
                }
                CallScreenEvent.ToggleCamera -> when {
                    session == null -> Unit
                    session.isCameraOn -> setCamera(false)
                    // The camera is asked for at the first video (W7 § 10.2)
                    !hasCameraPermission() -> {
                        isCameraTapped = !isCameraRefused()
                        isCameraPermissionRequested = true
                    }
                    else -> setCamera(true)
                }
                // The answer is for the call that asked: another one taken under the system's question never gets its camera
                is CallScreenEvent.CameraPermission -> if (isCameraPermissionRequested) {
                    downgradeSaid()
                    isCameraPermissionRequested = false
                    // Whoever has just said no is told nothing more. Told is a tap that the system answered by itself: its answer changed nothing
                    if (event.isGranted) setCamera(true) else isCameraDenied = isCameraTapped && !isCameraRefused()
                    isCameraTapped = false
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
                    is CallAlert.Failed, is CallAlert.RingRefused, CallAlert.MicrophoneDenied, CallAlert.PhoneCallActive -> shouldClose = true
                    CallAlert.CameraDenied -> {
                        isCameraDenied = false
                        downgradeSaid()
                    }
                    CallAlert.CameraFailed -> downgradeSaid()
                    null -> Unit
                }
                CallScreenEvent.CallAnyway -> callAnyway()
                CallScreenEvent.TranslateMenuShown -> controls?.markLanguagesSeen()
                is CallScreenEvent.Listen -> controls?.listenTo(event.language)
                is CallScreenEvent.ContinueTranslation -> assistant?.continueTranslation(event.language)
                CallScreenEvent.OpenOwnAssistant -> assistant?.open()
                is CallScreenEvent.Speak -> {
                    isLanguagePageShown = false
                    if (assistantsUi?.takeLanguage(event.language) != true) coroutineScope.launch { languages.pick(event.language) }
                }
                CallScreenEvent.ShowSpokenLanguages -> isLanguagePageShown = true
                CallScreenEvent.DismissSpokenLanguages -> isLanguagePageShown = false
                CallScreenEvent.RetryLanguages -> languageReads++
                is CallScreenEvent.PickNeighbour -> {
                    isNeighbourPageShown = false
                    assistantControls?.pickNeighbour(event.language)
                }
                CallScreenEvent.DismissNeighbourLanguages -> isNeighbourPageShown = false
                is CallScreenEvent.RunCapsuleAction -> runCapsuleAction(event.id)
                is CallScreenEvent.Assistants -> assistantsUi?.eventSink?.invoke(event.event)
            }
        }

        // The pill only on the active call's screen, naming the call parked behind it (W7 § 8.4)
        val active = slots.active?.takeUnless { it.id in slots.ending }
        val parked = slots.held?.takeUnless { it.id in slots.ending }
        val heldCall = parked?.takeIf { id != null && active?.id == id && end == null }?.let { calls[it.id] }?.let { HeldCall(it.title) }
        val tiles = session?.derived?.videoTiles.orEmpty()
        // A group's stage is the session's (GroupStage.kt): the screen draws whom the top layer goes to, never its own pick
        val layout = session?.derived?.takeIf { scope == CallScope.GROUP }?.let { groupStage(it.participants, it.videoTiles, session.stagedUserId) }
        fun heardIn(userId: String) = translation?.heardIn?.get(userId)?.let(names::label)
        fun seat(seat: GroupSeat) = seat.toState(profiles, isLive = end == null, heardIn = heardIn(seat.participant.userId))
        // A 1:1 peer's picture keeps the stage while the SFU pauses it, veiled, so the call stays a video call (iOS's tile keeps
        // its source); a group's PiP picks among pictures that aren't paused
        val peerTile = tiles.firstOrNull { !it.participant.isLocal && it.participant.isVideoEnabled && it.source != null }.takeIf { layout == null }
        val remoteVideo = if (layout != null) {
            pipVideo(layout) ?: tiles.firstOrNull { !it.participant.isLocal && it.participant.isVideoEnabled && !it.isStreamPaused }?.source
        } else {
            peerTile?.source
        }
        // Whom the call is with: the assistants Rust names, or the people. Another assistant in it has its own key; its wait isn't the peer's
        val peers = session?.derived?.participants.orEmpty().filter {
            layout == null && end == null && session?.state == CallState.CONNECTED &&
                if (scope == CallScope.ASSISTANT) it.userId in party.agents else !it.isLocal && !it.isAgent
        }
        return CallScreenState(
            title = call?.title ?: shownNotice?.title.orEmpty(),
            avatarUrl = call?.avatarUrl,
            // An assistant's picture is known by its own id: with none of its own it is still an assistant's, not a letter, whosever it is
            avatarId = party.agents.firstOrNull() ?: (call?.roomId ?: shownNotice?.roomId)?.value.orEmpty(),
            peer = memory.peer,
            ownUserId = call?.sessionId?.value,
            status = call?.let { it.state.status(scope, it.isRoomEncrypted, memory.endedAtMs) }
                ?: shownNotice?.let { CallStatus.Ended(it.end, durationMs = null) }
                ?: CallStatus.Connecting(isEncrypted = false),
            connectedAtMs = session?.connectedAtMs,
            signalBars = session?.derived?.connectionQuality?.signalBars?.takeIf { session.state == CallState.CONNECTED && end == null },
            isRecording = session?.derived?.isRecording == true && end == null,
            isEncrypted = call?.isRoomEncrypted == true,
            isMuted = session?.isMicrophoneWanted == false,
            isMicrophoneBlocked = isSilenced && session?.isMicrophoneWanted == true,
            audioRoutes = routes,
            isRoutePickerShown = isRoutePickerShown,
            isCameraOn = session?.isCameraOn == true,
            remoteVideo = remoteVideo.takeIf { end == null },
            isRemoteVideoPaused = peerTile?.isStreamPaused == true && end == null,
            peerNote = peers.firstNotNullOfOrNull { it.note },
            isPeerMuted = scope != CallScope.ASSISTANT && peers.isNotEmpty() && peers.all { it.note == null && !it.isAudioEnabled },
            localVideo = tiles.firstOrNull { it.participant.isLocal }?.source.takeIf { session?.isCameraEnabled == true && end == null },
            isOwnPictureMirrored = session?.isFrontCamera != false,
            didStopCameraInBackground = session?.didStopCameraInBackground == true && end == null,
            alert = alert,
            // A tap the screen is acting on: the refused person being set aside, or a notice's account still being checked
            isCallAnywayBusy = isSettingAside || shownNotice != null && isNoticeTapPending,
            isCameraPermissionRequested = isCameraPermissionRequested,
            // A screen opened for a call that is over and gone (a stale notification or bar) has nothing to show
            shouldClose = shouldClose || id != null && call == null,
            heldCall = heldCall,
            waitingRing = ringing.takeIf { id != null && end == null },
            group = layout?.let { GroupCallState(it.stage?.let(::seat), it.strip.map(::seat).toImmutableList(), hasVideo = it.hasVideo && end == null) },
            translate = remember(translation, names, assistant != null) { translation?.button(names, hasAssistant = assistant != null) },
            capsule = remember(capsule, capsuleNames, translation, assistant != null) {
                capsuleNames?.let { capsule.capsule(it, translation?.menu.orEmpty(), hasAssistant = assistant != null) }
            },
            spokenLanguages = if (isLanguagePageShown && end == null) {
                SpokenLanguagePageState(offer, isFailed = offer == null && isLanguageReadFailed)
            } else {
                null
            },
            neighbourLanguages = if (isNeighbourPageShown && isAssistantPage && end == null) {
                // The languages come at once after the catalog: a failed read is of the catalog
                SpokenLanguagePageState(neighbourOffer, isFailed = neighbourOffer == null && offer == null && isLanguageReadFailed)
            } else {
                null
            },
            heardIn = session?.derived?.participants?.firstOrNull { layout == null && !it.isLocal && !it.isAgent }?.let { heardIn(it.userId) },
            assistants = assistantsUi?.state ?: AssistantsUiState.NONE,
            eventSink = ::handle,
        )
    }

    /** The translation's menu and capsule ask the call's own assistants. */
    private class CallOwnAssistant(private val ui: AssistantsUi, private val controls: CallAssistantControls?) : OwnAssistant {
        override fun open() = ui.eventSink(AssistantsEvent.Open)

        override fun continueTranslation(language: String) {
            controls?.continueTranslation(language)
        }

        override fun undoTool() {
            controls?.undoChatTool()
        }
    }

    /**
     * What [capsule] names its people from: null while it waits for them, at most [CAPSULE_NAME_WAIT_MS]. Taken once an event, so a name
     * read later doesn't change the words the person is reading.
     */
    @Composable
    private fun namesFor(capsule: ShownCapsuleEvent, names: CallNames): CallNames? {
        var taken by remember(capsule.id) { mutableStateOf<CallNames?>(null) }
        val current by rememberUpdatedState(names)
        LaunchedEffect(capsule.id) {
            withTimeoutOrNull(CAPSULE_NAME_WAIT_MS) { snapshotFlow { current }.first { it.knows(capsule.event.people) } }
            taken = current
        }
        return taken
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

    private fun GroupSeat.toState(profiles: Map<String, MemberProfile>, isLive: Boolean, heardIn: LanguageLabel?): SeatState {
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
            heardIn = heardIn,
        )
    }

    /** Who is on a 1:1 call's stage (iOS `stagePeer`): the person, else the agent the call is with, never another one brought to it. */
    private fun peerOf(participants: List<CallParticipant>, party: SpiralCallParty): CallPeer? =
        (participants.firstOrNull { !it.isLocal && !it.isAgent } ?: participants.firstOrNull { it.isAgent && it.userId in party.agents })
            ?.let { CallPeer(it.userId, it.isAgent) }

    private class Memory {
        var lastSeen: CallSnapshot? = null
        var endedAtMs: Long? = null

        /** The last one a 1:1 call was with. */
        var peer: CallPeer? = null

        /** Somebody besides a 1:1 call's peer was named: the room's members are read from then on. */
        var namesOthers = false

        /** «Assistant» stood among the controls, and the pill over them, when the call ended: both keep their places, so that «Call ended» moves nothing. */
        var hasButton = false
        var hasPill = false
    }
}
