/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import androidx.lifecycle.withStarted
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import io.element.android.compound.colors.SemanticColorsLightDark
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.enterprise.api.EnterpriseService
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallVoiceLevels
import io.element.android.features.spiralcall.impl.audio.CallAudio
import io.element.android.features.spiralcall.impl.language.CallLanguages
import io.element.android.features.spiralcall.impl.language.NeighbourLanguages
import io.element.android.features.spiralcall.impl.registry.CallClock
import io.element.android.features.spiralcall.impl.registry.CallRegistry
import io.element.android.features.spiralcall.impl.registry.CallSnapshot
import io.element.android.features.spiralcall.impl.registry.CallStart
import io.element.android.features.spiralcall.impl.service.RefusedCallNotification
import io.element.android.features.spiralcall.impl.session.OwnDevicesPage
import io.element.android.features.spiralcall.impl.session.RingRefusals
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsPresenter
import io.element.android.features.spiralcall.impl.ui.voice.ProvideCallVoices
import io.element.android.libraries.androidutils.browser.openUrlInChromeCustomTab
import io.element.android.libraries.androidutils.clipboard.ClipboardHelper
import io.element.android.libraries.androidutils.system.toast
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.designsystem.theme.ElementThemeApp
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAgents
import io.element.android.libraries.preferences.api.store.AppPreferencesStore
import io.element.android.libraries.spiralpush.api.SpiralMainIntentProvider
import io.element.android.libraries.spiralpush.api.SpiralTarget
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.UUID
import kotlin.time.Duration.Companion.seconds

@ContributesTo(AppScope::class)
interface SpiralCallActivityBindings {
    fun inject(activity: SpiralCallActivity)
}

/**
 * The call's own activity (K1–K3 § 6.7): `singleTask` in its own task, not exported. It owns nothing: it renders the
 * registry's call. Started for an outgoing call, it asks for the microphone, then starts the call while visible, the
 * foreground service first (§ 6.5). Back minimises; the call goes on, and the bar and the notification lead back.
 */
class SpiralCallActivity : AppCompatActivity() {
    @Inject lateinit var registry: CallRegistry

    @Inject lateinit var audio: CallAudio

    @Inject lateinit var clock: CallClock

    @Inject lateinit var appPreferencesStore: AppPreferencesStore

    @Inject lateinit var featureFlagService: FeatureFlagService

    @Inject lateinit var enterpriseService: EnterpriseService

    @Inject lateinit var buildMeta: BuildMeta

    @Inject lateinit var members: CallMembers

    @Inject lateinit var refusals: RingRefusals

    @Inject lateinit var ownDevices: OwnDevicesPage

    @Inject lateinit var noticeRooms: EndNoticeRooms

    @Inject lateinit var refusedCalls: RefusedCallNotification

    @Inject lateinit var languages: CallLanguages
    @Inject lateinit var neighbours: NeighbourLanguages

    @Inject lateinit var callAgents: SpiralCallAgents

    @Inject lateinit var clipboard: ClipboardHelper

    @Inject lateinit var mainIntents: SpiralMainIntentProvider

    @Inject lateinit var callStarts: CallStarts

    private val callId = MutableStateFlow<String?>(null)
    private val startAlert = MutableStateFlow<CallAlert?>(null)

    /** A refused call's end from its notification, which the registry no longer has (D9); set once its room is checked. */
    private val endNotice = MutableStateFlow<EndNotice?>(null)

    /** Whether the notice's account and room were found: «Call anyway» waits for that. */
    private var isNoticeChecked = false

    /** «Call anyway» tapped on the notice's alert before its check passed: it runs once the check does, and its button is busy meanwhile. */
    private val isNoticeTapWaiting = MutableStateFlow(false)

    /** Whether a tap on the notice's «Call anyway» waits for its check, for tests. */
    @VisibleForTesting
    internal val isCallAnywayWaiting: Boolean get() = isNoticeTapWaiting.value

    /** The check of the notice's account and room, under way. */
    private var noticeCheckJob: Job? = null

    /** The most a tap waits for that check. */
    private var noticeTapLimitJob: Job? = null

    /** The room of the refused call's end whose alert this screen shows, if any. */
    private var endAlertRoom: Pair<SessionId, RoomId>? = null

    /** The end notice shown, for tests. */
    @VisibleForTesting
    internal val shownEndNotice: EndNotice? get() = endNotice.value

    /** Why the start failed, as the screen shows it. */
    @VisibleForTesting
    internal val shownStartAlert: CallAlert? get() = startAlert.value

