/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.registry

import android.view.MotionEvent
import io.element.android.features.spiralpost.api.SpiralAppArtifactStore
import io.element.android.features.spiralpost.api.SpiralAppPostSession
import io.element.android.features.spiralpost.api.SpiralArtifactOutcome
import io.element.android.features.spiralpost.api.SpiralPostActivation
import io.element.android.features.spiralpost.api.SpiralPostCode
import io.element.android.features.spiralpost.api.SpiralPostFailure
import io.element.android.features.spiralpost.api.SpiralPostInstance
import io.element.android.features.spiralpost.host.client.SpiralPostsRelay
import io.element.android.features.spiralpost.host.ipc.SpiralGoneReason
import io.element.android.features.spiralpost.host.ipc.SpiralMountOutcome
import io.element.android.features.spiralpost.host.ipc.SpiralPostField
import io.element.android.features.spiralpost.host.ipc.SpiralPostHover
import io.element.android.features.spiralpost.host.ipc.SpiralPostTouch
import io.element.android.features.spiralpost.host.ipc.SpiralRevealOutcome
import io.element.android.features.spiralpost.impl.registry.SpiralPostLiveState.Phase
import io.element.android.features.spiralpost.impl.session.SpiralPostPreviewSession
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppCapability
import io.element.android.libraries.matrix.api.spiral.posts.SpiralHapticStrength
import io.element.android.libraries.matrix.api.spiral.posts.SpiralMountVerdict
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostTouches
import io.element.android.libraries.spiralrules.posts.SpiralPostBackoff
import io.element.android.libraries.spiralrules.posts.SpiralPostFallback
import io.element.android.libraries.spiralrules.posts.SpiralPostPicture
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay
import io.element.android.libraries.spiralrules.posts.SpiralPostRoom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.coroutines.CoroutineContext

/**
 * One timeline's interactive posts (W9 § 4, § 8; iOS `SpiralAppHostRegistry`): which post runs in which of `:posts`' slots, when it
 * starts, gives way, pauses and stops. One per timeline (room, thread, pinned), outside the list; rows come and go and report their place.
 *
 * **Who owns what (one rule).** The registry alone decides: which slot is live, parked or free, which post holds it, and which row shows
 * its surface. A row never takes a surface by itself, and `:posts` never decides what runs. Everything here runs on the context it was
 * given (the main thread in the app), so nothing here is locked; every suspension re-checks that what it acted for still holds.
 *
 * The pool ([SpiralPostPool]) is [maxLive] slots, live and parked together (§ 8.3), at most [SpiralPostPool.MAX_PARKED] parked.
 * Leaving the timeline ([close]) closes every slot: no WebView outlives its registry.
 *
 * @param context where the registry runs: the main thread in the app, a test dispatcher in tests.
 * @param slots `:posts`' slots as this timeline borrows them.
 * @param sessions makes a post's session, the first time it is wanted.
 * @param previewSessions makes a draft's preview session (I6 § 2.9), the first time it is wanted.
 * @param artifacts the verified artifacts.
 * @param rules the SDK's posts crate: whether a post's runtime plays here, and whether its artifact mounts.
 * @param phone the phone's verdict ([SpiralPostPlay]); a post runs only while it and its runtime allow.
 * @param maxLive the phone's budget of live posts.
 * @param config what a mount tells the app about its reader.
 * @param nowMillis a monotonic clock.
 * @param newTouches a new instance's touches and haptics, the crate's rules: one per app instance.
 * @param personAsked tells the room's feed the person asked for a post, whether or not it has a session.
 * @param isReaderExploring whether a screen reader explores by touch now (TalkBack): only then does a swipe of its bring a post's place into
 *   sight.
 * @param isAssistiveOn whether any accessibility service is on now (TalkBack, Switch Access, Voice Access): only then, or while the post's
 *   window has the input (a hardware key), does an action on a post's node count as the reader's touch. «Any service» is broad on purpose
 *   and harmless here: it decides only whether an action on a post's own node counts, and a service that never acts on a post's nodes (a
 *   password manager's autofill, a launcher) adds no touch by being on. It decides nothing about what a finger can do.
 */
