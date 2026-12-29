/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.session

import io.element.android.features.spiralcall.core.AGENT_STATE_ATTRIBUTE
import io.element.android.features.spiralcall.core.CallEffect
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallEvent
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallMembership
import io.element.android.features.spiralcall.core.CallParty
import io.element.android.features.spiralcall.core.CallPhase
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.CallTimer
import io.element.android.features.spiralcall.core.CallVoiceLevels
import io.element.android.features.spiralcall.core.DerivationInputs
import io.element.android.features.spiralcall.core.DerivedState
import io.element.android.features.spiralcall.core.FreshCall
import io.element.android.features.spiralcall.core.GroupFocus
import io.element.android.features.spiralcall.core.HoldCause
import io.element.android.features.spiralcall.core.Lifecycle
import io.element.android.features.spiralcall.core.TrackKey
import io.element.android.features.spiralcall.core.TrackKind
import io.element.android.features.spiralcall.core.TrackSource
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.core.audibleVoices
import io.element.android.features.spiralcall.core.departedIdentities
import io.element.android.features.spiralcall.core.derive
import io.element.android.features.spiralcall.core.endTone
import io.element.android.features.spiralcall.core.endWaitMs
import io.element.android.features.spiralcall.core.focusCandidates
import io.element.android.features.spiralcall.core.isMediaAuthorized
import io.element.android.features.spiralcall.core.reduce
import io.element.android.features.spiralcall.core.state
import io.element.android.features.spiralcall.core.toneOnStateChange
import io.element.android.features.spiralcall.core.userId
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantControls
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistants
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantsHost
import io.element.android.features.spiralcall.impl.agentcenter.isTranslatingByChatTool
import io.element.android.features.spiralcall.impl.audio.CallAudio
import io.element.android.features.spiralcall.impl.language.CallLanguage
import io.element.android.features.spiralcall.impl.transport.CallTransport
import io.element.android.features.spiralcall.impl.transport.CallTransportFactory
import io.element.android.features.spiralcall.impl.transport.CallVideo
import io.element.android.features.spiralcall.impl.transport.LinkState
import io.element.android.features.spiralcall.impl.transport.TransportEvent
import io.element.android.features.spiralcall.impl.transport.TransportException
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.notification.RtcNotificationType
import io.element.android.libraries.matrix.api.spiral.calls.SpiralAssistantChat
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAudioTrack
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallConnection
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFacts
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLink
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLook
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallMediaParticipant
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallParty
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslation
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslationState
import io.element.android.libraries.matrix.api.spiral.calls.SpiralOwnAgents
import io.element.android.libraries.matrix.api.spiral.calls.SpiralOwnAssistants
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcCredentials
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcJoinConfiguration
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcJoinException
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcKey
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcMembership
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcSession
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration

/**
 * One call (K1–K3 § 5.2, W7 § 3, iOS `NativeCallSession`): the MatrixRTC session, the media transport and the audio, driven
 * by the core's state machine ([Lifecycle.reduce]). Every step outside is [bounded] and abandoned, never cancelled, and
 * whatever lands after the call is over puts itself back.
 *
 * Confined to [dispatcher], one thread shared by every call (§ 4.3): the state is read and written there only, so "has the
 * call ended?" after every wait needs no lock. [scope] runs there too and outlives the call's screen.
 */