    /** The call the screen shows. */
    @VisibleForTesting
    internal val shownCallId: String? get() = callId.value
    private var isStartAsked = false

    /** The id of the outgoing call this screen asked for, minted here; while set, a recreated screen waits for its start. */
    private var pendingId: String? = null
    private var startJob: Job? = null

    /** What the permission prompt on screen asked for; null while none is up. Android answers a second request at once, empty. */
    private var promptAsked: ArrayList<String>? = null

    /** The prompt's answer is the screen's Call's: an open of a call that is on takes it back, a later Call takes it on. */
    private var isPromptMine = false

    /** The call the person opened by its id: while it is still held (the registry swaps it in), the screen stays on it. */
    private var openedId: String? = null

    /**
     * The calls this screen started or answered, or showed before a recreation: their end is said even when it came before the
     * screen's first frame. A stale notification's or bar's open is not one of them, and closes silently.
     */
    private val ownCallIds = mutableSetOf<String>()

    /** Whether the end of call [id] is this screen's to say, for tests. */
    @VisibleForTesting
    internal fun saysTheEndOf(id: String) = id in ownCallIds

    /** The screen is resumed, and its state can show a ring's banner (no alert over it, a call on, not in PiP). */
    private var isResumedHere = false
    private var canShowBanner = false

    /**
     * Minimised to the bar: the registry was told at once that nobody sees the calls, so this screen's stop, which `finish()`
     * brings only a few hundred ms later, isn't counted again. An end meanwhile (a ring refused right after the minimise) is
     * then not taken as seen, and its screen opens on it.
     */
    private var isStopToldOnMinimise = false

    /** Whether the screen is in picture-in-picture: it draws only the stage then. */
    private val isInPip = MutableStateFlow(false)

    /** What PiP is for the call shown now, as last given to Android. */
    @VisibleForTesting
    internal var pipSpec: PipSpec? = null
        private set

    /** Whether the phone is unlocked, as this screen last came to the front or was told since. */
    private val isUnlocked = MutableStateFlow(true)

    /** Unregistered once the phone is unlocked: only a call answered or started on the lock screen shows over it (§ 6.7). */
    private var unlockReceiver: BroadcastReceiver? = null