@Suppress("LargeClass") // One owner of a room's live posts, their slots and sight: split, that one lifecycle would spread
class SpiralPostRegistry(
    context: CoroutineContext,
    private val slots: SpiralPostSlots,
    sessions: SpiralAppPostSession.Factory,
    previewSessions: SpiralPreviewSessions,
    private val artifacts: SpiralAppArtifactStore,
    private val rules: SpiralPostArtifacts,
    private val phone: StateFlow<SpiralPostFallback?>,
    private val maxLive: Int,
    private val config: Config,
    private val nowMillis: () -> Long,
    private val newTouches: () -> SpiralPostTouches,
    private val personAsked: (EventId) -> Unit,
    private val isReaderExploring: () -> Boolean,
    private val isAssistiveOn: () -> Boolean,
) {
    /**
     * What a mount tells the app about its reader.
     *
     * @property viewerId the reader's Matrix id.
     * @property language the reader's language, asked at each mount.
     * @property textScale the phone's text size, asked at each mount (W9 § 8.8).
     * @property density the screen's pixels per dp, for the pictures' width.
     */
    class Config(val viewerId: String, val language: () -> String, val textScale: () -> Float, val density: Float)

    private val scope = CoroutineScope(context + SupervisorJob(context[Job]))
    private val keeper = SpiralPostSessionKeeper(scope, sessions, previewSessions)
    private val pool = SpiralPostPool(maxLive, slots)
    private val owner = arrayOfNulls<Entry>(maxLive)

    // The row a slot's next surface goes to, and the last surface handed out (consumed: the row's `SurfaceView` owns it)
    private val awaitingRow = arrayOfNulls<SpiralPostRow>(maxLive)
    private val handedOut = arrayOfNulls<Any>(maxLive)
    private val presented = arrayOfNulls<CompletableDeferred<Unit>>(maxLive)

    // The part of its place each open slot was last told it shows (`null`: all of it); none since it was (re)opened
    private val shownSent = HashMap<Int, IntRange?>()

    // The post whose mount in a slot was just lost: the relay answers a mount `Lost` before it says why the app went (`gone`)
    private val lostBy = arrayOfNulls<Entry>(maxLive)
    private val entries = LinkedHashMap<EventId, Entry>()

    /** The post open full screen; however its viewer closes, the others wake at once. */
    private val sight = SpiralPostSight { scope.launch { wakeOthers() } }
    private val asks = Channel<EventId>(Channel.CONFLATED)
    private var lastMoveAt = nowMillis() - STILL_AFTER_MILLIS
    private var wasStill = true
    private var isCovered = false
    private var isForeground = true
    private var noSparesUntil = Long.MIN_VALUE
    private var isConnected = false
    private var isClosed = false
    private var awayJob: Job? = null
    private val watchdog = SpiralPostWatchdog(scope, WATCH_EVERY_MILLIS) { watch() }

    init {
        require(maxLive in 1..MAX_LIVE)
        for (slot in 0 until maxLive) {
            scope.launch { slots.surface(slot).collect { onSurface(slot, it) } }
        }
        scope.launch { slots.gone.collect { (slot, reason) -> onGone(slot, reason) } }
        scope.launch { slots.inputs.collect(::onInput) }
        scope.launch {
            var wasLive = false
            slots.state.collect { state ->
                val isLive = state == SpiralPostsRelay.State.Live
                if (isLive && !wasLive) {
                    // The blip is over: what it marked was never the posts' own failure
                    takeBackFailedForNow(entries.values)
                    armInSight()
                }
                wasLive = isLive
                noteNotLive()
            }
        }
    }

    /** Slots with a WebView, live and parked: never more than [maxLive]. */
    val openSlots: Int get() = pool.openSlots

    /** Slots running (or starting) a post. */
    val liveSlots: Int get() = pool.liveSlots

    private val mutableHoldsKeyboard = MutableStateFlow(false)

    // The post whose page holds the keyboard, as its page last said
    private var keyboardOwner: Entry? = null
        set(value) {
            field = value
            mutableHoldsKeyboard.value = value != null
            if (value == null) keyboardPlace = null
        }

    // Where the owner's page showed as it took the keyboard: moved anywhere else (its viewer, another row), it holds it no more. That place
    // keeps itself in sight while the keyboard opens, rather than slide out of the list under it
    private var keyboardPlace: SpiralPostRow? = null
        set(value) {
            if (field === value) return
            field?.keepInSight(false)
            field = value
            value?.keepInSight(true)
        }

    /** Whether one of this timeline's posts holds the keyboard: BACK then closes the keyboard ([dropKeyboard]), not the screen. */
    val holdsKeyboard: StateFlow<Boolean> = mutableHoldsKeyboard.asStateFlow()

    /** Whether the watchdog beats: only while posts are bound and the timeline is in sight, never in the background. */
    val isWatching: Boolean get() = watchdog.isBeating

    /** How many times the watchdog has woken: what a timeline costs while nobody looks at it. */
    val watchBeats: Int get() = watchdog.beats

    // Rows

    /**
     * A post's row came into the list (W9 § 4.5.1). A post with no event id yet (a local echo) is never registered: its row doesn't call.
     * A row handed a new post drops the old one; a post shown in a second row moves there.
     */
    fun attach(post: SpiralPostSource, row: SpiralPostRow): StateFlow<SpiralPostLiveState> {
        if (isClosed) return MutableStateFlow(SpiralPostLiveState.Initial).asStateFlow()
        connect()
        entries.values.filter { it.row === row && it.post.eventId != post.eventId }.forEach { detach(it.post.eventId, row) }
        val entry = entries.getOrPut(post.eventId) { Entry(post, nowMillis(), sight, ::shownChanged) }
        if (entry.post.sha256 != post.sha256) {
            // An edit: the app runs the new artifact, its old picture is no longer true
            stop(entry, park = true)
            entry.edited()
        } else if (entry.post.title != post.title) {
            // An edit of the title alone (an edit event, a draft's new version with the same code): the shell names its page at mount,
            // so a running app mounts again under the new one; its picture is still true. Rare, so a remount is its whole cost
            stop(entry, park = true)
        }
        entry.post = post
        if (entry.row !== row) {
            entry.leaveRowFor(row)
            entry.row = row
            entry.rowSeen = 0.0
            entry.lastTop = Int.MIN_VALUE
        }
        entry.session?.readIfStale()
        // Open full screen, the app stays in the viewer until it closes
        if (entry.slot != NO_SLOT && entry.viewer == null) present(entry)
        noteNotLive()
        trim()
        return entry.state.asStateFlow()
    }

    /**
     * Where [row] of [eventId] is: [seen] of it in sight, its [top] in the window (a change means the list moves), and which of its pixel
     * rows show ([shown], the row's own; `null`: all of them), which a screen reader in its app keeps to.
     */
    fun moved(eventId: EventId, row: SpiralPostRow, seen: Double, top: Int, shown: IntRange? = null) {
        val entry = entries[eventId]?.takeIf { it.row === row } ?: return
        entry.rowShown = shown
        val now = nowMillis()
        if (top != entry.lastTop) {
            if (entry.lastTop != Int.MIN_VALUE) lastMoveAt = now
            entry.lastTop = top
        }
        entry.rowSeen = seen
        if (seen > 0) entry.wantedAt = now else entry.leftSight()
        if (entry.slot != NO_SLOT) {
            placed(entry)
        } else if (entry.seen > 0 && entry.arming == null) {
            arm(entry)
        }
    }

    /** The entry's place (its viewer, else its row) moved or changed size: its slot follows, and shows there or pauses. */
    private fun placed(entry: Entry) {
        val slot = entry.slot
        val place = entry.place ?: return show(entry)
        val window = place.window
        if (window != null && window.isResizeOf(pool.window[slot])) {
            pool.window[slot] = window
            slots.resize(slot, window.width, window.height)
        }
        if (entry.isRunning && entry.presentedIn !== place && awaitingRow[slot] !== place) present(entry)
        show(entry)
    }

    /**
     * A row left the list (W9 § 4.5.5): its post's app is kept (the rule that ended blank posts), paused while no row shows it; the
     * post seen most that waits for a slot is armed.
     */
    fun detach(eventId: EventId, row: SpiralPostRow) {
        val entry = entries[eventId]?.takeIf { it.row === row } ?: return
        entry.row = null
        entry.rowSeen = 0.0
        entry.leftSight()
        // A row kept for another post must not keep this one's surface: its SurfaceView could take the layer back
        if (entry.presentedIn === row) {
            row.clear()
            entry.presentedIn = null
        }
        if (entry.slot == NO_SLOT) {
            // Open in the viewer, between a restyle's two apps: the new one goes into the viewer, which the row's going doesn't touch
            if (sight.entry === entry) return trim()
            entry.cancelArming()
            entry.phase(Phase.Waiting)
        } else {
            awaitingRow[entry.slot]?.takeIf { it === row }?.let { awaitingRow[entry.slot] = null }
            show(entry)
        }
        armMostSeenWaiting()
        trim()
    }

    /**
     * A touch on [row], which shows [eventId] (AD68 (1)): forwarded to its app only while the app shows there, ready, in a timeline in sight;
     * never to a card, a failed or waiting post, a post away or stopped. Whether it went: a row whose touch didn't go lets the gesture pass.
     * A touch counts as the reader's for the app's own asks (W9 § 3.5), and a cancel (the list took the gesture) takes it back, as on iOS.
     */
    fun touch(eventId: EventId, row: SpiralPostRow, touch: SpiralPostTouch): Boolean {
        val entry = entries[eventId] ?: return false
        val slot = entry.slot
        val runsHere = !isClosed && slot != NO_SLOT && owner[slot] === entry && entry.isRunning
        val isCancel = touch.actionMasked == MotionEvent.ACTION_CANCEL
        // A cancel ends a gesture the app already has, wherever it shows now: it goes to the app that runs, so its page never waits for an end
        if (!runsHere || !isCancel && !mayHoldInput(entry, row)) return false
        if (!slots.touch(slot, touch)) return false
        if (isCancel) entry.activation?.revokeTouch() else entry.activation?.recordTouch()
        // A tap's end opens a second for its page's field; a cancel (the list's drag, a hold that opened the message's actions) closes it
        if (touch.actionMasked == MotionEvent.ACTION_UP) entry.lastTouchUpAt = nowMillis()
        if (isCancel) entry.lastTouchUpAt = Long.MIN_VALUE
        return true
    }

    /**
     * A screen reader's exploring finger on [row], which shows [eventId] (TalkBack inside a live post): forwarded as a touch would be, only
     * while the app shows there, ready, in a timeline in sight, so the page finds its own node under the finger. Whether it went. A hover is
     * never the reader's touch: nothing of it is recorded, no keyboard and no claim follow from it.
     */
    fun hover(eventId: EventId, row: SpiralPostRow, hover: SpiralPostHover): Boolean {
        val entry = entries[eventId] ?: return false
        if (!mayHoldInput(entry, row)) return false
        return slots.hover(entry.slot, hover)
    }

    // A screen reader's activations, and the places its swipes had the list bring into sight, each a second's budget of its own: a
    // person's double-taps come far slower than theirs, and a `:posts` gone wrong spending one (plan «Hardening (hardening 12's lane…)»,
    // (6)) leaves the other whole, so a real double-tap on another post's field still counts
    private val activations = SpiralReaderBudget(MAX_ACTIVATIONS_PER_SECOND, nowMillis)
    private val sights = SpiralReaderBudget(MAX_SIGHTS_PER_SECOND, nowMillis)

    /**
     * The reader acted on one of [entry]'s page's nodes (`:posts`' word, hostile): an accessibility service's action (TalkBack's double-tap,
     * Switch Access's select, Voice Access's «tap», a scroll, text into a field) or a hardware key's activation (Enter, Space, the D-pad's
     * centre) while the page has the keys. It counts as the reader's touch (W9 § 3.5; operator, 2026-12-09: any action through an
     * accessibility service touches the post), and as a tap's end for the page's field, only while an accessibility service is on or the
     * post's window has the input, the app shows ready in sight, and within [MAX_ACTIVATIONS_PER_SECOND]. One that landed on a field
     * ([isField]) gives the post's window the input, as a tap's end does, so the field `:posts` tells next takes the keyboard
     * ([placeForKeyboard]).
     */
    private fun activated(entry: Entry, isField: Boolean) {
        val refusal = when {
            !isAssistiveOn() && entry.presentedIn?.hasInput != true -> "no accessibility service is on and its window hasn't the keys"
            !mayHoldInput(entry) -> "its post isn't shown ready, in sight"
            !activations.take() -> "past the budget"
            else -> null
        }
        if (refusal != null) {
            Timber.d("The reader's action on a post counts for nothing: $refusal")
            return
        }
        entry.activation?.recordTouch()
        entry.lastTouchUpAt = nowMillis()
        if (isField) entry.presentedIn?.takeInput()
    }

    /**
     * A screen reader's swipe landed on [entry]'s page where the list hides it (`:posts`' word): its row brings [place] into sight, as the
     * list does for its own items a reader moves to. As for an activation, only while TalkBack explores by touch, the post shows ready,
     * within the budget, and only the part of [place] inside the row; and never while the list moves (the reader's own drag), nor more
     * than once a second for a row, so a `:posts` gone wrong can't keep pulling the list back to its post.
     */
    private fun bringIntoSight(entry: Entry, place: SpiralPostField) {
        val row = entry.presentedIn
        val inside = row?.window?.let { place.within(it.width, it.height) }
        val refusal = when {
            !isReaderExploring() -> "no screen reader explores by touch"
            row == null || !mayHoldInput(entry, row) -> "its post isn't shown ready, in sight"
            inside == null -> "the place isn't in its row"
            !isStill -> "the list moves"
            entry.sightAt != Long.MIN_VALUE && nowMillis() - entry.sightAt in 0 until SIGHT_EVERY_MILLIS -> "its row moved for one a moment ago"
            !sights.take() -> "past the budget"
            else -> null
        }
        if (refusal != null || row == null || inside == null) {
            Timber.d("A post's place a screen reader moved to stays where it is: $refusal")
            return
        }
        entry.sightAt = nowMillis()
        row.bringIntoSight(inside)
    }

    /** Whether [entry]'s app may take the reader's input: it shows (in [row], when one is named), ready, in a timeline in sight. */
    private fun mayHoldInput(entry: Entry, row: SpiralPostRow? = entry.presentedIn): Boolean {
        val runsHere = entry.slot != NO_SLOT && owner[entry.slot] === entry && entry.isRunning
        val isShownReady = row != null && entry.presentedIn === row && entry.state.value.phase == Phase.Ready
        return runsHere && isShownReady && !isClosed && !isAway
    }

    /** BACK while a post held the keyboard: the keyboard goes, the post's field lets go, and BACK leaves nothing else. */
    fun dropKeyboard() {
        val entry = keyboardOwner ?: return
        keyboardOwner = null
        if (entry.slot != NO_SLOT) slots.blur(entry.slot)
    }

    /**
     * The phone's keyboard shows ([shown]) over [row], whose post's window has the input, or it closed. Back is the keyboard's whenever it
     * shows over a post, however it opened: the page's word may have come before the input method served it (no field yet, «holds none»)
     * while WebView opened the keyboard itself a moment later, and Back would leave the room under it. Taking Back only closes a keyboard
     * already open, so nothing of the page's is needed for it; the keyboard closed, Back is the screen's again.
     */
    fun keyboardOver(eventId: EventId, row: SpiralPostRow, shown: Boolean) {
        val entry = entries[eventId]?.takeIf { it.presentedIn === row } ?: return
        when {
            shown && keyboardOwner == null && mayHoldInput(entry, row) -> {
                Timber.d("The keyboard shows over a post that has the input: Back closes it")
                keyboardOwner = entry
                keyboardPlace = row
            }
            !shown && keyboardOwner === entry && keyboardPlace === row -> keyboardOwner = null
        }
    }

    /** [entry]'s app went: its page holds no keyboard any more, and Back is the screen's again. */
    private fun letKeyboardGo(entry: Entry?) {
        if (entry != null && keyboardOwner === entry) keyboardOwner = null
    }

    /**
     * [entry] stopped showing, ready, in sight: a keyboard its page held goes ([SpiralPostSlots.blur]), and Back is the screen's again,
     * whatever its page says later. Told by the entry at each change of its place or phase, and by the timeline as it goes away.
     */
    private fun keepKeyboard(entry: Entry) {
        if (keyboardOwner !== entry || mayHoldInput(entry) && entry.presentedIn === keyboardPlace) return
        Timber.d("A post holding the keyboard stopped showing where it took it: the keyboard goes")
        keyboardOwner = null
        if (entry.slot != NO_SLOT) slots.blur(entry.slot)
    }

    /** [entry]'s place or phase changed: a keyboard its page held may have to go, and a post opened for its field takes the input there. */
    private fun shownChanged(entry: Entry) {
        keepKeyboard(entry)
        moveField(entry)
    }

    /**
     * [entry]'s field, which the reader just tapped ([tapAt]), can't stay in sight in its row once the keyboard is open (a room in landscape
     * keeps no room for a row): no keyboard opens over the row, whose list would push it out and close the keyboard again. The post asks
     * for the whole screen, as its own `ui.expand` does, and once it shows ready there its window takes the input ([moveField]): the same
     * app, its field and its text kept.
     */
    private fun openForField(entry: Entry, tapAt: Long) {
        Timber.d("A post's field has no room above the keyboard in its row: the post opens full screen, where typing goes on")
        entry.fieldMovingFor = tapAt
        asks.trySend(entry.post.eventId)
    }

    /**
     * [entry] shows ready full screen, opened for its field ([openForField]): the viewer's surface takes the input, so the page holds its
     * field again, with its caret (`:posts` gives a page back the focus it let go of as its window lost it). The keyboard waits for a tap
     * on the field there, which opens it as for any field in the viewer: WebView keeps a field in sight as the keyboard shortens the viewer
     * only for a keyboard it opened itself (measured on API 37: one opened for the page right away left the viewer showing the post's top,
     * the field below, until the first key). Only for the tap it was opened for, still standing (no hold or flick since), and within
     * [FIELD_MOVE_WITHIN_MILLIS]; once.
     */
    private fun moveField(entry: Entry) {
        val tapAt = entry.fieldMovingFor
        val viewer = entry.viewer
        if (tapAt == Long.MIN_VALUE || viewer == null || !mayHoldInput(entry, viewer)) return
        // Once its page has drawn at the viewer's size: until then it shows ready only on the way, and a keyboard over it would go again
        if (entry.revealedIn !== viewer) return
        entry.fieldMovingFor = Long.MIN_VALUE
        if (entry.lastTouchUpAt != tapAt || nowMillis() - tapAt !in 0..FIELD_MOVE_WITHIN_MILLIS) {
            Timber.d("A post opened full screen for its field doesn't take the input: the tap was cancelled, or it opened long after")
            return
        }
        Timber.d("A post opened full screen for its field takes the input there: a tap on the field opens the keyboard")
        viewer.takeInput()
    }

    private fun isJustTapped(entry: Entry): Boolean {
        val upAt = entry.lastTouchUpAt
        return upAt != Long.MIN_VALUE && nowMillis() - upAt in 0..KEYBOARD_AFTER_UP_MILLIS
    }

    private fun onInput(input: SpiralPostsRelay.Input) {
        val entry = owner.getOrNull(input.slot)?.takeIf { it.isRunning }
        when (input) {
            is SpiralPostsRelay.Input.Claim -> entry?.presentedIn?.claim(input.downTime)
            // Only main lets the keyboard open, and Back with it (placeForKeyboard); the page's word counts when it holds no field any more
            is SpiralPostsRelay.Input.Keyboard -> if (!input.isEditing && entry != null && keyboardOwner === entry) keyboardOwner = null
            is SpiralPostsRelay.Input.Field -> if (entry != null) placeForKeyboard(entry, input.field)
            is SpiralPostsRelay.Input.Activated -> if (entry != null) activated(entry, input.isField)
            is SpiralPostsRelay.Input.Sight -> if (entry != null) bringIntoSight(entry, input.place)
        }
    }

    /**
     * [entry]'s page took a tap into [field] and waits for the keyboard: its row is placed so the field stays in sight as the keyboard
     * opens, then the keyboard may open ([SpiralPostSlots.keyboard]). As for the keyboard itself, only a page the reader just tapped, shown
     * and ready, and only once per tap; the field is the page's word, so only its part inside the row counts. A page moves the list only
     * as a field of its own the reader tapped would.
     */
    private fun placeForKeyboard(entry: Entry, field: SpiralPostField) {
        val row = entry.presentedIn
        val tapAt = entry.lastTouchUpAt
        val refusal = when {
            row == null || !mayHoldInput(entry, row) -> "its post isn't shown ready, in sight"
            !isJustTapped(entry) -> "no tap of its reached it in the last second"
            entry.placedForTapAt == tapAt -> "its row was placed for this tap already"
            else -> null
        }
        if (refusal != null || row == null) {
            Timber.d("A post's field gets no keyboard: $refusal")
            return
        }
        entry.placedForTapAt = tapAt
        val slot = entry.slot
        // Back is the page's from here, however long the placing took; its word that it holds no field gives Back back
        val letOpen = {
            // A hold or a flick since the tap (its cancel voided it) keeps the keyboard shut: the actions' sheet would sit over it
            if (owner.getOrNull(slot) === entry && entry.lastTouchUpAt == tapAt && mayHoldInput(entry, row)) {
                keyboardOwner = entry
                keyboardPlace = row
                slots.keyboard(slot)
            } else {
                Timber.d("A post's row was placed, but its keyboard stays shut: the post moved or stopped, or the tap was cancelled")
            }
        }
        val inside = row.window?.let { field.within(it.width, it.height) }
        when {
            inside == null -> letOpen()
            row !== entry.viewer && !row.fitsAboveKeyboard(inside) -> openForField(entry, tapAt)
            else -> row.placeFor(inside, letOpen)
        }
    }

    /** The reader asked for this post (W9 § 8.7, «Tap to open»): the least seen app gives way whatever the margin, no settle. */
    fun tapToOpen(eventId: EventId) {
        val entry = entries[eventId] ?: return
        if (entry.slot != NO_SLOT || entry.seen <= 0) return
        entry.isTapToOpen = true
        arm(entry, isImmediate = true)
    }

    /**
     * The reader's Retry on a failed post (iOS `retry(eventID:)`): its back-off and refusal are cleared and it is armed at once, through the
     * start every other path uses. It is the reader's ask, as a tap on «Tap to open» is (W9 § 8.7): with every slot held, the least seen
     * app gives way. A post running or on its way is left alone. While `:posts` itself failed for a moment, `:posts` is bound again now;
     * the post follows once it is live.
     */
    fun retry(eventId: EventId) {
        val entry = entries[eventId] ?: return
        // The person asked: its actions are read now too, whatever becomes of the start, session or none (W9 § 6.9)
        personAsked(eventId)
        val isOnItsWay = entry.slot != NO_SLOT || entry.arming != null
        if (isClosed || isOnItsWay) return
        // A post that wedged its host twice stays its card until the app comes back (`wedged`): a Retry would only wedge it again
        if (entry.isWedged) return
        // A draft's preview restarts itself: the reader's Retry is offered, and taken, only once its starts ran out (iOS `DraftPreview.retry`)
        if (entry.post.preview != null && !entry.isGivenUp) return
        if (slots.state.value.isFailingForNow) {
            // A draft's preview may start once more: it starts once `:posts` is live again ([armInSight]), not left given up. Its face
            // keeps «couldn't start» until it is armed ([arm]); a second tap meanwhile finds it no longer given up and does nothing
            if (entry.post.preview != null) entry.clearBackOff()
            return slots.retry()
        }
        // A refusal the store remembers is asked again, once: the reader's Retry is what may change it
        if (entry.isRefused && entry.post.preview == null) artifacts.forgetFinal(entry.post.sha256)
        entry.clearBackOff()
        if (entry.seen > 0) entry.isTapToOpen = true
        arm(entry, isImmediate = true)
    }

    // The timeline's life

    /** One of our sheets is over the room, or another screen is (W9 § 4.5.7). */
    fun setCovered(covered: Boolean) = changeAway { isCovered = covered }

    /**
     * The app came to the foreground or left it (W9 § 4.5.7): coming back clears failures, wedges and deaths, and marks every session
     * stale; the posts on screen read again at once, the others when their row comes back.
     */
    fun setForeground(foreground: Boolean) {
        val isReturning = foreground && !isForeground
        changeAway(onReturn = { if (isReturning) forgive() }) { isForeground = foreground }
    }

    /** A memory warning (W9 § 4.5.8): every app not in sight stops, its picture and session go, the pool is drained; no spares for 60 s. */
    fun onMemoryWarning() {
        noSparesUntil = nowMillis() + NO_SPARES_AFTER_WARNING_MILLIS
        entries.values.filter { it.slot != NO_SLOT && it.seen <= 0 }.forEach { entry ->
            stop(entry, park = false)
            entry.state.update { it.copy(picture = null) }
            keeper.stop(entry)
        }
        closeParked()
    }

    /** The post open full screen; none while no viewer is open. The registry closes it itself when the app goes. */
    val expanded: StateFlow<EventId?> = sight.expanded.asStateFlow()

    /**
     * A running app asked for the whole screen (`ui.expand`, already backed by a touch), or a field the reader tapped can't stay in sight
     * above the keyboard in its row: the timeline decides whether to [expand].
     */
    val expandAsks: Flow<EventId> = asks.receiveAsFlow()

    /** What [eventId]'s row (or viewer) shows. */
    fun liveState(eventId: EventId): StateFlow<SpiralPostLiveState> = entries[eventId]?.state?.asStateFlow() ?: notKnown

    /**
     * Opens [eventId] full screen (W9 § 4.4, § 4.8): only an app that shows in its row, one at a time. It is in full sight from now on and
     * every other post out of it: they pause, none starts, none takes its slot. Its surface moves once the viewer reports its place.
     */
    fun expand(eventId: EventId): Boolean {
        // Refused, an ask for its field is spent: a viewer opened later is the reader's own, and takes no input for an old tap
        val entry = entries[eventId]?.takeIf { it.isRunning && it.state.value.phase == Phase.Ready }
            ?: return false.also { entries[eventId]?.fieldMovingFor = Long.MIN_VALUE }
        if (isAway || sight.entry != null) {
            entry.fieldMovingFor = Long.MIN_VALUE
            return false
        }
        // Open full screen is the person asking for the post: its actions are read now (W9 § 6.9)
        entry.session?.personAsked()
        sight.open(entry)
        slots.setViewport(entry.slot, isExpanded = true, textScale = config.textScale())
        entries.values.forEach(::show)
        return true
    }

    /**
     * Opens [eventId] full screen again in a screen made anew (a recreation, the process started again): its viewer was open as the old
     * screen went. Not the person's ask now: nothing of theirs is read or recorded, and its app, started again in the viewer, has no touch
     * of theirs, so it takes no keyboard and no input by itself. While the timeline is away, it starts once the timeline is back. The
     * viewer shows [picture], kept from the old screen, until the app draws. One that may not run, or never gets a slot, closes again.
     */
    fun reopen(eventId: EventId, picture: Any?): Boolean {
        val entry = entries[eventId] ?: return false
        if (isClosed || sight.entry != null || !isPlayable(entry)) return false
        sight.open(entry)
        if (picture != null) entry.state.update { it.copy(viewerPicture = picture) }
        if (entry.slot != NO_SLOT) {
            slots.setViewport(entry.slot, isExpanded = true, textScale = config.textScale())
        } else {
            entry.remountsInSight = true
        }
        entries.values.forEach(::show)
        // A screen made anew binds `:posts` again: until it is live the viewer waits, and its going live starts the app ([armInSight])
        if (entry.slot == NO_SLOT && !isAway && slots.state.value == SpiralPostsRelay.State.Live) arm(entry, isImmediate = true)
        return true
    }

    /** What [eventId]'s viewer shows until its app draws: its own last picture, else its row's. */
    fun viewerStandIn(eventId: EventId): Any? = entries[eventId]?.state?.value?.let { it.viewerPicture ?: it.picture }

    /** Where the open post's [viewer] is, after every layout of it: the app moves there, at its size. */
    fun viewerMoved(eventId: EventId, viewer: SpiralPostRow) {
        val entry = entries[eventId]?.takeIf { it === sight.entry } ?: return
        entry.viewer = viewer
        // Between a restyle's two apps there is no slot to place: the next mount goes into this viewer
        if (entry.slot != NO_SLOT) placed(entry)
    }

    /**
     * [eventId] may no longer run here: it came in the clear and its room is encrypted now (rings-and-clear-posts-1.0.5 § B3). It leaves the
     * viewer, its app stops with its slot not kept, and it doesn't start again until [allow]; its row shows its card by itself.
     */
    fun refuse(eventId: EventId) {
        val entry = entries[eventId] ?: return
        entry.isNotOpened = true
        if (sight.entry === entry) collapse()
        stop(entry, park = false)
        wakeOthers()
    }

    /**
     * [eventId] no longer came in the clear: its row now holds a version its sender encrypted, which Rust answers «opens» (§ B2). A post
     * [refuse]d before may run again, as on the iPhone, whose rows mount it again on that answer. Nothing else it was refused for is forgiven.
     */
    fun allow(eventId: EventId) {
        val entry = entries[eventId] ?: return
        if (!entry.isNotOpened) return
        entry.isNotOpened = false
        wakeOthers()
    }

    /** The reader closed the viewer: the same app goes back to its row, told so, and the others come back. */
    fun collapse() {
        val entry = sight.close() ?: return
        entry.dropViewer()
        if (entry.slot != NO_SLOT) {
            slots.setViewport(entry.slot, isExpanded = false, textScale = config.textScale())
            placed(entry)
        }
    }

    private fun wakeOthers() {
        entries.values.forEach(::show)
        armInSight()
    }

    /** Leaving the timeline (W9 § 4.5.11): everything stops and every slot closes; nothing of it runs on. */
    fun close() {
        if (isClosed) return
        isClosed = true
        keyboardOwner = null
        entries.values.forEach { stop(it, park = false) }
        closeParked()
        val started = entries.values.mapNotNull { it.session }
        entries.clear()
        // Sessions give their readers back after the registry's own work is cancelled
        started.forEach(keeper::stopLater)
        if (isConnected) slots.disconnect()
        isConnected = false
        scope.cancel()
    }

    // Inside

    /** At the first post: `:posts` is bound and the watchdog starts, so a timeline with no posts costs nothing. */
    private fun connect() {
        if (isConnected) return
        isConnected = true
        slots.connect()
        startWatching()
    }

    /** The watchdog beats only while there is something to watch: posts bound, the timeline in sight (I3d review, 2026-12-05). */
    private fun startWatching() {
        if (isConnected && !isAway && !isClosed) watchdog.start()
    }

    private val isAway get() = isCovered || !isForeground

    private fun changeAway(onReturn: () -> Unit = {}, change: () -> Unit) {
        if (isClosed) return
        val wasAway = isAway
        change()
        when {
            !wasAway && isAway -> goAway()
            wasAway && !isAway -> {
                awayJob?.cancel()
                awayJob = null
                onReturn()
                startWatching()
                armInSight()
            }
            else -> onReturn()
        }
    }

    /**
     * Pictures of what the reader sees, then every app stops and the pool is drained. An open viewer stays open, as iOS's sheet does: its
     * page's picture stands in there, and its app is mounted in it again when the timeline is back.
     */
    private fun goAway() {
        keyboardOwner?.let(::keepKeyboard)
        watchdog.stop()
        entries.values.forEach(Entry::cancelArming)
        awayJob = scope.launch {
            entries.values.filter { it.isRunning && it.mayPicture }.toList().forEach { takePicture(it) }
            sight.entry?.takeIf { it.isRunning }?.let { takeViewerPicture(it) }
            if (!isAway) return@launch
            val open = sight.entry
            entries.values.forEach { stop(it, park = false, keepsSight = it === open) }
            open?.remountsInSight = true
            closeParked()
        }
    }

    private fun forgive() {
        entries.values.filter { it.isRefused && it.post.preview == null }.forEach { artifacts.forgetFinal(it.post.sha256) }
        entries.values.forEach(Entry::forgive)
        noteNotLive()
    }

    private fun mayRun(entry: Entry): Boolean = !isClosed && !isAway && isPlayable(entry)

    /** Nothing of its own holds [entry] back: it would run in a timeline in sight. */
    private fun isPlayable(entry: Entry): Boolean = SpiralPostPlay.card(phone.value, isRuntimeSupported(entry)) == null &&
        !entry.isWedged && !entry.isGivenUp && !entry.isRefused && !entry.isNotOpened && !entry.state.value.needsNewerApp &&
        nowMillis() >= entry.notBefore

    /**
     * The SDK's answer for [entry]'s runtime, kept on the entry while its runtime is the same: asked on every scroll beat otherwise. A
     * failure of the SDK itself is no answer to keep, and never lets the post run.
     */
    private fun isRuntimeSupported(entry: Entry): Boolean {
        val runtime = entry.post.runtime
        entry.runtimeSupported?.takeIf { it.first == runtime }?.let { return it.second }
        return runCatchingExceptions { rules.isRuntimeSupported(runtime) }
            .onSuccess { entry.runtimeSupported = runtime to it }
            .getOrElse {
                Timber.w("The SDK failed to say whether a post's runtime plays: ${it.javaClass.simpleName}")
                false
            }
    }

    private val isStill get() = nowMillis() - lastMoveAt >= STILL_AFTER_MILLIS

    private suspend fun awaitStill() {
        while (!isStill) delay(lastMoveAt + STILL_AFTER_MILLIS - nowMillis())
    }

    /** Arms a post: settled 250 ms on a still list, it is mounted if it is still wanted (W9 § 4.5.3). */
    private fun arm(entry: Entry, isImmediate: Boolean = false) {
        if (!mayRun(entry) || entry.slot != NO_SLOT) return endRemountInSight(entry)
        // A draft's preview a Retry let go of says «couldn't start» until now, when its start is on its way
        if (entry.post.preview != null) entry.state.update { it.copy(failure = null) }
        entry.arming?.cancel()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (!isImmediate) {
                    delay(SETTLE_MILLIS)
                    awaitStill()
                }
                mountIfStillWanted(entry)
            } finally {
                val isOwn = entry.arming === coroutineContext.job
                if (isOwn) entry.arming = null
                // A start that ended without a slot, cancelled or turned back at a check, leaves the card, never the spinner
                if (isOwn || entry.arming == null) {
                    entry.leaveLoading()
                    endRemountInSight(entry)
                }
            }
        }
        entry.arming = job
        job.start()
    }

    /**
     * A restyle's (or a return's, or a reopen's) new app that didn't get a slot (not allowed to run, refused, failed, no room): the viewer it
     * was to go into closes, the card shows in the row, rather than a viewer loading for good. One that got its slot and failed after closes
     * it through `stop`.
     */
    private fun endRemountInSight(entry: Entry) {
        // Away, nothing starts: the viewer waits for the timeline's return, when its app is armed again. Nor while `:posts` is still being
        // bound: the viewer waits for it to be live; one that can't be had closes it ([noteNotLive])
        if (!entry.remountsInSight || waitsForTimeline) return
        entry.remountsInSight = false
        if (entry.slot != NO_SLOT) return
        closeSightOf(entry)
    }

    // An app to remount in the viewer waits, rather than give up, while the timeline is away or `:posts` is still being bound
    private val waitsForTimeline get() = !isClosed && (isAway || slots.state.value.isBinding)

    /** [entry]'s viewer, kept open for a remount that won't come: it closes, and the row shows the card. */
    private fun closeSightOf(entry: Entry) {
        entry.remountsInSight = false
        if (sight.entry !== entry) return
        sight.close()
        entry.dropViewer()
    }

    private fun armInSight() {
        entries.values.filter { it.seen > 0 && it.arming == null && it.slot == NO_SLOT }.forEach { arm(it) }
    }

    /** The post seen most that has no app gets the next try; whether there is room is `makeRoom`'s question. */
    private fun armMostSeenWaiting() {
        entries.values
            .filter { it.slot == NO_SLOT && it.arming == null && it.seen > 0 && mayRun(it) }
            .maxByOrNull { it.seen }
            ?.let { arm(it) }
    }

    private suspend fun mountIfStillWanted(entry: Entry) {
        // Its place: the open viewer, mounted again there after a restyle, also once its row went
        if (!isWanted(entry) || entry.place == null) return
        if (slots.state.value != SpiralPostsRelay.State.Live) return
        // No room and nobody would give way: the card stays as it is, without a moment of «loading» on every beat of the watchdog. It
        // says «Tap to open» when the reader's tap would make room (W9 § 8.7); not when another timeline holds the phone's slots
        if (liveSlots >= maxLive && victimFor(entry) == null) return entry.waitsForTap(tapMakesRoom(entries.values, entry))
        entry.waitsForTap(false)
        if (liveSlots < maxLive && pool.parkedSlots == 0 && !slots.canOpen()) return
        // A failure stays on the card through the tries, until one works (iOS lane AY): the card keeps its layout under the finger
        entry.phase(Phase.Loading)
        // A session that couldn't start (its state unreadable) is a failure a moment may cure, not a start to try on every beat
        val session = keeper.of(entry) { entries[entry.post.eventId] === entry && !isClosed } ?: return fail(entry, SpiralPostFailure.Temporary)
        val artifact = when (val code = entry.post.code) {
            // A draft's code was opened on the phone under its claim already: nothing to fetch (I6 § 2.5.5)
            is SpiralPostCode.Preview -> code.artifact
            is SpiralPostCode.Remote -> when (val outcome = artifacts.artifact(entry.post.sha256, code.source)) {
                is SpiralArtifactOutcome.Fetched -> outcome.artifact
                SpiralArtifactOutcome.Unavailable -> {
                    Timber.i("A post's artifact couldn't be had")
                    return fail(entry, SpiralPostFailure.FailedToStart)
                }
                // The same bytes give the same answer: final, as the mount verdict's refusal, so a back-off doesn't download them again
                SpiralArtifactOutcome.Refused, is SpiralArtifactOutcome.TooLarge -> {
                    Timber.i("A post's artifact may not run: ${outcome::class.simpleName}")
                    return entry.refused()
                }
                // Final as a refusal, and the card says the file is gone, with no Retry (D10; iOS `.fileGone`)
                SpiralArtifactOutcome.NotFound -> {
                    Timber.i("A post's artifact is gone from the server")
                    return entry.refused(SpiralPostFailure.FileGone)
                }
            }
        }
        // The SDK's one rule for both runtimes, the manifest and the grant; the runtime the app is told is its answer's
        val verdict = runCatchingExceptions { rules.mountVerdict(entry.post.runtime, artifact.manifest) }.getOrElse {
            Timber.w("The SDK failed to give a post's mount verdict: ${it.javaClass.simpleName}")
            return fail(entry, SpiralPostFailure.FailedToStart)
        }
        val mount = when (verdict) {
            is SpiralMountVerdict.Mount -> verdict
            SpiralMountVerdict.NeedsNewerApp -> return entry.needsNewerApp()
            is SpiralMountVerdict.Refused -> {
                Timber.i("A post's artifact may not run: ${verdict.reason}")
                return entry.refused()
            }
        }
        awaitStill()
        val window = entry.place?.window
        if (!isWanted(entry) || window == null) return entry.toCard()
        if (!makeRoom(entry)) return entry.toCard()
        if (entry.slot != NO_SLOT || entry.place?.window == null) return
        val slot = acquire() ?: return entry.toCard()
        lostBy[slot] = null
        pool.claim(slot)
        owner[slot] = entry
        entry.slot = slot
        entry.remountsInSight = false
        entry.isRunning = false
        // The row is given the app's surface before the app starts: a window nobody shows paints nothing
        val shown = present(entry) ?: run {
            // Every slot of the phone's budget is another timeline's: this one waits as if there were no room
            stop(entry, park = false)
            return
        }
        val isShown = withTimeoutOrNull(SURFACE_DEADLINE_MILLIS) { shown.await() } != null
        if (entry.slot != slot) return
        if (!isShown) {
            stop(entry, park = true)
            return interrupted(entry)
        }
        setVisible(slot, true)
        mount(entry, slot, session, artifact, mount)
    }

    private suspend fun mount(entry: Entry, slot: Int, session: SpiralAppPostSession, artifact: SpiralAppArtifact, mount: SpiralMountVerdict.Mount) {
        val binding = SpiralPostsRelay.Binding(
            session = session,
            instance = entry.instanceAt(slot, mount.granted, SpiralPostActivation(nowMillis, newTouches()), scope, asks) { !isAway },
            artifact = artifact,
            runtime = mount.runtime,
            // A preview's instance is honestly not an event: nothing the app keeps under it outlives the preview (I6 § 2.9)
            instanceId = if (entry.post.preview != null) SpiralPostPreviewSession.PREVIEW_INSTANCE else entry.post.eventId.value,
            viewerId = config.viewerId,
            language = config.language(),
            textScale = config.textScale(),
            title = entry.post.title,
        )
        // The window the app paints in: one opened again meanwhile (another row, a new theme) is a window its first paint never reached
        val presentation = entry.presentations
        val outcome = slots.mount(slot, binding)
        // Evicted, stopped or gone meanwhile: whoever took the slot dealt with it
        if (entry.slot != slot) return
        when (outcome) {
            SpiralMountOutcome.Painted -> {
                Timber.i("A post started: $liveSlots live, $openSlots open of $maxLive")
                // Mounted again in an open viewer (a restyle): the app is told it is full screen, as `expand` told the one before
                if (sight.entry === entry) slots.setViewport(slot, isExpanded = true, textScale = config.textScale())
                entry.started(paintedIn = entry.presentedIn.takeIf { entry.presentations == presentation })
                show(entry)
                pictureSoon(entry)
            }
            SpiralMountOutcome.NeedsNewerApp -> {
                stop(entry, park = true)
                entry.needsNewerApp()
            }
            SpiralMountOutcome.Failed, SpiralMountOutcome.TimedOut -> {
                stop(entry, park = true)
                fail(entry, SpiralPostFailure.FailedToStart)
            }
            SpiralMountOutcome.Refused -> {
                stop(entry, park = true)
                entry.refused()
            }
            SpiralMountOutcome.Abandoned, SpiralMountOutcome.Lost, SpiralMountOutcome.NotReady -> {
                lostBy[slot] = entry
                stop(entry, park = true)
                interrupted(entry)
            }
        }
    }

    /** Still without an app, allowed to run, and in sight. */
    private fun isWanted(entry: Entry) = entry.slot == NO_SLOT && mayRun(entry) && entry.seen > 0

    /** While every slot runs a post, the least seen gives way, if the newcomer is worth it (W9 § 4.5.4). */
    private suspend fun makeRoom(entry: Entry): Boolean {
        while (liveSlots >= maxLive) {
            val victim = victimFor(entry) ?: return false
            // Picture, out of its row, card, stop
            if (victim.isRunning && victim.mayPicture) takePicture(victim)
            if (entry.slot != NO_SLOT || entry.seen <= 0) return false
            stop(victim, park = true)
        }
        return true
    }

    /** Who would give way to [entry] now; a post the reader tapped to open keeps its slot while it is seen. */
    private fun victimFor(entry: Entry): Entry? = victimAmong(entries.values, entry)

    private fun acquire(): Int? = pool.acquire()

    /** Puts the entry's slot in its place: the slot is (re)opened in the place's window and the fresh surface goes there. */
    private fun present(entry: Entry): CompletableDeferred<Unit>? {
        val slot = entry.slot
        val row = entry.place ?: return null
        val window = row.window ?: return null
        if (!slots.open(slot, window)) return null
        // A kept app's new place shows it only once it has drawn there (W9 § 4.5.1)
        entry.endReveal()
        entry.revealedIn = null
        entry.presentations++
        awaitingRow[slot] = row
        shownSent.remove(slot)
        val shown = CompletableDeferred<Unit>()
        presented[slot]?.cancel()
        presented[slot] = shown
        pool.window[slot] = window
        return shown
    }

    private fun onSurface(slot: Int, surface: Any?) {
        if (surface == null || surface === handedOut[slot]) return
        handedOut[slot] = surface
        val row = awaitingRow[slot]
        val entry = owner[slot]?.takeIf { row != null && it.place === row }
        if (row == null || entry == null) {
            // No row will ever take it (a surface is handed out once): let go of it now
            slots.discard(surface)
            return
        }
        awaitingRow[slot] = null
        // Moved between its row and its viewer: the place it leaves lets go, so it can never take the layer back
        entry.presentedIn?.takeIf { it !== row }?.clear()
        row.present(surface)
        entry.presentedIn = row
        presented[slot]?.complete(Unit)
        if (entry.isRunning) show(entry)
    }

    /** The app shows in its row while the row is in sight; otherwise its page stops and the row shows its picture (W9 § 4.5.6). */
    private fun show(entry: Entry) {
        val slot = entry.slot
        if (slot == NO_SLOT) return
        restyle(entry)
        val row = entry.place
        if (row != null && entry.presentedIn === row && entry.seen > 0) {
            tellShown(slot, if (row === entry.viewer) null else entry.rowShown)
            setVisible(slot, true)
            if (entry.isRunning) {
                if (entry.revealedIn === row) {
                    entry.phase(Phase.Ready)
                } else {
                    // Back in a row it hasn't drawn in yet: its picture or card until it has (W9 § 4.5.1, § 8.9)
                    entry.phase(Phase.Away)
                    reveal(entry, row)
                }
            }
        } else if (row == null || entry.seen <= 0 && isStill) {
            setVisible(slot, false)
            // A paused page draws nothing: whatever its reveal would answer says nothing of the app, so it is asked again once seen
            entry.endReveal()
            if (entry.isRunning) entry.phase(Phase.Away)
        }
    }

    /** Tells [slot]'s app which of its pixel rows its place shows, when that changed: a screen reader in it keeps to them (plan :578 (3)). */
    private fun tellShown(slot: Int, shown: IntRange?) {
        if (shownSent.containsKey(slot) && shownSent[slot] == shown) return
        shownSent[slot] = shown
        slots.setShown(slot, shown)
    }

    /**
     * A kept app's return (W9 § 4.5.1, § 8.9; iOS `returnToRow`): the cover lifts once its page has laid out at the row's size and drawn.
     * An app silent past the deadline shows a still picture for ever while looking alive: it is replaced, and counts as a wedge.
     */
    private fun reveal(entry: Entry, row: SpiralPostRow) {
        if (entry.revealing != null) return
        val slot = entry.slot
        val window = row.window ?: return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val outcome = slots.reveal(slot, window.width, window.height)
                if (entry.slot != slot || entry.presentedIn !== row || !entry.isRunning) return@launch
                when (outcome) {
                    SpiralRevealOutcome.Drawn -> {
                        Timber.d("A kept post drew in its row again")
                        entry.revealedIn = row
                        show(entry)
                        pictureSoon(entry)
                    }
                    // Silent with its page running: a page paused meanwhile had its reveal ended (`show`), and is asked again when
                    // seen; a row out of sight but not yet paused is asked again when it is seen too
                    SpiralRevealOutcome.Silent -> if (entry.seen > 0) silent(entry)
                    SpiralRevealOutcome.NotMounted -> {
                        // Its `gone` is on the way (the renderer died, say), or was lost: the death decides, as for a lost mount. Open in
                        // the viewer, the viewer waits for it too: a theme switch drops the page as the slot opens in the new theme, before
                        // `Restyled` is told, and the post is mounted there again; any other death closes the viewer
                        lostBy[slot] = entry
                        val isInSight = sight.entry === entry
                        stop(entry, park = true, keepsSight = isInSight)
                        if (isInSight) entry.remountsInSight = true
                        interrupted(entry)
                    }
                }
            } finally {
                if (entry.revealing === coroutineContext.job) entry.revealing = null
            }
        }
        entry.revealing = job
        job.start()
    }

    private fun silent(entry: Entry) {
        Timber.w("A post didn't draw on coming back to its row: it is replaced")
        stop(entry, park = false)
        entry.wedged()
        if (!entry.isWedged && entry.seen > 0) arm(entry)
    }

    /**
     * The row went dark or light (`uiMode` is in the activity's configChanges, so nothing is recreated): the slot is opened again in the
     * row's theme, `:posts` makes its WebView anew and says `Restyled`, and the post is mounted again at once (W9 § 8.9). A new ground
     * alone opens it again too: `:posts` repaints the page's ground and keeps the WebView.
     */
    private fun restyle(entry: Entry) {
        val slot = entry.slot
        val window = entry.place?.window ?: return
        val last = pool.window[slot] ?: return
        if ((window.isDark != last.isDark || window.ground != last.ground) && awaitingRow[slot] == null) present(entry)
    }

    private fun setVisible(slot: Int, visible: Boolean) = pool.setVisible(slot, visible)

    /** Takes the entry's app out: unmounted, out of its row, its slot parked (warm) or closed. */
    private fun stop(entry: Entry, park: Boolean, keepsSight: Boolean = false) {
        val slot = entry.slot
        if (slot == NO_SLOT) return
        letKeyboardGo(entry)
        entry.leaveSlot(keepsSight)
        owner[slot] = null
        awaitingRow[slot] = null
        presented[slot]?.cancel()
        presented[slot] = null
        slots.unmount(slot)
        release(slot, park)
        entry.phase(Phase.Waiting)
    }

    private fun release(slot: Int, park: Boolean) = pool.release(slot, mayPark = park && !isAway && nowMillis() >= noSparesUntil)

    private fun closeParked() = pool.closeParked()

    /**
     * A start a moment may cure (a download, a read): the card says why ([failure]) and the wait doubles, so the watchdog never retries each
     * beat; Retry skips the wait.
     */
    private fun fail(entry: Entry, failure: SpiralPostFailure) = entry.failed(failure, nowMillis())

    /**
     * While `:posts` failed for a reason a moment may cure, every post without an app says «try again» (W9 § 4.10), until a start works;
     * the connection binds again meanwhile (I3d).
     */
    private fun noteNotLive() {
        if (slots.state.value.isFailingForNow) markFailedForNow(entries.values)
        // A viewer waiting for `:posts` to be bound, which it won't be now: it closes, and the row shows the card
        if (slots.state.value is SpiralPostsRelay.State.NotLive) sight.entry?.takeIf { it.arming == null }?.let(::endRemountInSight)
    }

    /**
     * A start interrupted by contention or a lost answer: again, twice at most, while it is seen. Past that it counts as a failure, so
     * the watchdog's beat doesn't turn a `:posts` that keeps losing answers into a start every half second.
     */
    private fun interrupted(entry: Entry) {
        entry.toCard()
        if (entry.interruptions >= MAX_INTERRUPTIONS) return fail(entry, SpiralPostFailure.Temporary)
        if (entry.seen > 0) {
            entry.interruptions++
            arm(entry)
        }
    }

    private fun onGone(slot: Int, reason: SpiralGoneReason) {
        if (slot !in 0 until maxLive || isClosed) return
        val lost = lostBy[slot]?.takeIf { it.slot == NO_SLOT }
        lostBy[slot] = null
        if (reason == SpiralGoneReason.ProcessDied) {
            // Every window went with `:posts`: the slot is free, its app is the card until `:posts` is live again
            val entry = owner[slot]
            letKeyboardGo(entry)
            pool.forget(slot)
            owner[slot] = null
            awaitingRow[slot] = null
            handedOut[slot] = null
            presented[slot]?.cancel()
            entry?.leaveSlot()
            entry?.phase(Phase.Waiting)
            // A page found gone in the viewer waited for this: `:posts` went, nothing is mounted again there
            lost?.let(::closeSightOf)
            return
        }
        val entry = owner[slot]
        letKeyboardGo(entry)
        if (entry != null) {
            // `:posts` already gave the slot a fresh WebView: the app is gone, the slot is warm. A restyle is the theme changing under
            // the reader (dark mode at dusk): an open viewer stays open, and the app is mounted again in it at once (iOS keeps it open)
            entry.leaveSlot(keepsSight = reason == SpiralGoneReason.Restyled)
            entry.remountsInSight = reason == SpiralGoneReason.Restyled && sight.entry === entry
            owner[slot] = null
            awaitingRow[slot] = null
            presented[slot]?.cancel()
            release(slot, park = true)
            entry.phase(Phase.Waiting)
        }
        // A mount lost to this death was already given back and armed as an interruption: the death decides instead. Only a restyle
        // mounts it again in a viewer that waited for it
        if (entry == null && lost != null && reason != SpiralGoneReason.Restyled) closeSightOf(lost)
        (entry ?: lost)?.let { died(it, reason) }
    }

    private fun died(entry: Entry, reason: SpiralGoneReason) {
        entry.cancelArming()
        when (reason) {
            SpiralGoneReason.Crashed, SpiralGoneReason.Killed -> if (entry.diedBeforeStart) {
                fail(entry, SpiralPostFailure.Temporary)
            } else {
                entry.diedBeforeStart = true
                arm(entry, isImmediate = true)
            }
            SpiralGoneReason.Hung, SpiralGoneReason.Wedged -> {
                entry.wedged()
                if (!entry.isWedged) arm(entry)
            }
            SpiralGoneReason.Restyled -> arm(entry, isImmediate = true)
            SpiralGoneReason.ProcessDied -> Unit
        }
    }

    /** Every half second, also while the list moves: apps no one sees pause, a waiting post in sight is armed, pictures at rest. */
    private fun watch() {
        if (isClosed || isAway) return
        entries.values.filter { it.slot != NO_SLOT }.forEach { show(it) }
        val still = isStill
        if (still && !wasStill) {
            entries.values.filter { it.isRunning && it.state.value.phase == Phase.Ready && it.mayPicture }
                .forEach { entry -> scope.launch { takePicture(entry) } }
        }
        wasStill = still
        val isLive = slots.state.value == SpiralPostsRelay.State.Live
        noteTaps(entries.values, isFull = isLive && liveSlots >= maxLive, ::mayRun)
        if (isLive) armMostSeenWaiting()
    }

    private fun pictureSoon(entry: Entry) {
        scope.launch {
            delay(PICTURE_AFTER_REVEAL_MILLIS)
            if (entry.isRunning && entry.state.value.phase == Phase.Ready && entry.mayPicture) takePicture(entry)
        }
    }

    private suspend fun takePicture(entry: Entry) {
        val slot = entry.slot
        val width = entry.row?.window?.width ?: pool.window.getOrNull(slot)?.width ?: return
        if (slot == NO_SLOT || !entry.isRunning) return
        val picture = capture(slot, width) ?: return
        // Taken of an app that stopped meanwhile, or of another post's: not this post's picture
        if (entry.slot != slot && owner[slot] != null) return
        entry.state.update { it.copy(picture = picture) }
        limitPictures()
    }

    /** The open post's page as its viewer shows it: the viewer's own stand-in, never its row's picture. */
    private suspend fun takeViewerPicture(entry: Entry) {
        val slot = entry.slot
        val viewer = entry.viewer ?: return
        val width = viewer.window?.width ?: return
        if (slot == NO_SLOT || entry.presentedIn !== viewer) return
        val picture = capture(slot, width) ?: return
        if (entry.slot != slot && owner[slot] != null || sight.entry !== entry) return
        entry.state.update { it.copy(viewerPicture = picture) }
    }

    private suspend fun capture(slot: Int, width: Int): Any? {
        val maxWidth = (width * SpiralPostPicture.scale(config.density)).toInt().coerceAtLeast(1)
        return withTimeoutOrNull(PICTURE_DEADLINE_MILLIS) { slots.picture(slot, maxWidth) }
    }

    /** Posts with no row keep at most [MAX_PICTURES_WITHOUT_ROW] pictures, the newest wanted. */
    private fun limitPictures() = limitPictures(entries.values, MAX_PICTURES_WITHOUT_ROW)

    /** At most [MAX_SESSIONS_IDLE] sessions with no app and no row are kept, and [MAX_ENTRIES] posts remembered. */
    private fun trim() = keeper.trim(entries)

    companion object {
        const val NO_SLOT = -1
        const val MAX_LIVE = 6

        /**
         * Each idle session holds a feed reader, and the room's feed keeps as many idle readers of its own (`MAX_IDLE_READERS`): half of
         * iOS's 16 in each keeps a timeline's posts with no row at iOS's 16 folds (I3d review, 2026-12-05).
         */
        const val MAX_SESSIONS_IDLE = 8
        const val MAX_ENTRIES = 64

        /** A draft's preview that failed to start is started again this many times in a row, then waits for Retry (I6 § 2.5, `DRV:91-95`). */
        const val PREVIEW_RETRIES = 2

        // W9 § 4.2
        const val SETTLE_MILLIS = 250L
        const val STILL_AFTER_MILLIS = 120L
        const val WATCH_EVERY_MILLIS = 500L

        /** A screen reader's activations of one timeline's posts a second: a person's double-taps are two or three. */
        const val MAX_ACTIVATIONS_PER_SECOND = 4

        /** Places a screen reader's swipes have a timeline's rows bring into sight a second, apart from its activations. */
        const val MAX_SIGHTS_PER_SECOND = 4

        /** A row brings a place a screen reader moved to into sight at most this often. */
        const val SIGHT_EVERY_MILLIS = 1_000L

        /** The second a screen reader's budgets ([MAX_ACTIVATIONS_PER_SECOND], [MAX_SIGHTS_PER_SECOND]) count over. */
        const val READER_BUDGET_WINDOW_MILLIS = 1_000L

        /**
         * How soon after the tap a post moved full screen for its field must have drawn there for its window to take the input: the move
         * takes a few hundred milliseconds (the page lays out at the viewer's size and draws), and a viewer opened later is the reader's
         * own, which takes the input only at a tap of theirs.
         */
        const val FIELD_MOVE_WITHIN_MILLIS = 3_000L
    }
}