@Suppress("LargeClass") // One call's steps share its confined state and lifecycle: split, every wait would need the same checks again
class CallSession(
    val id: String,
    internal val config: CallConfig,
    private val rtc: SpiralRtcSession,
    private val transportFactory: CallTransportFactory,
    private val declines: CallDeclines,
    private val audio: CallAudio,
    private val dispatcher: CoroutineDispatcher,
    private val scope: CoroutineScope,
    private val elapsedRealtime: () -> Long,
    /** Rust's rule (`spiral_call_media_is_unencrypted`): whether a track is unencrypted media, given the call's and the track's encryption. */
    private val isMediaUnencrypted: (isCallEncrypted: Boolean, isTrackEncrypted: Boolean) -> Boolean,
    /** Rust's rule (`spiral_call_start_rings`) for this account: whether the start rings, given the users in the room's call (null: unread). */
    private val startRings: (isAnswer: Boolean, participants: List<UserId>?) -> Boolean,
    /** This call's translation, as Rust decides it: who is heard in which language, who is quiet under it, and which audio plays. */
    private val translation: SpiralCallTranslation,
    /** The language the app shows, for as long as the person has no catalog code. */
    private val appLanguage: () -> String,
    private val bounds: CallBounds = CallBounds(),
    /** The person's language to join with; its code is a voice catalog's, or null to publish none (W8 § 3.5). */
    language: CallLanguage = CallLanguage(code = null, isChosen = false, picks = 0),
    /** Each new one while the call runs (the catalog read, a pick, the app's language changed): its code is republished once joined. */
    private val languages: Flow<CallLanguage> = emptyFlow(),
    /** The person's own language from now on, in every call; it comes back through [languages]. */
    private val speak: suspend (String) -> Unit = {},
    /** The person's own agents as this phone kept them, until the call's own read of their list. */
    private val ownAgents: SpiralOwnAgents = SpiralOwnAgents.NotRead,
    /** The chat of a call with nobody but assistants, as it was at the start; null in one with people. */
    private var chat: SpiralAssistantChat? = null,
    /** That chat with each change of who is in it. */
    private val chats: Flow<SpiralAssistantChat> = emptyFlow(),
    /** The assistants of this call; null for one that shows none. */
    createAssistants: ((CallAssistantsHost, CoroutineScope) -> CallAssistants)? = null,
) : CallTranslationControls {
    private var translationState: SpiralCallTranslationState? = null
    private var assistants = createAssistants?.invoke(AssistantsHost(), scope)

    /** Whose voice counts now, with the transport to ask; written by [publish], read from the drawings' thread. */
    @Volatile
    private var voices: Voices? = null
    private var isWithoutAssistants = false

    // The screen knows whom the call is with from its first frame
    private val mutableState = MutableStateFlow(CallSessionState.INITIAL.copy(party = translation.party))
    val state: StateFlow<CallSessionState> = mutableState.asStateFlow()

    private var lifecycle = Lifecycle(config.scope, isAnswer = config.isAnswer)
    private var transport: CallTransport? = null
    private var isTransportReleased = false

    /** Connects not landed yet: the transport is freed after the last, which puts itself back when the call is over. */
    private var connectsInFlight = 0
    private var isReleasePending = false

    /** A connect of ours landed and nothing has put it back: the teardown disconnects it. */
    private var isConnected = false

    /** What the join sends to the room; null joins the call there without a word ([settleWhetherTheJoinRings]). */
    private var notification: FreshCall? = null
    private val timers = mutableMapOf<CallTimer, Job>()
    private val listeners = mutableListOf<Job>()

    private var inputs = DerivationInputs(ownIdentity = rtc.ownIdentity, isRoomEncrypted = config.isRoomEncrypted)
    private var derived: DerivedState? = null

    /** What the state machine heard last of whom the call is with. */
    private var toldParty = CallParty()
    private var isRefreshQueued = false

    /** The person's wishes, kept across a hold and a rejoin; the transport says what the engine does. */
    private var wantsMicrophone = true
    private var wantsCamera = config.media == CallMedia.VIDEO

    /**
     * Nobody can see the call: its screen and its floating window are both gone (the screen off or locked, the window closed,
     * the screen minimised to the bar). The camera pauses meanwhile and comes back by itself, as the person left it.
     */
    private var isUnseen = false

    /** The camera is off whatever the person wants: the call is held, or nobody can see it. */
    private val isCameraPaused get() = lifecycle.isHeld || isUnseen

    /** Where our camera should be now. */
    private val isCameraDue get() = wantsCamera && !isCameraPaused

    /** What the camera was last asked on this connection. The engine may still be at it, or keep it for after a reconnect: it says off then. */
    private var cameraAsk: CameraAsk? = null

    /** The person turned the camera on, and it hasn't come on since: it puts the call on the speaker as it does. */
    private var isCameraNew = wantsCamera

    /** The hold is over, and the resume hasn't given the camera back yet ([tellHold]). */
    private var isCameraComingBack = false

    /** [CallEffect.TellHold], one after another: a resume never overtakes the hold's mutes (W7 § 5.4). */
    private val holdRequests = Channel<Boolean>(Channel.UNLIMITED)

    private val planChanged = Channel<Unit>(Channel.CONFLATED)
    private var appliedPlan: Any? = null

    /** A group's stage (W7 § 4.9): moved by a sustained turn only, held while a screen reader reads it. */
    private var focus = GroupFocus()
    private var isStageHeld = false
    private var focusLook: Job? = null
    private var isFrontCamera = true

    /** The memberships as the SDK said them last, languages included. */
    private var memberships: List<SpiralRtcMembership> = emptyList()
    private val capsule = CallCapsule(translation, scope, onChange = ::publish)

    private val mutableRing = MutableStateFlow<EventId?>(null)

    /** The ring this call sent, once the room has it; null for one that rang nobody. */
    val ring: StateFlow<EventId?> = mutableRing.asStateFlow()

    /** What the call's screen asks of its assistants. */
    val assistantControls: CallAssistantControls? get() = assistants

    /** The look [translation] asked for; every look replaces it. */
    private var translationLook: Job? = null

    /** The look under way was asked for a time already past: another past time in its answer asks for nothing new. */
    private var isOverdueLook = false

    private var language: CallLanguage = language
    private var publishedLanguage: String? = null
    private var isJoined = false

    /** This start joins the call that is there, and rings nobody ([settleWhetherTheJoinRings]). */
    private var joinsWithoutRinging = false

    /** A join cut off at its ceiling may have published a membership: the stop leaves as if it had landed. */
    private var isLeaveOwed = false
    private var publishedIntent: CallIntent? = null

    /** Starts the call (W7 § 3 "Start"). The caller has the foreground service running and `updateIsInCallState(true)`. */
    @Suppress("TooGenericExceptionCaught")
    fun start(): Job = scope.launch {
        try {
            runStart()
        } catch (e: Exception) {
            // Ours goes on as a cancellation; one a step threw (LiveKit's room scope, the SDK's) is a failed start
            if (e is CancellationException) currentCoroutineContext().ensureActive()
            // A step that throws instead of failing (LiveKit's native setup, a broken SDK call) still ends the call cleanly
            Timber.e(e, "The call's start threw")
            if (!lifecycle.isOver) feed(CallEvent.StartFailed(CallFailure.COULD_NOT_CONNECT))
        }
    }

    fun hangUp(end: CallEnd = CallEnd.UserHungUp) {
        scope.launch { feed(CallEvent.HangUp(end)) }
    }

    /** Held behind another Spiral call (the registry), or released from it. A phone call's hold is the audio's. */
    fun hold(cause: HoldCause) {
        scope.launch { feed(CallEvent.Hold(cause)) }
    }

    /**
     * Holds the call for [cause] and returns once its microphone is silent here, off the network (the track, not the
     * publication): a swap resumes the other call only then, so the person is never heard in both (W7 § 8.4). The mute's
     * publish follows in the hold's own order, however long it takes.
     */
    suspend fun holdSilenced(cause: HoldCause) = withContext(dispatcher) {
        feed(CallEvent.Hold(cause))
        if (lifecycle.isHeld) transport?.silenceMicrophone()
    }

    /** Our microphone silent here and now, off the network: a call ended to resume another is never heard over it (W7 § 8.4). */
    suspend fun silenceMicrophone() = withContext(dispatcher) {
        transport?.silenceMicrophone()
    }

    fun unhold(cause: HoldCause) {
        scope.launch { feed(CallEvent.Unhold(cause)) }
    }

    /**
     * Mutes or unmutes; true when the engine did. Of an ended call a mute is done and an unmute is refused (W7 § 3). Held,
     * only the wish changes: the resume applies it.
     */
    suspend fun setMicrophone(enabled: Boolean): Boolean = withContext(dispatcher) {
        if (lifecycle.isOver) return@withContext !enabled
        wantsMicrophone = enabled
        publish()
        val transport = transport
        if (transport == null || !isConnected || lifecycle.isHeld) return@withContext true
        val done = runCatchingExceptions { transport.setMicrophone(enabled) }
            .onFailure { Timber.w("The microphone didn't change: %s", it.javaClass.simpleName) }
            .isSuccess
        if (lifecycle.isOver) return@withContext false
        refresh()
        done
    }

    /** As [setMicrophone]; the camera also republishes the membership's intent, and puts the call on the speaker. */
    suspend fun setCamera(enabled: Boolean): Boolean = withContext(dispatcher) {
        if (lifecycle.isOver) return@withContext !enabled
        isCameraNew = enabled && (isCameraNew || !wantsCamera)
        wantsCamera = enabled
        // Held, the button shows the wish
        publish()
        applyCameraWish()
    }

    /**
     * Brings our camera to where it should be now: as the person wishes, or off while the call is held or unseen. The one way it is turned on
     * and off, asked after every change of either; the transport takes one ask after another, so the newest stands. Off is asked unless it was
     * and holds, whatever the wish and whatever the engine says of a camera still on its way.
     *
     * False when it couldn't, after [tries]. A camera that didn't come on is no wish any more: nothing but a tap starts it again.
     */
    private suspend fun applyCameraWish(tries: Int = 1): Boolean {
        var isAsWished = askCamera()
        repeat(tries - 1) {
            if (!isAsWished && !lifecycle.isOver) {
                delay(CAMERA_RETRY_GAP_MS)
                isAsWished = !lifecycle.isOver && askCamera()
            }
        }
        if (lifecycle.isOver) return false
        if (!isAsWished && isCameraDue) giveUpCamera()
        if (!isConnected) return isAsWished
        refresh()
        scope.launch { publishIntent() }
        return isAsWished
    }

    /** One ask of [applyCameraWish], when there is something to ask; false when it failed and still matters. */
    private suspend fun askCamera(): Boolean {
        val transport = transport?.takeIf { isConnected } ?: return true
        val isOn = isCameraDue
        val isSent = transport.snapshot().isCameraEnabled
        val isThere = if (isOn) cameraAsk?.isOn == true && isSent else cameraAsk?.isOn != true && !isSent
        if (isThere) return true
        val ask = CameraAsk(isOn).also { cameraAsk = it }
        val isDone = bounded(scope, bounds.publish) { transport.setCamera(isOn) } is StepResult.Done
        // A hold, a tap or a call nobody sees any more came meanwhile, or another connection, and asks for its own: how this one went counts
        // for nothing
        if (cameraAsk !== ask || isOn != isCameraDue) return true
        if (!isDone) Timber.w("The camera didn't turn %s", if (isOn) "on" else "off")
        if (isDone && isOn && !lifecycle.isOver) cameraCameOn()
        return isDone
    }

    private fun cameraCameOn() {
        // Only one just turned on: the person may have picked the earpiece before a pause
        if (isCameraNew) audio.cameraTurnedOn(id)
        isCameraNew = false
        mutableState.update { it.copy(didStopCameraInBackground = false) }
    }

    private fun giveUpCamera() {
        val transport = transport ?: return
        wantsCamera = false
        isCameraNew = false
        cameraAsk = CameraAsk(isOn = false)
        // A start that only took too long still runs, and would turn the camera on behind a button that says off. Not waited for
        scope.launch {
            runCatchingExceptions { transport.setCamera(false) }
                .onFailure { Timber.w("The camera given up couldn't be turned off: %s", it.javaClass.simpleName) }
        }
    }

    /**
     * Whether the person can see the call, on its screen or in its floating window. Our camera sends only while they can: unseen,
     * it pauses, and the peers see the camera off rather than a picture the person doesn't know is going out (a locked phone, a
     * pocket). Seen again, it comes back if the person had it on; one they turned off stays off.
     */
    fun setSeen(seen: Boolean) {
        scope.launch {
            if (isUnseen == !seen) return@launch
            isUnseen = !seen
            if (seen) assistants?.cameBack()
            if (lifecycle.isOver) return@launch
            // A pause that doesn't land would leave the camera sending unseen: tried again, a moment apart
            applyCameraWish(tries = CAMERA_PAUSE_TRIES)
        }
    }

    /**
     * Android refused the foreground service's camera type from the background (Android 14+), so the camera can't run: it
     * stops rather than send a frozen picture, and the state says so until the person turns it on again.
     */
    fun stopCameraRefusedInBackground() {
        scope.launch {
            if (lifecycle.isOver || !wantsCamera) return@launch
            Timber.w("The camera was refused in the background; stopping it")
            wantsCamera = false
            mutableState.update { it.copy(didStopCameraInBackground = true) }
            applyCameraWish()
        }
    }

    /**
     * The language this device listens in, published in the membership (ADR-0094 A.1): with the join, and once more when it
     * changes after it. The same language again sends nothing; one that failed is sent again with the next change of the
     * memberships, or after [CallBounds.languageRetry].
     */
    fun setLanguage(language: CallLanguage) {
        scope.launch {
            val old = this@CallSession.language
            this@CallSession.language = language
            if (language != old) {
                followLanguage(old, language)
                // What is translated for the person rests on it
                queueRefresh()
            }
            if (isJoined && language.code != publishedLanguage) republishLanguage()
        }
    }

    /** W8 § 7.3: a pick moves the translation the person hears into their new language, or back to the original when nobody makes it. */
    private fun followLanguage(old: CallLanguage, new: CallLanguage) {
        val (before, now) = old.shown to new.shown
        if (before == now) return
        val heard = translationState
        val isPicked = new.picks != old.picks
        capsule.languageChanged(before, now, isPicked, isVoiceTranslated = heard?.isVoiceTranslated == true)
        // My own assistant, while it translates, follows a pick first: its new language is heard as soon as its lanes run
        assistants?.myLanguageChanged(now, previous = old.code, isPicked = isPicked && new.code != null)
        if (isPicked && heard?.choice != null) {
            translation.choose(now.takeIf { heard.options.any { option -> option.language == now } }, elapsedRealtime())
        }
    }

    /** The code, or the app's language while there is none. */
    private val CallLanguage.shown: String get() = code ?: appLanguage()

    override fun listenTo(language: String?) {
        scope.launch {
            if (lifecycle.isOver) return@launch
            translation.choose(language, elapsedRealtime())
            assistants?.listeningPicked(language)
            refresh()
        }
    }

    override fun markLanguagesSeen() {
        scope.launch {
            translation.markSeen()
            refresh()
        }
    }

    override fun setCapsuleSeen(seen: Boolean) {
        scope.launch {
            capsule.setSeen(seen)
            refresh()
        }
    }

    override fun capsuleDone(id: Long) {
        scope.launch {
            capsule.done(id)
            publish()
        }
    }

    /** Front to back camera or back; nothing while the camera is off or the call is over. */
    suspend fun switchCamera() = withContext(dispatcher) {
        val transport = transport ?: return@withContext
        val isCameraLive = isConnected && wantsCamera && !lifecycle.isOver
        if (isCameraLive) bounded(scope, bounds.publish) { transport.switchCamera() }
        // The side it turned to decides whether our picture is mirrored: read it now, not at the next event
        queueRefresh()
    }

    /**
     * A screen reader is on while the call's screen shows (W7 § 4.9): the stage stays on its person while they are still
     * there, so the reader's focus isn't moved under it. Released, the stage catches up with the conversation.
     */
    fun holdStage(held: Boolean) {
        scope.launch {
            if (isStageHeld == held) return@launch
            isStageHeld = held
            refresh()
        }
    }

    /**
     * The voices of the call as they are at this moment, for what draws them: read as often as a drawing needs, from any thread. Never in
     * [state], which would derive and draw the whole screen again several times a second.
     */
    val voiceLevels: CallVoiceLevels = object : CallVoiceLevels {
        override fun levelOf(userId: String): Double = voices?.levelOf(userId) ?: 0.0

        override val loudest: Double get() = voices?.loudest ?: 0.0
    }

    private class Voices(private val transport: CallTransport, private val identitiesByUser: Map<String, Set<String>>) {
        val loudest: Double get() = identitiesByUser.keys.maxOfOrNull(::levelOf) ?: 0.0

        /** Of several devices the loudest: a person speaks into one of them. */
        fun levelOf(userId: String): Double = identitiesByUser[userId]?.maxOfOrNull(transport::voiceLevel) ?: 0.0
    }

    /** The video [source] names, to draw; null while there is none (W7 § 4.10). */
    suspend fun video(source: VideoSource): CallVideo? = withContext(dispatcher) {
        if (lifecycle.isOver || !isConnected) return@withContext null
        transport?.video(source.identity, source.trackId, source.isLocal)
    }

    // region Start

    private suspend fun runStart() {
        // First, so that the screen has their place from its first frames. The call goes on without them, never the other way round
        runCatchingExceptions { assistants?.start() }.onFailure {
            Timber.w("The call's assistants didn't start: %s", it.javaClass.simpleName)
            val failed = assistants
            assistants = null
            isWithoutAssistants = true
            publish()
            runCatchingExceptions { failed?.stop() }
        }
        settleWhetherTheJoinRings()
        if (lifecycle.isOver) return
        audio.claim(id, config.media, config.scope)
        // An answer during a phone call goes straight into the hold (W7 § 10.3), its microphone published muted
        if (audio.isPhoneCallActive.value) feed(CallEvent.Hold(HoldCause.PHONE_CALL))
        val transport = transportFactory.create(rtc.ownIdentity, config.isRoomEncrypted, scope)
        this.transport = transport
        listen(transport)
        val joinLanguage = language.code
        val joinFailure = joinWithinCeiling(joinConfiguration(joinLanguage))
        // A hang-up during the join: Rust's join undid itself and answers success without having joined
        if (lifecycle.isOver) return
        if (joinFailure != null) return failStart(joinFailure)
        isJoined = true
        publishedLanguage = joinLanguage
        publishedIntent = config.media.intent
        // A language changed while the join was out isn't on the membership yet
        if (language.code != joinLanguage) scope.launch { republishLanguage() }

        if (notification != null) {
            watchDeclines()
            if (lifecycle.isOver) return
            feed(CallEvent.Rang)
        }

        val credentials = credentials() ?: return if (lifecycle.isOver) Unit else failStart(CallFailure.SERVER_UNREACHABLE)
        if (lifecycle.isOver) return
        if (!connectRetryingAClosedRoom(credentials)) return if (lifecycle.isOver) Unit else failStart(CallFailure.COULD_NOT_CONNECT)
        isConnected = true
        feed(CallEvent.TransportUp)
        // Who has left meanwhile is told by the first look over the new link; the transport's own change may have come before isConnected
        refresh()
        if (lifecycle.isOver) return

        val microphone = bounded(scope, bounds.publish) { transport.setMicrophone(wantsMicrophone && !lifecycle.isHeld) }
        if (lifecycle.isOver) return
        if (microphone !is StepResult.Done) return failStart(CallFailure.COULD_NOT_CONNECT)
        startCamera()
        if (lifecycle.isOver) return

        feed(CallEvent.MediaReady)
        refresh()
    }

    /** A video call starts with its camera; one that doesn't start leaves an audio call that says so (W7 § 3 step 9). */
    private suspend fun startCamera() {
        if (applyCameraWish() || lifecycle.isOver) return
        Timber.w("The camera didn't start; the call goes on as audio")
        mutableState.update { it.copy(didDowngradeToAudio = true) }
    }

    /** The person read that the call goes on without its camera, or answered for it: no screen of this call says or asks it again. */
    fun downgradeSaid() = mutableState.update { it.copy(didDowngradeToAudio = false) }

    /**
     * The MatrixRTC join, bounded by Rust (a failed join answers within 33 s, 25 s before a ring) under this outer ceiling
     * ([CallBounds.join]). Null once joined, else why not: the SDK's bounded failures and the ceiling read as a connection failure (the
     * starter's or the joiner's words), anything else as could-not-join. After a failure of Rust's there is nothing to leave: it withdrew what it published.
     *
     * Unlike every other step the join is cancelled at the ceiling, as Rust then publishes and rings nothing more. The call is told it
     * failed first, in the same step as the cancel: the cancelled join's `Ended` then finds the call stopping and changes
     * nothing, instead of ending it as the other side's end. The stop owes a leave then, as the join may have published a membership.
     * A call already stopping has its session closed by the stop, which undoes the join.
     */
    private suspend fun joinWithinCeiling(configuration: SpiralRtcJoinConfiguration): CallFailure? {
        // The starter's words only for the join that notifies the room (a fresh call included); an answer or a join of a running call
        // started nothing
        val connection = if (configuration.notificationType != null) CallFailure.COULD_NOT_CONNECT_TO_CALL else CallFailure.COULD_NOT_CONNECT_TO_JOIN
        val joining = scope.async { rtc.join(configuration) }
        val joined = withTimeoutOrNull(bounds.join) { joining.await() }
        if (joined == null) {
            Timber.w("The MatrixRTC join didn't answer within its ceiling")
            if (!lifecycle.isOver) {
                isLeaveOwed = true
                failStart(connection)
            }
            joining.cancel()
            // Told already; nothing more to tell
            return null
        }
        return when (val failure = joined.exceptionOrNull()) {
            null -> null
            is SpiralRtcJoinException.RingRefused -> {
                mutableState.update { it.copy(ringRefusal = RingRefusal(failure.userId, failure.insecureDevices)) }
                CallFailure.RING_REFUSED
            }
            is SpiralRtcJoinException.RingKeysNotShared -> CallFailure.RING_KEYS_NOT_SHARED
            is SpiralRtcJoinException -> connection
            else -> CallFailure.COULD_NOT_JOIN
        }
    }

    /**
     * Whether this start rings the room or joins the call there is Rust's answer ([startRings], one rule for both apps). The app says only
     * what it knows: nobody in a call the room doesn't show, the users of the memberships otherwise, null for a read that failed or passed its
     * bound. An answer never rings, so it waits for no read.
     */
    private suspend fun settleWhetherTheJoinRings() {
        val participants = when {
            config.isAnswer -> null
            config.hasRoomCall -> usersInRoomCall()
            else -> emptyList()
        }
        if (startRings(config.isAnswer, participants)) notification = config.freshCall else joinsWithoutRinging = true
        Timber.i("The start %s; %s in the room's call", if (notification != null) "rings" else "joins", participants?.size ?: "unread")
    }

    /** The users of the call's memberships, a user once per device; null for a read that failed or passed its bound. */
    private suspend fun usersInRoomCall(): List<UserId>? {
        val read = bounded(scope, bounds.read) { rtc.memberships().getOrThrow() }
        return (read as? StepResult.Done)?.value?.map { it.userId }
    }

    private fun joinConfiguration(language: String?) = SpiralRtcJoinConfiguration(
        encryptMedia = config.isRoomEncrypted,
        notificationType = when (notification) {
            FreshCall.RING -> RtcNotificationType.RING
            FreshCall.NOTIFICATION -> RtcNotificationType.NOTIFY
            null -> null
        },
        callIntent = config.media.intent,
        language = language,
    )

    /** The ring's event, and a decline of it by the peer (W7 § 3 step 4); a 1:1's only, the core ignores the rest. */
    private suspend fun watchDeclines() {
        val read = bounded(scope, bounds.read) { rtc.notificationEventId().getOrThrow() }
        val eventId = (read as? StepResult.Done)?.value ?: return
        mutableRing.value = eventId
        if (config.scope != CallScope.DIRECT || lifecycle.isOver) return
        val ownUserId = userId(rtc.ownIdentity)
        listeners += scope.launch {
            runCatchingExceptions {
                declines.of(eventId).collect { user -> if (user.value != ownUserId) feed(CallEvent.PeerDeclined) }
            }.onFailure { Timber.w("Declines of the ring can't be read: %s", it.javaClass.simpleName) }
        }
    }

    private suspend fun credentials(): SpiralRtcCredentials? =
        (bounded(scope, bounds.credentials) { rtc.transportCredentials().getOrThrow() } as? StepResult.Done)?.value

    /**
     * Bug B3: a token for a room the SFU closed before the join gets one more connect with fresh credentials; the
     * membership and the ring went out before and aren't repeated. Any other failure isn't retried.
     */
    private suspend fun connectRetryingAClosedRoom(credentials: SpiralRtcCredentials): Boolean {
        val first = connect(credentials)
        if (first !is StepResult.Failed || first.cause !is TransportException.RoomNotFound || lifecycle.isOver) {
            return first is StepResult.Done
        }
        Timber.w("The call's SFU room closed before the join; joining once more with a fresh token")
        val fresh = credentials() ?: return false
        if (lifecycle.isOver) return false
        return connect(fresh) is StepResult.Done
    }

    /**
     * A connect that lands after the call is over, or after its own deadline, disconnects itself (iOS `LateConnectRace`):
     * the work does it when it finds the call over, [bounded]'s undo when nobody waits for it any more.
     */
    private suspend fun connect(credentials: SpiralRtcCredentials): StepResult<Unit> {
        val transport = transport ?: return StepResult.Failed(IllegalStateException("no transport"))
        connectsInFlight++
        return bounded(scope, bounds.connect, undoLate = { disconnectWithinBound() }) {
            try {
                transport.connect(credentials)
                if (lifecycle.isOver) {
                    Timber.i("The transport connected after the call ended; disconnecting it")
                    disconnectWithinBound()
                    throw CallOverException()
                }
            } finally {
                connectsInFlight--
                if (isReleasePending && connectsInFlight == 0) scope.launch { releaseTransport() }
            }
        }
    }

    private suspend fun failStart(failure: CallFailure) {
        Timber.w("The call didn't start: %s", failure)
        feed(CallEvent.StartFailed(failure))
    }

    // endregion

    // region What comes in

    private fun listen(transport: CallTransport) {
        listeners += scope.launch { transport.events.collect(::onTransportEvent) }
        listeners += scope.launch { rtc.updates.collect(::onRtcUpdate) }
        listeners += scope.launch { for (held in holdRequests) tellHold(held) }
        listeners += scope.launch { applySubscriptions() }
        listeners += scope.launch { languages.collect(::setLanguage) }
        listeners += scope.launch {
            chats.collect {
                chat = it
                queueRefresh()
            }
        }
        listeners += scope.launch {
            audio.isPhoneCallActive.collect { active ->
                feed(if (active) CallEvent.Hold(HoldCause.PHONE_CALL) else CallEvent.Unhold(HoldCause.PHONE_CALL))
            }
        }
        listeners += scope.launch {
            audio.isMicrophoneSilenced.collect { silenced -> mutableState.update { it.copy(isMicrophoneSilenced = silenced) } }
        }
    }

    private fun onTransportEvent(event: TransportEvent) {
        when (event) {
            TransportEvent.Changed -> queueRefresh()
            is TransportEvent.Connection -> when (event.state) {
                LinkState.RECONNECTING -> {
                    feed(CallEvent.Reconnecting)
                    queueRefresh()
                }
                LinkState.CONNECTED -> {
                    // Every publication came back unsubscribed: the plan is walked again, even an equal one
                    appliedPlan = null
                    feed(CallEvent.Reconnected)
                    queueRefresh()
                }
            }
            is TransportEvent.Lost -> {
                Timber.w("The transport was dropped: %s", event.reason)
                isConnected = false
                cameraAsk = null
                feed(CallEvent.TransportLost)
                queueRefresh()
            }
        }
    }

    private fun onRtcUpdate(update: SpiralRtcUpdate) {
        when (update) {
            is SpiralRtcUpdate.MembershipsChanged -> {
                memberships = update.memberships
                refresh()
                // A republish that failed goes again with the next change of the memberships
                if (isJoined && language.code != publishedLanguage) scope.launch { republishLanguage() }
            }
            is SpiralRtcUpdate.OwnEncryptionKeyChanged -> {
                // Key first, index second: a sender never tags a frame with an index its key isn't at yet (W7 § 5.1)
                val transport = transport ?: return
                if (transport.installKey(update.key)) {
                    transport.moveSenders(update.key.index)
                } else {
                    Timber.e("Our own media key couldn't be installed; nobody could hear us")
                    feed(CallEvent.HangUp(CallEnd.Failed(CallFailure.COULD_NOT_CONNECT)))
                }
            }
            is SpiralRtcUpdate.EncryptionKeyReceived -> onKeyReceived(update.key)
            is SpiralRtcUpdate.Ended -> feed(CallEvent.CoreEnded)
        }
    }

    private fun onKeyReceived(key: SpiralRtcKey) {
        if (transport?.installKey(key) == true) {
            inputs = inputs.copy(identitiesWithKeys = inputs.identitiesWithKeys + key.participantIdentity)
            refresh()
        }
    }

    // endregion

    // region The state machine

    private fun feed(event: CallEvent) {
        val old = lifecycle
        val (next, effects) = old.reduce(event)
        lifecycle = next
        effects.forEach(::run)
        if (old.state != next.state) onStateChange(old.state, next.state)
        // A hold while the call rang out was dropped for good (CallEvent.Hold): a phone call still in progress as the ring
        // is answered holds it now (ANDROID-PLAN K3)
        val leftTheRing = old.phase == CallPhase.RINGING && next.phase != CallPhase.RINGING
        if (leftTheRing && !next.isOver && audio.isPhoneCallActive.value) feed(CallEvent.Hold(HoldCause.PHONE_CALL))
        publish()
    }

    private fun run(effect: CallEffect) {
        when (effect) {
            is CallEffect.Start -> {
                timers.remove(effect.timer)?.cancel()
                timers[effect.timer] = scope.launch {
                    delay(effect.timer.duration())
                    timers.remove(effect.timer)
                    feed(CallEvent.TimerFired(effect.timer))
                }
            }
            is CallEffect.Cancel -> timers.remove(effect.timer)?.cancel()
            is CallEffect.TellHold -> {
                isCameraComingBack = !effect.held
                // Dark at once, as [holdSilenced] is silent at once: the hold's own turn waits for its mute, and for a resume before it
                if (effect.held) scope.launch { applyCameraWish() }
                holdRequests.trySend(effect.held)
            }
            CallEffect.Rejoin -> scope.launch { rejoin() }
            is CallEffect.TearDown -> scope.launch { tearDown(effect.end, effect.quiet) }
        }
    }

    private fun CallTimer.duration(): Duration = when (this) {
        CallTimer.RING -> bounds.ring
        CallTimer.RECONNECT -> bounds.reconnecting
        CallTimer.PEER_WAIT -> bounds.peerWait
    }

    private fun onStateChange(old: CallState, new: CallState) {
        if (new == CallState.CONNECTED && mutableState.value.connectedAtMs == null) {
            mutableState.update { it.copy(connectedAtMs = elapsedRealtime()) }
        }
        if (new == CallState.ENDED) return
        val tone = toneOnStateChange(old, new)
        if (tone != null) audio.playTone(tone) else audio.stopTone()
    }

    // endregion

    // region Media

    /** Holding mutes and tells the peers; resuming restores the person's wishes first, then tells them (W7 § 5.4). */
    private suspend fun tellHold(held: Boolean) {
        val transport = transport?.takeIf { isConnected }
        if (transport != null) setHeldMedia(transport, held)
        if (!held) {
            // Back, or not coming (no link, a camera that failed): the button shows what is sent again
            isCameraComingBack = false
            refresh()
        }
        if (transport == null || lifecycle.isOver) return
        bounded(scope, bounds.publish) { transport.announceHold(held) }
        refresh()
    }

    private suspend fun setHeldMedia(transport: CallTransport, held: Boolean) {
        if (lifecycle.isOver) return
        // Held again since this resume was asked for: never heard in between
        val microphone = !held && !lifecycle.isHeld && wantsMicrophone
        bounded(scope, bounds.publish) { transport.setMicrophone(microphone) }
        if (lifecycle.isOver) return
        applyCameraWish(tries = CAMERA_PAUSE_TRIES)
    }

    /**
     * After a hard drop, once per call (W7 § 3 "Rejoin"): fresh credentials, the same room again, the microphone as it was
     * (published muted when muted), then the camera at best. Any failure is a lost connection.
     */
    private suspend fun rejoin() {
        val transport = transport ?: return
        val credentials = credentials()
        if (lifecycle.isOver) return
        if (credentials == null || connect(credentials) !is StepResult.Done) {
            if (!lifecycle.isOver) feed(CallEvent.RejoinFailed)
            return
        }
        isConnected = true
        if (lifecycle.isOver) return
        val microphone = bounded(scope, bounds.publish) { transport.setMicrophone(wantsMicrophone && !lifecycle.isHeld) }
        if (lifecycle.isOver) return
        if (microphone !is StepResult.Done) return feed(CallEvent.RejoinFailed)
        if (lifecycle.isHeld) bounded(scope, bounds.publish) { transport.announceHold(true) }
        if (lifecycle.isOver) return
        appliedPlan = null
        feed(CallEvent.RejoinConnected)
        refresh()
        // That look may have ended the call
        if (lifecycle.isOver) return
        startCamera()
    }

    private suspend fun publishIntent() {
        // A paused camera is still the person's video: the pause isn't an audio call, and one turned on in it is video once it is sent
        if (wantsCamera && isCameraPaused) return
        // One that couldn't come on is no wish any more; one that a reconnect has set aside is still a video call's
        val intent = if (wantsCamera || transport?.snapshot()?.isCameraEnabled == true) CallIntent.VIDEO else CallIntent.AUDIO
        if (!isJoined || intent == publishedIntent || lifecycle.isOver) return
        val done = bounded(scope, bounds.publish) { rtc.updateCallIntent(intent).getOrThrow() }
        if (done is StepResult.Done) publishedIntent = intent else Timber.w("The call's intent wasn't published")
    }

    private suspend fun republishLanguage() {
        val wanted = language.code
        if (!isJoined || wanted == publishedLanguage || lifecycle.isOver) return
        val done = bounded(scope, bounds.publish) { rtc.updateLanguage(wanted).getOrThrow() }
        if (done is StepResult.Done) {
            publishedLanguage = wanted
        } else {
            Timber.w("The language wasn't republished; trying again")
            scope.launch {
                delay(bounds.languageRetry)
                if (language.code == wanted) republishLanguage()
            }
        }
    }

    /** Walks the plan until every publication says what it wants, from 1 s doubling to 8 s; a new plan wakes it at once. */
    private suspend fun applySubscriptions() {
        var backoff = bounds.subscriptionRetryFirst
        for (signal in planChanged) {
            while (walkPlan() == false) {
                withTimeoutOrNull(backoff) { planChanged.receive() }
                backoff = minOf(backoff * 2, bounds.subscriptionRetryMax)
            }
            backoff = bounds.subscriptionRetryFirst
        }
    }

    /** One walk: true when the plan is applied, false when it should be tried again, null when there is nothing to walk. */
    private suspend fun walkPlan(): Boolean? {
        val plan = derived?.subscriptionPlan ?: return null
        val transport = transport ?: return null
        if (!isConnected || lifecycle.isOver || plan == appliedPlan) return null
        val applied = runCatchingExceptions { transport.applySubscriptions(plan) }.getOrDefault(false)
        if (applied) appliedPlan = plan
        return applied
    }

    /** Many changes, one derivation (§ 4.3: a speaking storm costs one). */
    private fun queueRefresh() {
        if (isRefreshQueued) return
        isRefreshQueued = true
        scope.launch {
            isRefreshQueued = false
            refresh()
        }
    }

    private fun refresh() {
        if (lifecycle.ended != null) return
        val snapshot = transport?.takeIf { isConnected }?.snapshot()
        val tracks = snapshot?.tracks.orEmpty()
        val next = inputs.copy(
            // Written here and nowhere before: who has departed is told by comparing them with the last look's
            memberships = memberships.map { CallMembership(it.userId.value, it.deviceId.value, it.identity) },
            transportParticipants = snapshot?.participants.orEmpty(),
            transportTracks = tracks,
            // Asked of Rust per track, with the encryption the transport was set up with (iOS `isUnencrypted`); no rule of the app's
            unencryptedTracks = tracks.filter { isMediaUnencrypted(config.isRoomEncrypted, it.isEncrypted) }
                .map { TrackKey(it.identity, it.trackId, it.name) }
                .toSet(),
            identitiesWithEncryptionFailure = snapshot?.identitiesWithEncryptionFailure.orEmpty(),
            isLocalSpeaking = snapshot?.isLocalSpeaking == true,
            localConnectionQuality = snapshot?.localQuality ?: inputs.localConnectionQuality,
            isMicrophoneEnabled = snapshot?.isMicrophoneEnabled == true,
            isCameraEnabled = snapshot?.isCameraEnabled == true,
            transportLocalIdentity = snapshot?.localIdentity,
            isLocalOnHold = lifecycle.isHeld,
            holdSilencesMedia = lifecycle.holdSilencesMedia,
        )
        inputs = lookAtTranslation(next.copy(departedIdentities = departedIdentities(inputs, next)), snapshot?.link ?: SpiralCallLink.Connecting)
        isFrontCamera = snapshot?.isFrontCamera ?: isFrontCamera
        var new = derive(inputs)
        val staged = stage(new)
        if (staged != inputs.stagedUserId) {
            // Only the plan's layers depend on the stage: the second derivation runs only when it moved
            inputs = inputs.copy(stagedUserId = staged)
            new = derive(inputs)
        }
        derived = new
        if (new.subscriptionPlan != appliedPlan) planChanged.trySend(Unit)
        publish()
        val party = translation.party.let { CallParty(mayBeHere = it.mayBeHere, isAnswered = it.isAnswered, isOver = it.isOver) }
        if (party == toldParty || lifecycle.isOver) return
        toldParty = party
        feed(CallEvent.PartyChanged(party))
    }

    /**
     * One look at the call's translation (Rust's, [translation]): the audio that plays goes into the plan, each track's gain to
     * the transport, and the next look replaces the last one's. [link] is of the same moment as [next]'s roster. A call that is ending is
     * looked at no more.
     */
    private fun lookAtTranslation(next: DerivationInputs, link: SpiralCallLink): DerivationInputs {
        if (lifecycle.isOver) return next
        translationLook?.cancel()
        val now = elapsedRealtime()
        val facts = next.callFacts(memberships, language, appLanguage(), link).copy(
            ownAgents = assistants?.ownAgents?.let(SpiralOwnAgents::Read) ?: ownAgents,
            isJoined = config.isAnswer || joinsWithoutRinging,
            chat = chat,
            ownAssistants = assistants?.own ?: SpiralOwnAssistants(),
        )
        val look = translation.look(facts, now)
        translationLook = look.nextLookAtMs?.let { at ->
            // A time already past is looked at now, and once: the same instant answers the same
            val isOverdue = at <= now
            if (isOverdue && isOverdueLook) return@let null
            scope.launch {
                if (!isOverdue) delay(at - now)
                isOverdueLook = isOverdue
                refresh()
                isOverdueLook = false
            }
        }
        translationState = look.state
        assistants?.follow(look.assistants, look.roster)
        capsule.follow(look.events, look.state, isConnected = lifecycle.state == CallState.CONNECTED, toolLanguage = look.toolLanguage)
        if (isConnected) transport?.setTrackGains(look.trackGains)
        return next.copy(
            playedAudioTracks = look.playedTracks.map { TrackKey(it.identity, it.sid, it.name) }.toSet(),
            agents = look.roster.agents.toSet(),
            isRecording = look.assistants.isRecording,
        )
    }

    /**
     * Who a group's stage shows now (W7 § 4.9, iOS `updateGroupFocus`): [GroupFocus] folds in who speaks among the other
     * people at this moment of the monotonic clock, and the session looks again when it would next decide, so the stage
     * turns without waiting for another event. Null for a 1:1 call.
     */
    private fun stage(derived: DerivedState): String? {
        if (config.scope != CallScope.GROUP) return null
        val now = elapsedRealtime() / MS_PER_SECOND
        val people = derived.participants.filter { !it.isLocal && !it.isAgent }
        val candidates = focusCandidates(derived.participants)
        focus = focus.update(now, candidates, people.filter { it.isSpeaking }.map { it.userId }.toSet())
        focusLook?.cancel()
        focusLook = focus.nextDecision(after = now)?.let { at ->
            scope.launch {
                // A millisecond past the moment, so the look lands on it and not a rounding short of it
                delay(kotlin.math.ceil((at - now) * MS_PER_SECOND).toLong() + 1)
                refresh()
            }
        }
        val current = inputs.stagedUserId
        return if (isStageHeld && current != null && current in candidates) current else focus.focused
    }

    private fun publish() {
        voices = transport?.takeIf { isConnected && !lifecycle.isOver && !lifecycle.isHeld }
            ?.let { Voices(it, audibleVoices(inputs, derived?.authorizedIdentities.orEmpty(), isMicrophoneWanted = wantsMicrophone)) }
        mutableState.update {
            it.copy(
                state = lifecycle.state,
                end = lifecycle.stopping ?: lifecycle.ended,
                derived = derived,
                isMicrophoneEnabled = inputs.isMicrophoneEnabled,
                isMicrophoneWanted = wantsMicrophone,
                isCameraEnabled = inputs.isCameraEnabled,
                isCameraOn = if (lifecycle.isHeld || isCameraComingBack) wantsCamera else inputs.isCameraEnabled,
                stagedUserId = inputs.stagedUserId,
                isFrontCamera = isFrontCamera,
                translation = translationState,
                capsule = capsule.shown,
                assistants = assistants?.state,
                party = translation.party,
                isWithoutAssistants = isWithoutAssistants,
            )
        }
    }

    // endregion

    // region Stop

    /**
     * W7 § 3 "Stop": the microphone and the camera go first (hang-up is the moment one stops being heard), the end tone
     * plays, the membership is left, the transport is disconnected and freed, the audio given back. A failed start
     * ([quiet]) disconnects before it leaves and plays no tone.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun tearDown(end: CallEnd, quiet: Boolean) {
        try {
            // First: a removal just asked for goes out whatever the rest of the stop does
            assistants?.stop()
            translationLook?.cancel()
            capsule.setSeen(false)
            publish()
            audio.stopTone()
            if (quiet) {
                if (isConnected) disconnectWithinBound()
                leave()
            } else {
                if (isConnected) silenceLocalMedia()
                end.endTone?.let { tone ->
                    audio.playTone(tone)
                    delay(tone.endWaitMs)
                }
                leave()
                if (isConnected) disconnectWithinBound()
            }
        } catch (e: Exception) {
            if (e is CancellationException) currentCoroutineContext().ensureActive()
            Timber.e(e, "A step of the call's stop threw; freeing what is left")
        } finally {
            // Whatever happened above, everything is freed and the call ends, each step whatever the one before did
            withContext(NonCancellable) {
                isConnected = false
                listeners.forEach { it.cancel() }
                holdRequests.close()
                safely("transport") { releaseTransport() }
                safely("session") { rtc.close() }
                safely("tone") { audio.stopTone() }
                safely("audio") { audio.release(id) }
                feed(CallEvent.TornDown)
            }
        }
    }

    /** Inside the stop's NonCancellable block: whatever a step throws, a cancellation of somebody else's too, the next one runs. */
    @Suppress("TooGenericExceptionCaught")
    private suspend inline fun safely(what: String, step: suspend () -> Unit) {
        try {
            step()
        } catch (e: Exception) {
            Timber.e("Freeing the call's %s failed: %s", what, e.javaClass.simpleName)
        }
    }

    /** Once no connect is in flight: a connect that lands into a freed room would be nobody's to put back. */
    private suspend fun releaseTransport() {
        val transport = transport ?: return
        if (isTransportReleased) return
        if (connectsInFlight > 0) {
            isReleasePending = true
            return
        }
        isTransportReleased = true
        runCatchingExceptions { transport.release() }.onFailure { Timber.w("The transport wasn't freed: %s", it.javaClass.simpleName) }
    }

    private suspend fun silenceLocalMedia() {
        val transport = transport ?: return
        val snapshot = transport.snapshot()
        if (snapshot.isMicrophoneEnabled) bounded(scope, bounds.silence) { transport.setMicrophone(false) }
        if (snapshot.isCameraEnabled) bounded(scope, bounds.silence) { transport.setCamera(false) }
    }

    private suspend fun leave() {
        if (!isJoined && !isLeaveOwed) return
        isJoined = false
        isLeaveOwed = false
        val left = bounded(scope, bounds.leave) { rtc.leave().getOrThrow() }
        // Nobody else would say it: the membership stands until it expires, and peers see this device in a call it left
        if (left !is StepResult.Done) Timber.e("The MatrixRTC leave didn't land; the membership stands until it expires")
    }

    private suspend fun disconnectWithinBound() {
        val transport = transport ?: return
        if (isTransportReleased) return
        val done = bounded(scope, bounds.disconnect) { transport.disconnect() }
        if (done !is StepResult.Done) Timber.e("The call transport didn't disconnect in time; going on without it")
    }

    // endregion

    private inner class AssistantsHost : CallAssistantsHost {
        override val party: SpiralCallParty get() = this@CallSession.translation.party
        override val translation: SpiralCallTranslationState? get() = translationState
        override val language: String? get() = this@CallSession.language.code

        // Before the call's own first look there is nothing to look at again
        override fun lookAgain() = if (translationState != null) queueRefresh() else publish()

        override fun show() = publish()

        override fun listenTo(language: String?) {
            this@CallSession.translation.choose(language, elapsedRealtime())
            queueRefresh()
        }

        override fun listenWhenOffered(language: String?) {
            this@CallSession.translation.listenWhenOffered(language)
            queueRefresh()
        }

        override fun dropStopped(language: String) {
            this@CallSession.translation.dropStopped(language)
            queueRefresh()
        }

        override fun speak(language: String) {
            scope.launch { this@CallSession.speak(language) }
        }

        override fun interpreterStarts() = audio.interpreterStarted(id)

        override fun undoFailed() {
            capsule.tellToolAgain()
            queueRefresh()
        }
    }
}