    private val startPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val asked = promptAsked.orEmpty()
        promptAsked = null
        // A call that is on took the screen while the prompt was up: its answer starts nothing and says nothing
        if (!isPromptMine) return@registerForActivityResult
        isPromptMine = false
        if (result[Manifest.permission.RECORD_AUDIO] == true || has(Manifest.permission.RECORD_AUDIO)) {
            // The newest Call may want what this prompt didn't ask (a video Call after an audio one): asked next, once this answer
            // is done with (the launcher can't be launched again from inside its own answer)
            val more = wantedToStart() - asked.toSet()
            if (more.isEmpty()) start() else window.decorView.post { if (promptAsked == null) ask(more) }
        } else {
            startAlert.value = CallAlert.MicrophoneDenied
        }
    }

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        presenterEvents?.invoke(CallScreenEvent.CameraPermission(granted))
    }
    private var presenterEvents: ((CallScreenEvent) -> Unit)? = null

    /** What the screen's controls send, for tests. */
    @VisibleForTesting
    internal fun send(event: CallScreenEvent) {
        presenterEvents?.invoke(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        bindingsOf(this).inject(this)
        callId.value = savedInstanceState?.getString(EXTRA_CALL_ID) ?: intent.getStringExtra(EXTRA_CALL_ID)
        // Shown before the recreation, or opened on a call just answered (the ring's screen): the end of that call is this screen's to say
        if (savedInstanceState != null || !intent.followsCall()) callId.value?.let(ownCallIds::add)
        isStartAsked = savedInstanceState?.getBoolean(STATE_START_ASKED) ?: false
        pendingId = savedInstanceState?.getString(STATE_PENDING_ID)
        promptAsked = savedInstanceState?.getStringArrayList(STATE_PROMPT_ASKED)
        isPromptMine = savedInstanceState?.getBoolean(STATE_PROMPT_MINE) ?: false
        val isLost = isLostEnd(intent)
        // Opened on a call that is on (the bar, the notification, an answer): the person's latest ask
        if (savedInstanceState == null && !isLost) intent.getStringExtra(EXTRA_CALL_ID)?.let(::openCall)
        // A refused call's notification whose end the registry let go: its own alert, from the notification; never a start
        if (isLost) {
            callId.value = null
            // A tap survives a rotation; one dropped since it was saved, or saved before the process died, never starts a call later
            showEndNotice(isTapWaiting = savedInstanceState?.getString(STATE_NOTICE_TAP).let { it != null && it == liveNoticeTap })
        }
        startAlert.value = savedInstanceState?.getString(STATE_START_ALERT)?.let(::startAlertOf)
        showOverTheLockScreenIfLocked()
        when {
            callId.value != null -> Unit
            // Set only until its start's outcome is shown (a restored start alert has none): a start this screen never showed
            pendingId != null -> awaitTheStart()
            !isStartAsked -> askToStart()
        }

        val presenter = CallScreenPresenter(
            callId = callId,
            startAlert = startAlert,
            registry = registry,
            audio = audio,
            clock = clock,
            hasCameraPermission = { has(Manifest.permission.CAMERA) },
            isCameraRefused = { ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.CAMERA) },
            isUnlocked = isUnlocked,
            onEndWhileStarting = ::leaveTheStart,
            onAnswerWaiting = ::answerWaiting,
            members = members,
            isOwnCall = ownCallIds::contains,
            refusals = refusals,
            onCallAgain = ::callAgain,
            endNotice = endNotice,
            onCallAgainFromNotice = ::callAgainFromNotice,
            isNoticeTapWaiting = isNoticeTapWaiting,
            onEndAlertShown = ::endAlertShown,
            languages = languages,
            assistants = AssistantsPresenter(
                callAgents,
                clock,
                copy = { clipboard.copyPlainText(it, onSuccessOnOldDevice = {}) },
                openInApp = ::openInApp,
            ),
            neighbours = neighbours,
        )
        followTheActiveCall()
        setContent {
            val colors by remember { enterpriseService.semanticColorsFlow(sessionId = null) }.collectAsState(SemanticColorsLightDark.default)
            ElementThemeApp(
                appPreferencesStore = appPreferencesStore,
                featureFlagService = featureFlagService,
                compoundLight = colors.light,
                compoundDark = colors.dark,
                buildMeta = buildMeta,
            ) {
                val state = presenter.present()
                presenterEvents = state.eventSink
                val inPipNow by isInPip.collectAsState()
                val shownId by callId.collectAsState()
                // An alert over the screen would hide a ring's banner: the ring is its notification then (K3c review L9)
                val bannerShowable = state.alert == null && !state.isOver && shownId != null && !inPipNow
                LaunchedEffect(bannerShowable) {
                    canShowBanner = bannerShowable
                    tellBannerShowable()
                }
                LaunchedEffect(state.shouldClose) { if (state.shouldClose) closeOrShowTheActiveCall() }
                LaunchedEffect(state.isCameraPermissionRequested) {
                    // Never from the floating window or behind another app: the question waits for the screen, if the call is still on then
                    if (state.isCameraPermissionRequested) lifecycle.withResumed { if (isCallOn()) cameraPermission.launch(Manifest.permission.CAMERA) }
                }
                // The screen stays awake while video is live and the call isn't over (W7 § 9)
                DisposableEffect(state.isVideoLive) {
                    if (state.isVideoLive) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                }
                // Back minimises, never hangs up (W7 § 9): into the floating window while video is live, else to the bar
                BackHandler { minimise() }
                // While TalkBack reads this screen a group's stage holds still on its person (W7 § 4.9)
                val isReading = rememberIsTouchExplorationOn()
                val readId by callId.collectAsState()
                DisposableEffect(readId, isReading) {
                    val read = readId?.takeIf { isReading }
                    read?.let { registry.holdStage(it, true) }
                    onDispose { read?.let { registry.holdStage(it, false) } }
                }
                val id by callId.collectAsState()
                val inPip by isInPip.collectAsState()
                // The capsule tells only a person who sees it: not a minimised call, nor its window, nor under a ring's banner. A
                // recreation is the same screen
                val isCapsuleSeen = !inPip && state.waitingRing == null
                LifecycleStartEffect(id, isCapsuleSeen) {
                    val told = id?.takeIf { isCapsuleSeen }
                    told?.let { registry.translationOf(it)?.setCapsuleSeen(true) }
                    onStopOrDispose { if (!isChangingConfigurations) told?.let { registry.translationOf(it)?.setCapsuleSeen(false) } }
                }
                var stage by remember(id) { mutableStateOf<Rect?>(null) }
                val spec = PipSpec(isAllowed = state.canPip(), callId = id, isMuted = state.isMuted, stage = stage.takeIf { state.isVideoLive })
                LaunchedEffect(spec) { applyPip(spec) }
                val isDark = !ElementTheme.isLightTheme
                // Of the call shown, and silence before there is one: the screen around them stays the same
                val voices = remember(id) { id?.let(registry::voiceLevelsOf) ?: CallVoiceLevels.Silence }
                ProvideCallVoices(voices) {
                    CallScreenView(
                        state = state,
                        onMinimise = ::minimise,
                        onOpenSettings = { unlocked { openAppSettings() } }, // on the lock screen Settings would open behind the keyguard
                        isInPip = inPip,
                        onStageBounds = { stage = it },
                        onOpenDevices = { openDevices(isDark) },
                        video = { source, look, modifier ->
                            SessionVideo(id, source, look, modifier) { callId, wanted -> registry.session(callId)?.video(wanted) }
                        },
                    )
                }
            }
        }
    }

    /** Android is told what PiP is now: on 12+ it goes there by itself on leaving the app, while it is allowed (§ 6.7). */
    private fun applyPip(spec: PipSpec) {
        pipSpec = spec
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !hasPip()) return
        runCatchingExceptions { setPictureInPictureParams(pipParams(spec)) }
            .onFailure { Timber.w("The call's picture-in-picture couldn't be set: %s", it.javaClass.simpleName) }
    }

    /**
     * Minimise, by its button or Back: a live video call goes into its floating window over the app, as Android's PiP guide has a
     * video do when the person navigates back from it; an audio call, PiP refused or turned off for the app: the call bar.
     */
    private fun minimise() {
        val spec = pipSpec
        val isInWindow = spec != null && spec.isAllowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && hasPip() &&
            runCatchingExceptions { enterPictureInPictureMode(pipParams(spec)) }
                .onFailure { Timber.w("The call couldn't go to picture-in-picture: %s", it.javaClass.simpleName) }
                .getOrDefault(false)
        if (isInWindow) return
        // Only a started screen is counted: its stop is the one said now
        if (!isStopToldOnMinimise && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            isStopToldOnMinimise = true
            registry.callScreenStopped(isRecreating = false)
        }
        finish()
    }

    /**
     * A page of the app, of the call's own account: the call goes on, minimised, and its bar or window leads back; one that just ended is
     * left. On a locked phone the app would wait behind the keyguard, so that goes first: an unlock taken back leaves the person here, with
     * what they had open. [onLeaving]: the screen is left now.
     */
    @VisibleForTesting
    internal fun openInApp(target: SpiralTarget, onLeaving: () -> Unit = {}) {
        val id = callId.value ?: return
        val sessionId = (registry.calls.value[id] ?: registry.ended.value[id])?.sessionId ?: return
        unlocked {
            onLeaving()
            if (registry.calls.value[id]?.state?.isOver == false) minimise() else finish()
            startActivity(mainIntents.intent(sessionId, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** The account's page is being looked up. */
    private var devicesJob: Job? = null

    /**
     * The page with the devices of the call's own account, one of which stopped the call: over this screen, whose alert waits under it. On a
     * locked phone the keyguard goes first.
     */
    @VisibleForTesting
    internal fun openDevices(isDark: Boolean) {
        if (devicesJob?.isActive == true) return
        val call = callId.value?.let { registry.calls.value[it] ?: registry.ended.value[it] }
        val sessionId = call?.sessionId ?: endNotice.value?.sessionId ?: return
        devicesJob = lifecycleScope.launch {
            val url = ownDevices.urlOf(sessionId) ?: return@launch toast(CommonStrings.error_unknown)
            unlocked { openUrlInChromeCustomTab(null, isDark, url) }
        }
    }

    /** Runs [action] once the phone is unlocked, at once when it is; never when the person takes the unlock back. */
    private fun unlocked(action: () -> Unit) {
        val keyguard = getSystemService<KeyguardManager>()
        if (keyguard?.isKeyguardLocked != true || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return action()
        keyguard.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = action()
            }
        )
    }

    /** Below Android 12 the screen goes to PiP itself as the person leaves the app (§ 6.7). */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val spec = pipSpec ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return
        if (!spec.isAllowed || !hasPip()) return
        runCatchingExceptions { enterPictureInPictureMode(pipParams(spec)) }
            .onFailure { Timber.w("The call couldn't go to picture-in-picture: %s", it.javaClass.simpleName) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        // While the window shows, the bar steps aside. Closing the window stops this screen and nothing else: the call goes on,
        // the bar and its notification lead back
        isInPip.value = isInPictureInPictureMode
        registry.callScreenInWindow(isInPictureInPictureMode)
    }

    private fun hasPip() = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    override fun onStart() {
        super.onStart()
        // Seen again, full or in the window: a camera the person had on comes back
        isStopToldOnMinimise = false
        registry.callScreenStarted()
        // A screen made again while in the window (a font size or a language changed) gets no change of mode to say so: it
        // draws the window's stage, and the bar stays aside
        isInPip.value = isInPictureInPictureMode
        registry.callScreenInWindow(isInPictureInPictureMode)
    }

    override fun onStop() {
        // The person left the screen: a tap still waiting for the notice's check never starts a call later by surprise. A recreation keeps it
        if (!isChangingConfigurations) dropNoticeTap()
        // Nobody can see the call (the screen off or locked, the window closed, minimised to the bar): the camera pauses. A
        // recreation is the same screen coming back at once, not a pause. A minimise said it already
        if (!isStopToldOnMinimise) registry.callScreenStopped(isRecreating = isChangingConfigurations)
        isStopToldOnMinimise = false
        // The window closed with its ✕ stops the screen: the bar is the way back again. A recreation keeps the window
        if (!isChangingConfigurations) registry.callScreenInWindow(false)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        isResumedHere = true
        isUnlocked.value = !isKeyguardLocked()
        tellBannerShowable()
        clearEndNotification()
    }

    override fun onPause() {
        isResumedHere = false
        tellBannerShowable()
        super.onPause()
    }

    private fun tellBannerShowable() = registry.callScreenShown(isResumedHere && canShowBanner)

    /** The person opened call [id] by its id (the bar, the notification, an answer): a held one is swapped in by the registry. */
    private fun openCall(id: String) {
        openedId = id
        registry.opened(id)
    }

    /**
     * One rule for which call the screen shows (W7 § 8.4): the call it was opened on, until that call is held behind another or
     * its end has been said; then the active call, if one is on, else the screen leaves. So a swap, an answer from the banner
     * and the held call resuming after the active one ended all bring the active call's screen.
     */
    private fun followTheActiveCall() {
        lifecycleScope.launch {
            registry.slots.collect { slots ->
                val shown = callId.value ?: return@collect
                val active = slots.active?.takeUnless { it.id in slots.ending } ?: return@collect
                // Opened by its id while held: the registry swaps it in, and the screen waits for that rather than leave it
                if (active.id == openedId) openedId = null
                if (slots.held?.id == shown && active.id != shown && shown != openedId) callId.value = active.id
            }
        }
    }

    /** The shown call's end was said: the active call, another one, takes the screen; with none on, it leaves. */
    private fun closeOrShowTheActiveCall() {
        val slots = registry.slots.value
        val active = slots.active?.takeUnless { it.id in slots.ending }?.id
        val isOn = active != null && registry.calls.value[active]?.state?.isOver == false
        if (isOn && active != callId.value && pendingId == null) callId.value = active else finish()
    }

    /** Accept on a ring's banner: answered from this visible screen; the call it becomes takes the screen once it is on (S2). */
    private fun answerWaiting(ringId: String) {
        lifecycleScope.launch {
            val answered = registry.answer(ringId)
            if (answered is CallStart.Started && registry.slots.value.active?.id == answered.id) {
                ownCallIds += answered.id
                callId.value = answered.id
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        showOverTheLockScreenIfLocked()
        val openId = intent.getStringExtra(EXTRA_CALL_ID)
        endNotice.value = null
        dropNoticeTap()
        if (isLostEnd(intent)) {
            // The notification of a refused call whose end the registry let go: its alert takes the screen, as an open would
            leaveTheStart()
            callId.value = null
            showEndNotice()
        } else if (openId != null) {
            // A call that is on (an answer, the bar) takes the screen: a start it was waiting on is no longer the screen's, and
            // gives up in the registry rather than replacing that call unseen
            leaveTheStart()
            openCall(openId)
            if (!intent.followsCall()) ownCallIds += openId
            callId.value = openId
        } else if (intent.hasExtra(EXTRA_ROOM_ID)) {
            // Call from another chat while this screen is up: a new outgoing call, which replaces the live one (W7 § 8.4). The
            // registry makes a second Call for a room whose start is under way that same start, one for the room of the call
            // that is on that call. The earlier start is left at once (the new one may wait for a permission first, or be
            // refused it), so it neither registers unseen nor reaches the screen. A prompt still up is not asked again (Android
            // would answer a second one at once, empty): its answer starts this newest Call, read from the intent set above
            leaveTheStart()
            callId.value = null
            if (promptAsked != null) isPromptMine = true else askToStart()
        }
    }

    /** A refused ring was set aside: the same call, placed afresh. The screen may have been opened by the call's id, so the room is the call's. */
    private fun callAgain(call: CallSnapshot) {
        if (asksFirst(call.sessionId, call.roomId, call.media)) return
        setIntent(startIntent(this, call.sessionId, call.roomId, call.media))
        leaveTheStart()
        callId.value = null
        askToStart()
    }

    /** The question before a call that would end another one, over this screen, which stays as it is until its yes calls ([onNewIntent]). */
    private fun asksFirst(sessionId: SessionId, roomId: RoomId, media: CallMedia): Boolean {
        val question = callStarts.question(this, sessionId, roomId, media) ?: return false
        startActivity(question)
        return true
    }

    /**
     * A refused call's notification (D9) opened on an end the registry no longer has: the process died since, or later ends pushed it
     * out. Its alert comes from the notification, once its account is still signed in here and knows the room; otherwise, or if the
     * extras aren't what the notification writes, the screen closes and nothing starts. [isTapWaiting]: «Call anyway» was tapped
     * before a recreation, while the check ran.
     */
    private fun showEndNotice(isTapWaiting: Boolean = false) {
        // The notification's intent carries a room: this screen never takes it as an ask to call
        isStartAsked = true
        isNoticeChecked = false
        dropNoticeTap()
        val notice = EndNotice.from(intent, intent.getStringExtra(EXTRA_CALL_ID)) ?: return finish()
        // Shown at once, not an untitled «Connecting» while the account restores; «Call anyway» waits for the check
        endNotice.value = notice
        if (isTapWaiting) keepNoticeTap()
        noticeCheckJob = lifecycleScope.launch {
            if (noticeRooms.isKnown(notice.sessionId, notice.roomId)) {
                isNoticeChecked = true
                // A tap during the check was the person's ask: it runs once, on the screen in sight (a start needs it so), unless the
                // alert was closed or replaced meanwhile
                if (isNoticeTapWaiting.value) {
                    lifecycle.withStarted {
                        if (isNoticeTapWaiting.value && endNotice.value == notice && !isFinishing) callAgainFromNotice(notice)
                    }
                }
            } else {
                // Signed out, or the room unknown: the tap is dropped with the alert, and nothing starts
                dropNoticeTap()
                endNotice.value = null
                finish()
            }
        }
    }

    /** Whether [intent] is a refused call's notification whose end the registry let go. */
    private fun isLostEnd(intent: Intent): Boolean {
        if (!EndNotice.isIn(intent)) return false
        val id = intent.getStringExtra(EXTRA_CALL_ID) ?: return true
        return id !in registry.calls.value && id !in registry.ended.value
    }

    /**
     * «Call anyway» on a notice's alert: a fresh call to its room, through the same start as Call in a chat. Tapped before the notice's
     * check passed, it is remembered, and runs when the check does ([keepNoticeTap]).
     */
    private fun callAgainFromNotice(notice: EndNotice) {
        if (!isNoticeChecked) return keepNoticeTap()
        dropNoticeTap()
        if (asksFirst(notice.sessionId, notice.roomId, notice.media)) return
        endNotice.value = null
        setIntent(startIntent(this, notice.sessionId, notice.roomId, notice.media))
        leaveTheStart()
        callId.value = null
        // A prompt still up is not asked again (Android would answer a second one at once, empty): its answer starts this call
        if (promptAsked != null) isPromptMine = true else askToStart()
    }

    /**
     * The tap waits for the notice's check, its button busy, but no longer than a call's start waits for its room: an account that never
     * opens is then said as that start says it, and neither the tap nor the check starts anything later.
     */
    private fun keepNoticeTap() {
        if (isNoticeTapWaiting.value) return
        isNoticeTapWaiting.value = true
        liveNoticeTap = UUID.randomUUID().toString()
        noticeTapLimitJob = lifecycleScope.launch {
            delay(NOTICE_TAP_LIMIT)
            Timber.w("A refused call's account and room weren't read in time")
            noticeCheckJob?.cancel()
            dropNoticeTap()
            startAlert.value = CallAlert.Failed(CallFailure.COULD_NOT_CONNECT)
        }
    }

    private fun dropNoticeTap() {
        isNoticeTapWaiting.value = false
        liveNoticeTap = null
        noticeTapLimitJob?.cancel()
    }

    /**
     * The alert of a refused call's end shows on this screen ([room], its call's; null once it is gone): the person sees it here, so
     * the notification saying it goes, once the screen is in front (D9). A screen behind the person's other app clears nothing.
     */
    private fun endAlertShown(room: Pair<SessionId, RoomId>?) {
        endAlertRoom = room
        if (isResumedHere) clearEndNotification()
    }

    private fun clearEndNotification() {
        endAlertRoom?.let { (sessionId, roomId) -> refusedCalls.clear(sessionId, roomId) }
    }

    /**
     * The start this screen asked for, or the prompt before it, is no longer its own: its wait ends, the prompt's answer is
     * ignored, and the registry gives the start up if it is still opening.
     */
    private fun leaveTheStart() {
        noticeCheckJob?.cancel()
        startJob?.cancel()
        pendingId?.let(registry::abandonStart)
        pendingId = null
        isPromptMine = false
        startAlert.value = null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_CALL_ID, callId.value)
        outState.putBoolean(STATE_START_ASKED, isStartAsked)
        outState.putString(STATE_PENDING_ID, pendingId)
        outState.putStringArrayList(STATE_PROMPT_ASKED, promptAsked)
        outState.putBoolean(STATE_PROMPT_MINE, isPromptMine)
        outState.putString(STATE_NOTICE_TAP, liveNoticeTap.takeIf { isNoticeTapWaiting.value })
        outState.putString(STATE_START_ALERT, startAlert.value?.let(::keyOf))
    }

    override fun onDestroy() {
        unlockReceiver?.let { runCatchingExceptions { unregisterReceiver(it) } }
        unlockReceiver = null
        super.onDestroy()
    }

    /** The microphone first, and a video call's camera with it; a refused camera leaves an audio call (W7 § 10.2). */
    private fun askToStart() {
        isStartAsked = true
        val wanted = wantedToStart()
        if (wanted.isEmpty()) start() else ask(wanted)
    }

    /** The microphone, and a video call's camera with it, that this screen's newest Call still lacks. */
    private fun wantedToStart(): List<String> = buildList {
        if (!has(Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
        if (media() == CallMedia.VIDEO && !has(Manifest.permission.CAMERA)) add(Manifest.permission.CAMERA)
    }

    private fun ask(permissions: List<String>) {
        promptAsked = ArrayList(permissions)
        isPromptMine = true
        startPermissions.launch(permissions.toTypedArray())
    }

    private fun start() {
        val sessionId = intent.getStringExtra(EXTRA_SESSION_ID)?.let(::SessionId)
        val roomId = intent.getStringExtra(EXTRA_ROOM_ID)?.let(::RoomId)
        if (sessionId == null || roomId == null) return finish()
        val id = UUID.randomUUID().toString().also { pendingId = it }
        startJob = lifecycleScope.launch { show(registry.start(id, sessionId, roomId, media())) }
    }

    /**
     * Recreated before its start's outcome was shown: the start ran on in the registry, and this screen reads what it came
     * to, or waits for it as long as the registry's start may take; an outcome that landed during the recreation is shown
     * now. Its own start may have joined an earlier one (a double tap), whose call has that start's id: the outcome names it.
     * A start this process never saw (it died) left its call in the room, or nothing, and the screen leaves.
     */
    private fun awaitTheStart() {
        val id = pendingId ?: return
        val sessionId = intent.getStringExtra(EXTRA_SESSION_ID)?.let(::SessionId)
        val roomId = intent.getStringExtra(EXTRA_ROOM_ID)?.let(::RoomId)
        if (sessionId == null || roomId == null) return finish()
        startJob = lifecycleScope.launch {
            val started = registry.startOutcome(id)
                ?: registry.calls.value.values
                    .firstOrNull { it.sessionId == sessionId && it.roomId == roomId && !it.state.isOver }
                    ?.let { CallStart.Started(it.id) }
                ?: CallStart.Gone
            show(started)
        }
    }

    private fun show(started: CallStart) {
        // Shown: a recreation shows the call or the alert, and waits for no start
        pendingId = null
        when (started) {
            is CallStart.Started -> {
                ownCallIds += started.id
                callId.value = started.id
            }
            CallStart.ServiceRefused -> startAlert.value = CallAlert.Failed(CallFailure.COULD_NOT_CONNECT)
            CallStart.PhoneCallActive -> startAlert.value = CallAlert.PhoneCallActive
            CallStart.Gone -> finish()
        }
    }

    private fun media() = if (intent.getStringExtra(EXTRA_MEDIA) == CallMedia.VIDEO.name) CallMedia.VIDEO else CallMedia.AUDIO

    private fun has(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    /** Only a call answered or started from the lock screen shows over it (K1–K3 § 6.7). */
    private fun showOverTheLockScreenIfLocked() {
        if (!isKeyguardLocked() || unlockReceiver != null) return
        isUnlocked.value = false
        showWhenLocked(true)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // Unlocked: the call's screen is an ordinary screen again
                showWhenLocked(false)
                unregisterReceiver(this)
                unlockReceiver = null
                isUnlocked.value = true
            }
        }
        // Exported, as System UI sends it under its own uid and not the system's; no other app may send this protected broadcast
        ContextCompat.registerReceiver(this, receiver, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_EXPORTED)
        unlockReceiver = receiver
    }

    private fun isCallOn() = callId.value?.let { registry.calls.value[it] }?.state?.isOver == false

    private fun isKeyguardLocked() = getSystemService<KeyguardManager>()?.isKeyguardLocked == true

    private fun showWhenLocked(show: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(show)
            setTurnScreenOn(show)
        } else {
            val flags = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            @Suppress("DEPRECATION")
            if (show) window.addFlags(flags) else window.clearFlags(flags)
        }
    }

    companion object {
        private const val EXTRA_CALL_ID = "md.spiral.EXTRA_CALL_ID"
        private const val EXTRA_SESSION_ID = "md.spiral.EXTRA_SESSION_ID"
        private const val EXTRA_ROOM_ID = "md.spiral.EXTRA_ROOM_ID"
        private const val EXTRA_MEDIA = "md.spiral.EXTRA_MEDIA"
        @VisibleForTesting
        internal const val EXTRA_FOLLOWS_CALL = "md.spiral.EXTRA_FOLLOWS_CALL"
        private const val STATE_START_ASKED = "start_asked"
        private const val STATE_PENDING_ID = "pending_id"
        private const val STATE_PROMPT_ASKED = "prompt_asked"
        private const val STATE_PROMPT_MINE = "prompt_mine"
        private const val STATE_NOTICE_TAP = "notice_tap"
        private const val STATE_START_ALERT = "start_alert"

        /** Why a start failed, kept across a recreation: the alerts a start can raise, by name. */
        private fun keyOf(alert: CallAlert): String? = when (alert) {
            is CallAlert.Failed -> "failed:${alert.failure.name}"
            CallAlert.MicrophoneDenied -> "microphone"
            CallAlert.PhoneCallActive -> "phone"
            is CallAlert.RingRefused, CallAlert.CameraDenied, CallAlert.CameraFailed -> null
        }

        private fun startAlertOf(key: String): CallAlert? = when {
            key == "microphone" -> CallAlert.MicrophoneDenied
            key == "phone" -> CallAlert.PhoneCallActive
            key.startsWith("failed:") -> CallFailure.entries.firstOrNull { it.name == key.removePrefix("failed:") }?.let(CallAlert::Failed)
            else -> null
        }

        /**
         * The waiting «Call anyway» tap on a notice, for as long as it waits, in this process's memory alone: Android 7 to 8.1 save the
         * screen's state before the stop that drops the tap, so a saved one counts only while it is still this one.
         */
        @VisibleForTesting
        internal var liveNoticeTap: String? = null

        @VisibleForTesting
        internal var bindingsOf: (Context) -> SpiralCallActivityBindings = { it.bindings() }

        /** An outgoing call in [roomId], which ends whatever call is on: [CallStarts] asks before it is sent. */
        internal fun startIntent(context: Context, sessionId: SessionId, roomId: RoomId, media: CallMedia): Intent =
            Intent(context, SpiralCallActivity::class.java)
                .putExtra(EXTRA_SESSION_ID, sessionId.value)
                .putExtra(EXTRA_ROOM_ID, roomId.value)
                .putExtra(EXTRA_MEDIA, media.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /**
         * The screen of call [callId], which is on. By default the person has just answered it (Element's ring screen opens it so), and
         * its end is said whenever it comes; [followsCall] when our bar or the ongoing call's notification opens it, perhaps late, so a
         * call over before its first frame closes the screen silently.
         */
        fun openIntent(context: Context, callId: String, followsCall: Boolean = false): Intent =
            Intent(context, SpiralCallActivity::class.java)
                .putExtra(EXTRA_CALL_ID, callId)
                .putExtra(EXTRA_FOLLOWS_CALL, followsCall)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        private fun Intent.followsCall() = getBooleanExtra(EXTRA_FOLLOWS_CALL, false)
    }
}

/** How long «Call anyway» waits for the notice's account and room, as long as a call's start may take to open them. */
@VisibleForTesting
internal val NOTICE_TAP_LIMIT = 20.seconds

/** This app's page in the system's Settings, where a refused permission is turned on (W7 § 9). */
fun Activity.openAppSettings() {
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
}