/** At most [max] of a screen reader's asks a second ([SpiralPostRegistry.READER_BUDGET_WINDOW_MILLIS]); asked on the main thread. */
private class SpiralReaderBudget(private val max: Int, private val nowMillis: () -> Long) {
    private var since = Long.MIN_VALUE
    private var taken = 0

    fun take(): Boolean {
        val now = nowMillis()
        if (since == Long.MIN_VALUE || now - since !in 0 until SpiralPostRegistry.READER_BUDGET_WINDOW_MILLIS) {
            since = now
            taken = 0
        }
        if (taken >= max) return false
        taken++
        return true
    }
}

// The registry's own limits (W9 § 4.2), outside its class for detekt's size
private const val MAX_INTERRUPTIONS = 2
private const val MAX_PICTURES_WITHOUT_ROW = 8
private const val NO_SPARES_AFTER_WARNING_MILLIS = 60_000L
private const val PICTURE_DEADLINE_MILLIS = 500L
private const val PICTURE_AFTER_REVEAL_MILLIS = 500L

/** How long after a touch's end a page's word that it took the keyboard is believed: `:posts` asks 150 ms after the end. */
private const val KEYBOARD_AFTER_UP_MILLIS = 1_000L

/** How long a slot's surface may take to reach its row before the start counts as interrupted. */
private const val SURFACE_DEADLINE_MILLIS = 2_000L