/** The work of a step found the call over, and put back what it had done. */
private class CallOverException : Exception()

private const val MS_PER_SECOND = 1_000.0

/** What the chat's «Call translation» has my assistant translate into now; null while it isn't the tool that turned it on. */
private val SpiralCallLook.toolLanguage: String?
    get() = assistants.agents.firstOrNull { it.isTranslatingByChatTool }
        ?.let { it.shown.languages.firstOrNull() ?: state.myLanguage }

/** How many times a pause or a return of the camera is tried before it is left to the next stop or start. */
private const val CAMERA_PAUSE_TRIES = 3

/** The moment between two tries, so a camera busy for an instant isn't tried three times in that instant. */
private const val CAMERA_RETRY_GAP_MS = 500L

/** One ask of the camera, told from another of the same by which it is. */
private class CameraAsk(val isOn: Boolean)

/** What a look at the translation reads, without the identities whose membership ended. */
private fun DerivationInputs.callFacts(
    memberships: List<SpiralRtcMembership>,
    language: CallLanguage,
    appLanguage: String,
    link: SpiralCallLink,
) = SpiralCallFacts(
    link = link,
    memberships = memberships,
    participants = transportParticipants.filter { it.identity !in departedIdentities }.map {
        SpiralCallMediaParticipant(it.identity, isAgent = it.isAgent, agentState = it.attributes[AGENT_STATE_ATTRIBUTE], isSpeaking = it.isSpeaking)
    },
    audioTracks = transportTracks.filter { it.kind == TrackKind.AUDIO && it.identity !in departedIdentities }.map {
        SpiralCallAudioTrack(
            identity = it.identity,
            sid = it.trackId,
            name = it.name,
            isScreenShareAudio = it.source == TrackSource.SCREEN_SHARE_AUDIO,
            isSubscribed = it.isSubscribed,
            isMuted = it.isMuted,
            isEncrypted = it.isEncrypted,
        )
    },
    language = language.code,
    isLanguageChosen = language.isChosen,
    appLanguage = appLanguage,
    // The Agent Center's
    ownAgents = SpiralOwnAgents.NotRead,
    connections = connections(),
)

/** Whoever is on the media server, as they are: the departed too, whose membership ended while their media may go on. */
private fun DerivationInputs.connections(): List<SpiralCallConnection> {
    val memberships = memberships.associateBy { it.identity }
    return transportParticipants.map {
        SpiralCallConnection(
            identity = it.identity,
            isAgent = it.isAgent,
            hasLiveMedia = it.isAudioEnabled || it.isCameraEnabled || it.isSpeaking,
            isAuthorized = isMediaAuthorized(it.identity, memberships, identitiesWithKeys, isRoomEncrypted),
        )
    }
}

private val CallMedia.intent: CallIntent
    get() = when (this) {
        CallMedia.AUDIO -> CallIntent.AUDIO
        CallMedia.VIDEO -> CallIntent.VIDEO
    }
