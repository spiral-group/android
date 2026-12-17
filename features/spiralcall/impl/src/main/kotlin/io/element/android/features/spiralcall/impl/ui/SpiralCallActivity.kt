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
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.lifecycleScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import io.element.android.compound.colors.SemanticColorsLightDark
import io.element.android.features.enterprise.api.EnterpriseService
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.impl.audio.CallAudio
import io.element.android.features.spiralcall.impl.registry.CallClock
import io.element.android.features.spiralcall.impl.registry.CallRegistry
import io.element.android.features.spiralcall.impl.registry.CallStart
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.designsystem.theme.ElementThemeApp
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.api.store.AppPreferencesStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.UUID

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

    private val callId = MutableStateFlow<String?>(null)
    private val startAlert = MutableStateFlow<CallAlert?>(null)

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

    /** Whether the screen is in picture-in-picture: it draws only the stage then. */
    private val isInPip = MutableStateFlow(false)

    /** What PiP is for the call shown now, as last given to Android. */
    @VisibleForTesting
    internal var pipSpec: PipSpec? = null
        private set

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
        // Opened on a call that is on (the bar, the notification, an answer): the person's latest ask
        if (savedInstanceState == null) intent.getStringExtra(EXTRA_CALL_ID)?.let(::openCall)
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
            onEndWhileStarting = ::leaveTheStart,
            onAnswerWaiting = ::answerWaiting,
            members = members,
            isOwnCall = ownCallIds::contains,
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
                LaunchedEffect(state.isCameraPermissionRequested) { if (state.isCameraPermissionRequested) cameraPermission.launch(Manifest.permission.CAMERA) }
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
                var stage by remember(id) { mutableStateOf<Rect?>(null) }
                val spec = PipSpec(isAllowed = state.canPip(), callId = id, isMuted = state.isMuted, stage = stage.takeIf { state.isVideoLive })
                LaunchedEffect(spec) { applyPip(spec) }
                CallScreenView(
                    state = state,
                    onMinimise = ::minimise,
                    onOpenSettings = ::openAppSettings,
                    isInPip = inPip,
                    onStageBounds = { stage = it },
                    video = { source, look, modifier ->
                        SessionVideo(id, source, look, modifier) { callId, wanted -> registry.session(callId)?.video(wanted) }
                    },
                )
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
        if (!isInWindow) finish()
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
        registry.callScreenStarted()
        // A screen made again while in the window (a font size or a language changed) gets no change of mode to say so: it
        // draws the window's stage, and the bar stays aside
        isInPip.value = isInPictureInPictureMode
        registry.callScreenInWindow(isInPictureInPictureMode)
    }

    override fun onStop() {
        // Nobody can see the call (the screen off or locked, the window closed, minimised to the bar): the camera pauses. A
        // recreation is the same screen coming back at once, not a pause
        registry.callScreenStopped(isRecreating = isChangingConfigurations)
        // The window closed with its ✕ stops the screen: the bar is the way back again. A recreation keeps the window
        if (!isChangingConfigurations) registry.callScreenInWindow(false)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        isResumedHere = true
        tellBannerShowable()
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
        if (openId != null) {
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

    /**
     * The start this screen asked for, or the prompt before it, is no longer its own: its wait ends, the prompt's answer is
     * ignored, and the registry gives the start up if it is still opening.
     */
    private fun leaveTheStart() {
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
        if (getSystemService<KeyguardManager>()?.isKeyguardLocked != true || unlockReceiver != null) return
        showWhenLocked(true)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // Unlocked: the call's screen is an ordinary screen again
                showWhenLocked(false)
                unregisterReceiver(this)
                unlockReceiver = null
            }
        }
        ContextCompat.registerReceiver(this, receiver, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_NOT_EXPORTED)
        unlockReceiver = receiver
    }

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
        private const val STATE_START_ALERT = "start_alert"

        /** Why a start failed, kept across a recreation: the alerts a start can raise, by name. */
        private fun keyOf(alert: CallAlert): String? = when (alert) {
            is CallAlert.Failed -> "failed:${alert.failure.name}"
            CallAlert.MicrophoneDenied -> "microphone"
            CallAlert.PhoneCallActive -> "phone"
            CallAlert.CameraDenied, CallAlert.CameraFailed -> null
        }

        private fun startAlertOf(key: String): CallAlert? = when {
            key == "microphone" -> CallAlert.MicrophoneDenied
            key == "phone" -> CallAlert.PhoneCallActive
            key.startsWith("failed:") -> CallFailure.entries.firstOrNull { it.name == key.removePrefix("failed:") }?.let(CallAlert::Failed)
            else -> null
        }

        @VisibleForTesting
        internal var bindingsOf: (Context) -> SpiralCallActivityBindings = { it.bindings() }

        /** An outgoing call in [roomId]. */
        fun startIntent(context: Context, sessionId: SessionId, roomId: RoomId, media: CallMedia): Intent =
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

/** This app's page in the system's Settings, where a refused permission is turned on (W7 § 9). */
fun Activity.openAppSettings() {
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
}