/** One post the registry knows: its row (or viewer), its slot, what it shows and what held it back. */
private class Entry(var post: SpiralPostSource, nowMillis: Long, private val sight: SpiralPostSight, private val onShownChanged: (Entry) -> Unit) {
    val state = MutableStateFlow(SpiralPostLiveState.Initial)
    var row: SpiralPostRow? = null

    // Where its surface shows; a change, as one of its phase, is told ([onShownChanged]): a page no longer shown holds no keyboard
    var presentedIn: SpiralPostRow? = null
        set(value) {
            field = value
            onShownChanged(this)
        }

    // When a touch's end last reached its app: a page's word that it took the keyboard is believed only just after one
    var lastTouchUpAt = Long.MIN_VALUE

    // The touch's end its page last placed its row for (a field it took): once per tap
    var placedForTapAt = Long.MIN_VALUE

    // The touch's end whose field its row couldn't keep above the keyboard: it opens full screen for it, and the field asks there again
    var fieldMovingFor = Long.MIN_VALUE

    // When its row last brought a place a screen reader moved to into sight
    var sightAt = Long.MIN_VALUE

    // How much of its row is in sight; [seen] is what counts, the viewer being open
    var rowSeen = 0.0

    // Which of its row's pixel rows show; `null`: all of them
    var rowShown: IntRange? = null
    val seen: Double get() = sight.of(this, rowSeen)

    // A picture shows in its row: none while a viewer is open, whose page isn't the row's, and only by what the row itself shows
    val mayPicture: Boolean get() = sight.entry == null && SpiralPostPicture.mayTake(rowSeen)

    // Its full-screen viewer, while it is open and laid out: the app's place then, outranking its row (W9 § 4.4)
    var viewer: SpiralPostRow? = null
    val place: SpiralPostRow? get() = viewer ?: row

    // Restyled while open full screen: its next app is mounted in the viewer, which closes if that app gets no slot
    var remountsInSight = false

    // Its running mount's touches, for the viewer's close
    var activation: SpiralPostActivation? = null
    var lastTop = Int.MIN_VALUE
    var wantedAt = nowMillis
    var session: SpiralAppPostSession? = null
    var slot = SpiralPostRegistry.NO_SLOT
    var isRunning = false
    var arming: Job? = null
    var isTapToOpen = false

    // The SDK's answer for a runtime: whether it plays here (SpiralPostRegistry.isRuntimeSupported)
    var runtimeSupported: Pair<String, Boolean>? = null

    // Its «try again» is `:posts`' blip, not its own failure
    var isFailedForNow = false
    var failures = 0
    var notBefore = 0L
    var interruptions = 0
    var diedBeforeStart = false
    var hasWedged = false
    var isWedged = false
    var isRefused = false

    // It came in the clear and its room is encrypted now (rings-and-clear-posts-1.0.5 § B3): it runs again only once its row holds a version
    // that didn't come in the clear ([SpiralPostRegistry.allow]), never by a Retry, a scroll or the foreground
    var isNotOpened = false

    // A draft's preview: how many of its starts failed in a row, back to 0 when one works, and whether they ran out: its card then says it
    // couldn't start, with Retry, and only that Retry starts it, once a tap (I6 § 2.5; iOS `DraftPreview.failuresInARow`, `offersRetry`)
    var previewFailures = 0
    var isGivenUp = false

    // The row the app last drew in: the cover lifts only there; and the check that it drew, while it runs
    var revealedIn: SpiralPostRow? = null

    // How many times its slot was opened in a place: a paint answers the window it was asked in, not one opened after
    var presentations = 0
    var revealing: Job? = null

    fun phase(phase: Phase) {
        state.update { it.copy(phase = phase) }
        onShownChanged(this)
    }

    /** Its app painted, in [paintedIn] (null: a window since replaced): running, nothing held against it any more. */
    fun started(paintedIn: SpiralPostRow?) {
        isRunning = true
        // The mount's answer waited for its first paint in this row: that is its reveal (W9 § 4.5.3); in a row opened since, it reveals anew
        revealedIn = paintedIn
        failures = 0
        notBefore = 0
        interruptions = 0
        diedBeforeStart = false
        previewFailures = 0
        isGivenUp = false
        // A draft's preview: a start that works gives its wedge back too, as its restarts, so a later one is its first (iOS). A post's
        // wedges stay counted until the next foreground ([forgive]): its host wedging twice in a session keeps it a card
        if (post.preview != null) hasWedged = false
        state.update { it.copy(failure = null) }
    }

    /** A start a moment may cure: the card says why, and the wait before the next doubles ([SpiralPostBackoff]). */
    fun failed(failure: SpiralPostFailure, nowMillis: Long) {
        failures++
        notBefore = nowMillis + SpiralPostBackoff.delayMillis(failures)
        failedOwnStart()
        // A draft's preview starts again twice, then waits for the reader's Retry (iOS `DraftPreview.retries`)
        if (post.preview != null && ++previewFailures > SpiralPostRegistry.PREVIEW_RETRIES) {
            Timber.i("A draft's preview failed to start $previewFailures times in a row: it waits for Retry")
            isGivenUp = true
        }
        state.update { it.copy(phase = Phase.Waiting, failure = shownFailure(failure), picture = null) }
        onShownChanged(this)
    }

    /**
     * What the card says of [failure]: a post's own, kept through the tries; a draft's preview says nothing of its own restarts and, once
     * they ran out, that it couldn't start, as iOS's draft row does (`screen_post_failed_to_start`).
     */
    private fun shownFailure(failure: SpiralPostFailure): SpiralPostFailure? = when {
        post.preview == null -> failure
        isGivenUp -> SpiralPostFailure.FailedToStart
        else -> null
    }

    fun leaveLoading() {
        if (slot == SpiralPostRegistry.NO_SLOT && state.value.phase == Phase.Loading) phase(Phase.Waiting)
    }

    fun toCard() {
        if (slot == SpiralPostRegistry.NO_SLOT) phase(Phase.Waiting)
    }

    /** Written for a runtime this build doesn't carry: «Update the app», and it never starts here. */
    fun needsNewerApp() {
        state.update { it.copy(phase = Phase.Waiting, needsNewerApp = true, picture = null) }
        onShownChanged(this)
    }

    /**
     * The app may not run as asked (the SDK's mount verdict refused it, or its file is gone): its card, saying [failure], until the app next
     * comes to the foreground.
     */
    fun refused(failure: SpiralPostFailure = SpiralPostFailure.FailedToStart) {
        isRefused = true
        failedOwnStart()
        // A draft's preview restarting would only be refused again: its starts run out at once, and Retry asks once more
        if (post.preview != null) isGivenUp = true
        state.update { it.copy(phase = Phase.Waiting, failure = failure, picture = null) }
        onShownChanged(this)
    }

    /** It didn't unmount in time, or was silent on its return: twice, and it stays a card until the app comes back (a draft's, until Retry). */
    fun wedged() {
        state.update { it.copy(picture = null) }
        if (hasWedged && post.preview != null) {
            // A draft's preview: its starts ran out, as for a failure; it says so, and only the reader's Retry starts it again (iOS)
            Timber.w("A draft's preview wedged its host twice: it waits for Retry")
            isGivenUp = true
            state.update { it.copy(failure = SpiralPostFailure.FailedToStart) }
        } else if (hasWedged) {
            Timber.w("A post wedged its host twice: it stays a card")
            isWedged = true
            // Nothing starts it again until the app comes back, so no failure offers a Retry that would start nothing
            state.update { it.copy(failure = null) }
        } else {
            hasWedged = true
        }
    }

    /** A haptic plays here: it runs where the reader sees it, and the timeline is in sight ([isInSight]). */
    fun feelsHere(isInSight: Boolean) = isRunning && seen > 0 && isInSight

    /** Its row is another now: the old row lets go of its surface, unless the app is the open viewer's, where it stays. */
    fun leaveRowFor(row: SpiralPostRow) {
        if (viewer != null) return
        presentedIn?.takeIf { it !== row }?.clear()
        presentedIn = null
    }

    /** The viewer closed: its surface leaves it, the row is the app's place again, and its next `ui.expand` needs a new touch. */
    fun dropViewer() {
        fieldMovingFor = Long.MIN_VALUE
        activation?.viewerClosed()
        viewer?.takeIf { it === presentedIn }?.let {
            it.clear()
            presentedIn = null
        }
        viewer = null
    }

    fun waitsForTap(waits: Boolean) = state.update { it.copy(waitsForTap = waits) }

    /** Out of sight: a tap it had is spent, and it doesn't wait for one. */
    fun leftSight() {
        isTapToOpen = false
        waitsForTap(false)
    }

    /**
     * Its own start failed: the failure is its own, not a blip's, and the reader's ask is spent, so one ask buys one eviction and the
     * tries after the back-off don't evict a healthy app on their own (I3d review, 2026-12-05).
     */
    fun failedOwnStart() {
        isFailedForNow = false
        isTapToOpen = false
    }

    /** The reader's Retry: its back-off and refusal go; a draft's preview may start once more, and says nothing of its failures meanwhile. */
    fun clearBackOff() {
        notBefore = 0
        isRefused = false
        interruptions = 0
        // A draft's preview may start again; its «couldn't start» stays until it is armed ([SpiralPostRegistry.arm])
        isGivenUp = false
    }

    fun cancelArming() {
        arming?.cancel()
        arming = null
    }

    fun endReveal() {
        revealing?.cancel()
        revealing = null
    }

    /**
     * Out of its slot: not running, its reveal ended, its surface out of the row that showed it. [keepsSight] when the app is mounted
     * again at once in the same place (a restyle): an open viewer stays, and the app goes back into it.
     */
    fun leaveSlot(keepsSight: Boolean = false) {
        slot = SpiralPostRegistry.NO_SLOT
        // Its app went: an ask to move its field full screen goes with it
        fieldMovingFor = Long.MIN_VALUE
        isRunning = false
        endReveal()
        presentedIn?.clear()
        presentedIn = null
        activation = null
        if (keepsSight && sight.entry === this) return
        // Its app went: an open viewer has nothing left to show (the watchdog wakes the others)
        if (sight.entry === this) sight.close()
        viewer = null
    }

    /** An edit: the app runs the new artifact, so nothing known of the old one holds. */
    fun edited() {
        cancelArming()
        failures = 0
        notBefore = 0
        isRefused = false
        state.update { SpiralPostLiveState.Initial }
        onShownChanged(this)
    }

    /**
     * Back in the foreground: failures, wedges and deaths are forgiven, the session is stale; on screen it reads at once, so what changed
     * while the app was away shows now, not when the row is next attached (I3d review, 2026-12-05).
     */
    fun forgive() {
        failures = 0
        notBefore = 0
        hasWedged = false
        isWedged = false
        isRefused = false
        diedBeforeStart = false
        interruptions = 0
        // A draft's preview whose starts ran out isn't forgiven: it keeps its Retry, and nothing starts it by itself (iOS)
        state.update { it.copy(failure = SpiralPostFailure.FailedToStart.takeIf { isGivenUp }) }
        session?.markStale()
        if (row != null) session?.readIfStale()
    }

    override fun toString() = post.eventId.value
}

/** Posts' sessions: made and started the first time a post is wanted, given back outside the registry's own work. */
private class SpiralPostSessionKeeper(
    private val scope: CoroutineScope,
    private val sessions: SpiralAppPostSession.Factory,
    private val previewSessions: SpiralPreviewSessions,
) {
    /** [entry]'s session, started now if it has none; none when it couldn't start, or [isKept] no longer holds once it has. */
    suspend fun of(entry: Entry, isKept: () -> Boolean): SpiralAppPostSession? {
        entry.session?.let { return it }
        val session = entry.post.preview?.let(previewSessions::create) ?: sessions.create(entry.post.eventId)
        val isStarted = try {
            runCatchingExceptions { session.start() }.onFailure { Timber.w("A post's session couldn't start") }.isSuccess
        } catch (e: CancellationException) {
            // A start cut short may have taken the feed's reader already: it is given back, whatever cancelled the start
            stopLater(session)
            throw e
        }
        if (!isStarted) return null
        // Forgotten while it started (the timeline closed, a memory warning)
        if (!isKept()) {
            // Outside this start, whose scope may be cancelled by now
            stopLater(session)
            return null
        }
        entry.session = session
        return session
    }

    /** At most [SpiralPostRegistry.MAX_SESSIONS_IDLE] sessions with no app and no row, and [SpiralPostRegistry.MAX_ENTRIES] posts. */
    fun trim(entries: MutableMap<EventId, Entry>) {
        val idle = entries.values.filter { it.row == null && it.slot == SpiralPostRegistry.NO_SLOT && it.arming == null }.sortedBy { it.wantedAt }
        idle.filter { it.session != null }.dropLast(SpiralPostRegistry.MAX_SESSIONS_IDLE).forEach { stop(it) }
        val excess = entries.size - SpiralPostRegistry.MAX_ENTRIES
        if (excess > 0) {
            idle.take(excess).forEach {
                stop(it)
                entries.remove(it.post.eventId)
            }
        }
    }

    fun stop(entry: Entry) {
        val session = entry.session ?: return
        entry.session = null
        stopLater(session)
    }

    /** Outside the registry's own work, so it runs even while the registry closes. */
    fun stopLater(session: SpiralAppPostSession) {
        CoroutineScope(scope.coroutineContext.minusKey(Job) + NonCancellable).launch { runCatchingExceptions { session.stop() } }
    }
}

/** The app instance a mount binds (W9 § 3.2): its grants and touches; its haptics and its ask for the whole screen go to the registry. */
private class Instance(
    override val granted: Map<String, SpiralAppCapability>,
    override val activation: SpiralPostActivation,
    private val onHaptic: (SpiralHapticStrength) -> Unit,
    private val onExpand: () -> Unit,
) : SpiralPostInstance {
    override fun playHaptic(strength: SpiralHapticStrength) = onHaptic(strength)

    override fun requestExpand() = onExpand()
}

/** The post open full screen (W9 § 4.4: «a full-screen viewer outranks its row»): in full sight, every other post out of it. */
private class SpiralPostSight(private val onClosed: () -> Unit) {
    val expanded = MutableStateFlow<EventId?>(null)
    var entry: Entry? = null
        private set

    fun of(entry: Entry, rowSeen: Double): Double = when (this.entry) {
        null -> rowSeen
        entry -> 1.0
        else -> 0.0
    }

    fun open(entry: Entry) {
        this.entry = entry
        expanded.value = entry.post.eventId
        entry.state.update { it.copy(isExpanded = true) }
    }

    /** The entry that was open, now closed. */
    fun close(): Entry? {
        val entry = entry ?: return null
        this.entry = null
        expanded.value = null
        entry.state.update { it.copy(isExpanded = false, viewerPicture = null) }
        onClosed()
        return entry
    }
}

/**
 * The instance [this]'s mount in [mountSlot] binds: a haptic plays only where the reader sees the post ([isInSight]: the timeline is, not
 * going away), and an ask for the whole screen goes to [asks], both only while that mount runs.
 */
private fun Entry.instanceAt(
    mountSlot: Int,
    granted: Map<String, SpiralAppCapability>,
    activation: SpiralPostActivation,
    scope: CoroutineScope,
    asks: Channel<EventId>,
    isInSight: () -> Boolean,
): Instance {
    this.activation = activation
    return Instance(
        granted = granted,
        activation = activation,
        onHaptic = { strength -> scope.launch { if (slot == mountSlot && feelsHere(isInSight())) place?.haptic(strength) } },
        onExpand = { scope.launch { if (slot == mountSlot && isRunning) asks.trySend(post.eventId) } },
    )
}

/** The same place at another size, and only that: a window in another theme or ground is left to [SpiralPostRegistry]'s restyle, which opens the slot again. */
private fun SpiralPostWindow.isResizeOf(last: SpiralPostWindow?) =
    last != null && (width != last.width || height != last.height) && isDark == last.isDark && ground == last.ground

private val notKnown: StateFlow<SpiralPostLiveState> = MutableStateFlow(SpiralPostLiveState.Initial)

/**
 * Who would give way to [entry] now among [entries]; a post the reader tapped to open keeps its slot while it is seen. [asTap]: who would
 * if the reader tapped [entry].
 */
private fun victimAmong(entries: Collection<Entry>, entry: Entry, asTap: Boolean = entry.isTapToOpen): Entry? {
    val holders = entries
        .filter { it !== entry && it.slot != SpiralPostRegistry.NO_SLOT && !(it.isTapToOpen && it.seen > 0) }
        .map { SpiralPostRoom.Holder(it, it.seen, it.wantedAt) }
    return SpiralPostRoom.victim(holders, entry.seen, asTap)
}

/** `:posts` is being bound, or about to be: neither live nor failed yet. */
private val SpiralPostsRelay.State.isBinding get() = this == SpiralPostsRelay.State.Connecting || this == SpiralPostsRelay.State.Off

/** `:posts` failed for a reason a moment may cure, and is bound again meanwhile (I3d). */
private val SpiralPostsRelay.State.isFailingForNow get() = (this as? SpiralPostsRelay.State.NotLive)?.isTransient == true

/** Whether a tap on [entry] would make an app give way now. */
private fun tapMakesRoom(entries: Collection<Entry>, entry: Entry) = victimAmong(entries, entry, asTap = true) != null

/**
 * «Tap to open» stays only on a waiting post a tap would start now (W9 § 8.7): the watchdog arms only the post seen most, so the others'
 * word is checked on every beat, not left from their last try. [isFull]: `:posts` is live and every slot of the timeline runs an app.
 */
private fun noteTaps(entries: Collection<Entry>, isFull: Boolean, mayRun: (Entry) -> Boolean) {
    entries.filter { it.slot == SpiralPostRegistry.NO_SLOT && it.arming == null && it.state.value.waitsForTap }.forEach { entry ->
        val isWaiting = isFull && entry.seen > 0 && mayRun(entry)
        entry.waitsForTap(isWaiting && victimAmong(entries, entry) == null && tapMakesRoom(entries, entry))
    }
}

/**
 * Every post without an app says «try again» while `:posts` fails for a moment (W9 § 4.10), taken back once it is live
 * ([takeBackFailedForNow]). Not a post that wedged its host twice: nothing starts it again until the app comes back. Not a draft's
 * preview: its card offers Retry only once its own starts ran out (iOS `DraftPreview.offersRetry`), and one whose Retry was tapped
 * while `:posts` failed keeps its «couldn't start» until it is armed, with no «try again» put over it.
 */
private fun markFailedForNow(entries: Collection<Entry>) {
    val waiting = entries.filter { it.slot == SpiralPostRegistry.NO_SLOT && it.state.value.failure == null && !it.isWedged }
    waiting.filter { it.post.preview == null }.forEach { entry ->
        entry.isFailedForNow = true
        entry.state.update { it.copy(failure = SpiralPostFailure.Temporary) }
    }
}

/** `:posts` is live again: the «try again» it alone put on a card goes; a post's own failure stays. */
private fun takeBackFailedForNow(entries: Collection<Entry>) {
    entries.filter { it.isFailedForNow }.forEach { entry ->
        entry.isFailedForNow = false
        entry.state.update { it.copy(failure = null) }
    }
}

/** Posts with no row keep at most [max] pictures, the newest wanted. */
private fun limitPictures(entries: Collection<Entry>, max: Int) {
    entries.filter { it.row == null && it.state.value.picture != null }
        .sortedByDescending { it.wantedAt }
        .drop(max)
        .forEach { it.state.update { state -> state.copy(picture = null) } }
}

/** A beat every [everyMillis] while started, in [scope]: the registry's watchdog (W9 § 4.2). */
private class SpiralPostWatchdog(private val scope: CoroutineScope, private val everyMillis: Long, private val beat: () -> Unit) {
    private var job: Job? = null

    val isBeating: Boolean get() = job?.isActive == true

    var beats = 0
        private set

    fun start() {
        if (job != null) return
        job = scope.launch {
            while (isActive) {
                delay(everyMillis)
                beats++
                beat()
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }
}
