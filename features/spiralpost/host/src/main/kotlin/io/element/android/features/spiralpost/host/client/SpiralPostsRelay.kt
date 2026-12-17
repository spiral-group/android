/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.client

import io.element.android.features.spiralpost.api.SpiralAppPostSession
import io.element.android.features.spiralpost.api.SpiralPostInstance
import io.element.android.features.spiralpost.api.SpiralPostShared
import io.element.android.features.spiralpost.host.ipc.SpiralGoneReason
import io.element.android.features.spiralpost.host.ipc.SpiralMountOutcome
import io.element.android.features.spiralpost.host.ipc.SpiralPostDeadlines
import io.element.android.features.spiralpost.host.ipc.SpiralPostField
import io.element.android.features.spiralpost.host.ipc.SpiralPostHover
import io.element.android.features.spiralpost.host.ipc.SpiralPostOpen
import io.element.android.features.spiralpost.host.ipc.SpiralPostOrigins
import io.element.android.features.spiralpost.host.ipc.SpiralPostTouch
import io.element.android.features.spiralpost.host.ipc.SpiralPostWire
import io.element.android.features.spiralpost.host.ipc.SpiralPostsReady
import io.element.android.features.spiralpost.host.ipc.SpiralRevealOutcome
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostDocument
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration

/**
 * The main process's side of `:posts` (W9 § 8.6, I1b § 11): it drives the slots and relays each mounted post's requests to its session,
 * and the session's state and roster back as pushes.
 *
 * Everything from `:posts` is untrusted: a call that names a slot, a generation, an id, a method or a size outside [SpiralPostWire]'s
 * limits is dropped and never reaches a session, and so is one for a mount that isn't the slot's bound one. All state here is guarded
 * by [lock]; sessions are asked in [scope], outside it.
 *
 * @param scope where sessions are asked and pushes collected.
 * @param sink the calls into `:posts`, while it is connected.
 * @param documents an artifact's document and its policy, the SDK's, written here since `:posts` loads no SDK.
 * @param computation where a mount's document is written and its texts made ready to cross: megabytes, never on the main thread.
 * @param unanswered the reply to a request whose session failed to answer it: `unavailable`, in the SDK's words.
 * @param mountDeadline how long a mount waits for `:posts`' answer before it counts as lost.
 * @param revealDeadline how long a reveal waits for `:posts`' answer before the app counts as silent.
 */
class SpiralPostsRelay(
    private val scope: CoroutineScope,
    private val sink: () -> SpiralPostsSink?,
    private val documents: SpiralPostDocuments,
    private val computation: CoroutineContext,
    private val unanswered: () -> String,
    private val mountDeadline: Duration = SpiralPostDeadlines.MAIN,
    private val revealDeadline: Duration = SpiralPostDeadlines.REVEAL_MAIN,
) {
    /**
     * What the owner gives a mount: the post's session and instance, its verified artifact, the [runtime] the SDK's mount verdict runs it
     * on, and how to show it. [title]: the post's, which the shell names its page by, so a screen reader reads the post's root as the
     * post; empty for none.
     */
    class Binding(
        val session: SpiralAppPostSession,
        val instance: SpiralPostInstance,
        val artifact: SpiralAppArtifact,
        val runtime: String,
        val instanceId: String,
        val viewerId: String,
        val language: String,
        val textScale: Float,
        val title: String = "",
    )

    sealed interface State {
        data object Off : State

        data object Connecting : State

        data object Live : State

        /**
         * [why] for the log; [isWebViewRefused]: the WebView's update could help; [webViewVersion] the one `:posts` judged; [isTransient]: a
         * moment may cure it, and `:posts` is bound again (I3d).
         */
        data class NotLive(val why: String, val isWebViewRefused: Boolean, val webViewVersion: String = "", val isTransient: Boolean = false) : State
    }

    /**
     * A slot's app went away ([gone]). [openSequence] is the slot's newest open when `:posts` said so: a slot closed and lent to another
     * timeline meanwhile opens with a later one, so its new borrower can tell the word isn't about its app.
     */
    data class Gone(val slot: Int, val reason: SpiralGoneReason, val openSequence: Long)

    /** What a slot's page says of the person's input (AD68 (1)), already checked against the slot's bound mount. */
    sealed interface Input {
        val slot: Int

        /** The page keeps the gesture that went down at [downTime]: the list holds still for it, if it is still going on that post. */
        data class Claim(override val slot: Int, val downTime: Long) : Input

        /** The page holds the keyboard ([isEditing]) or let it go: while it does, BACK closes the keyboard. */
        data class Keyboard(override val slot: Int, val isEditing: Boolean) : Input

        /**
         * The page took a tap into [field] and waits for the keyboard: the row is placed so the field stays in sight as it opens, then the
         * keyboard is let open ([keyboard]). [field] is the page's word, unchecked but for its slot and mount.
         */
        data class Field(override val slot: Int, val field: SpiralPostField) : Input

        /**
         * The reader acted on one of the page's nodes through an accessibility service (TalkBack's double-tap, Switch Access's select, Voice
         * Access's «tap»), or a hardware key activated what it focuses; neither passes through this process: `:posts`' word,
         * unchecked but for its slot and mount. The registry decides whether it counts as the reader's touch. [isField]: it landed on one of
         * the page's fields, so the post's window takes the input, as after a tap.
         */
        data class Activated(override val slot: Int, val isField: Boolean = false) : Input

        /**
         * A screen reader's swipe landed on the page where the list hides the post: [place] (in the slot's window) is to be brought into
         * sight. `:posts`' word, unchecked but for its slot and mount; the registry decides whether it counts.
         */
        data class Sight(override val slot: Int, val place: SpiralPostField) : Input
    }

    private class Bound(val generation: Long, val binding: Binding) {
        val outcome = CompletableDeferred<SpiralMountOutcome>()

        // Its app drew: only then does a touch go to it
        var isPainted = false
        var inFlight = 0
        var pushes: Job? = null

        // The reveal asked last, by its number; one at a time per mount
        var reveal: Pair<Long, CompletableDeferred<SpiralRevealOutcome>>? = null
    }

    private val lock = Any()
    private var nextGeneration = 1L
    private val bound = arrayOfNulls<Bound>(SpiralPostWire.MAX_SLOTS)

    // Each slot's newest mount asked, while its document is written: a close or a later mount meanwhile abandons it
    private val mountAsked = LongArray(SpiralPostWire.MAX_SLOTS)
    private var nextMountAsked = 1L
    private val opened = BooleanArray(SpiralPostWire.MAX_SLOTS)

    // Each slot's newest open; a surface answering an older one is late, and would blank the row the slot shows now
    private val openSequence = LongArray(SpiralPostWire.MAX_SLOTS)
    private var nextOpen = 1L
    private var nextReveal = 1L

    private val mutableState = MutableStateFlow<State>(State.Off)
    val state: StateFlow<State> = mutableState.asStateFlow()

    private val surfaces = Array(SpiralPostWire.MAX_SLOTS) { MutableStateFlow<Any?>(null) }

    // Unbounded: an app gone is never dropped, whoever listens and however late (review: a full buffer used to lose one)
    private val goneEvents = Channel<Gone>(Channel.UNLIMITED)

    /**
     * `:posts` bound, or dying while bound, and no verdict in [bound]: the relay says so itself, a transient failure, and emits it for the
     * owner's retry, which binds again backed off. The system restarts a killed, still-bound service, normally within a second, but
     * later and later after repeated kills; without a bound the card would say «Connecting» for as long as it didn't come (hardening 7).
     * A verdict that lands first wins: the timeout replaces only `Connecting`, in one step.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun connectTimeouts(bound: Duration): Flow<SpiralPostsReady> = state.transformLatest { current ->
        if (current != State.Connecting) return@transformLatest
        delay(bound)
        val ready = SpiralPostsReady(isLive = false, why = "the posts service didn't answer", webViewVersion = "", isWebViewRefused = false, isTransient = true)
        if (mutableState.compareAndSet(State.Connecting, State.NotLive(ready.why, isWebViewRefused = false, isTransient = true))) emit(ready)
    }

    /** A slot's app went away: its renderer, a wedge, a theme, or `:posts` itself. The owner (one) decides whether to mount again. */
    val gone: Flow<Gone> = goneEvents.receiveAsFlow()

    // A claim or a keyboard word is about now: an old one dropped under a flood says nothing a person waits for
    private val inputEvents = MutableSharedFlow<Input>(extraBufferCapacity = SpiralPostWire.MAX_SLOTS * 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** What the slots' pages say of the person's input, for the mounts bound when they said it. */
    val inputs: Flow<Input> = inputEvents

    /** The slot's `SurfaceControlViewHost.SurfacePackage` (as `SpiralPostSurface`), for I3d to place; null until `:posts` sends one. */
    fun surface(slot: Int): StateFlow<Any?> = surfaces[slot].asStateFlow()

    // The owner's side

    fun setConnecting() {
        mutableState.value = State.Connecting
    }

    /**
     * Opens [slot] in [open]'s window, or moves it there; the open's sequence, which every later [Gone] of the slot carries at least. With
     * no `:posts` bound (it died a moment ago) the open goes nowhere and says so at once, as the slot's [SpiralGoneReason.ProcessDied]
     * with this open's sequence: a death reported before it would be older than the open, and its borrower would wait for a surface.
     */
    fun open(slot: Int, open: SpiralPostOpen): Long {
        require(SpiralPostWire.isSlot(slot))
        val sequence = synchronized(lock) {
            opened[slot] = true
            nextOpen++.also { openSequence[slot] = it }
        }
        val target = sink()
        if (target == null) {
            synchronized(lock) {
                if (openSequence[slot] == sequence) opened[slot] = false
            }
            goneEvents.trySend(Gone(slot, SpiralGoneReason.ProcessDied, sequence))
            return sequence
        }
        target.open(slot, open.copy(sequence = sequence))
        return sequence
    }

    fun resize(slot: Int, width: Int, height: Int) = sink()?.resize(slot, width, height)

    fun setVisible(slot: Int, visible: Boolean) = sink()?.setVisible(slot, visible)

    /** Which of [slot]'s pixel rows show where it is ([shown]; `null`: all of them), which a screen reader in its page keeps to. */
    fun setShown(slot: Int, shown: IntRange?) = sink()?.shown(slot, shown?.first ?: Int.MIN_VALUE, shown?.let { it.last + 1 } ?: Int.MAX_VALUE)

    /** Tells [slot]'s mounted app where it shows: full screen or in its row, with the phone's text size (W9 § 3.1, § 8.8). */
    fun setViewport(slot: Int, isExpanded: Boolean, textScale: Float) {
        require(SpiralPostWire.isSlot(slot))
        val mount = synchronized(lock) { bound[slot] } ?: return
        send(slot, mount, viewportChanged(isExpanded, textScale))
    }

    fun close(slot: Int) {
        synchronized(lock) {
            opened[slot] = false
            mountAsked[slot] = 0
            unbind(slot)
            surfaces[slot].value = null
        }
        sink()?.close(slot)
    }

    /** Mounts [binding] in [slot], replacing what ran there; how it ended. A lost answer counts as [SpiralMountOutcome.Lost]. */
    suspend fun mount(slot: Int, binding: Binding): SpiralMountOutcome {
        require(SpiralPostWire.isSlot(slot))
        val target = sink() ?: return SpiralMountOutcome.NotReady
        if (state.value != State.Live) return SpiralMountOutcome.NotReady
        val granted = binding.instance.granted.keys.toList()
        val atMount = binding.session.shared.value
        val asked = synchronized(lock) { nextMountAsked++.also { mountAsked[slot] = it } }
        // An artifact may be 2 MiB and its document 12: the SDK writes it, and both are encoded for the call, off the main thread. A throw
        // there (an SDK error, a digest of another shape) fails this mount, never the app
        val prepared = withContext(computation + NonCancellable) {
            runCatchingExceptions { target.prepare(sinkMount(binding, granted)) }
        }.getOrElse {
            Timber.w(it, "A post's document could not be made")
            return SpiralMountOutcome.Failed
        }
        val current = try {
            currentCoroutineContext().ensureActive()
            val current = synchronized(lock) {
                // Its row closed, or a newer mount asked for, while the document was written
                if (mountAsked[slot] != asked) return SpiralMountOutcome.Abandoned
                unbind(slot)
                Bound(nextGeneration++, binding).also { bound[slot] = it }
            }
            target.mount(slot, current.generation, prepared)
            current
        } finally {
            prepared.close()
        }
        val outcome = withTimeoutOrNull(mountDeadline) { current.outcome.await() } ?: run {
            // Given up on: `:posts` must not paint it later with nobody here to take it down
            target.unmount(slot, current.generation)
            SpiralMountOutcome.Lost
        }
        synchronized(lock) {
            if (bound[slot] !== current) return if (outcome == SpiralMountOutcome.Painted) SpiralMountOutcome.Abandoned else outcome
            if (outcome != SpiralMountOutcome.Painted) {
                unbind(slot)
                return outcome
            }
            current.isPainted = true
            current.pushes = scope.launch { push(slot, current, atMount) }
        }
        return outcome
    }

    private fun sinkMount(binding: Binding, granted: List<String>): SpiralPostsSink.Mount {
        val artifact = binding.artifact
        val document = documents.of(artifact.source, artifact.isCompiled, SpiralPostOrigins.artifactOrigin(artifact.digest))
        return SpiralPostsSink.Mount(
            instanceId = binding.instanceId,
            digest = artifact.digest,
            isCompiled = artifact.isCompiled,
            source = artifact.source.decodeToString(),
            document = document.html,
            policy = document.csp,
            capabilities = granted,
            // The SDK's mount verdict, a blank runtime already `1`: what the frame is told it runs on
            runtimeVersion = binding.runtime,
            viewerId = binding.viewerId,
            language = binding.language,
            textScale = binding.textScale,
            title = SpiralPostWire.mountTitle(binding.title),
        )
    }

    /**
     * The slot's app is back in a row of [width] × [height] pixels (W9 § 4.5.1, § 8.9): [SpiralRevealOutcome.Drawn] once its page laid out
     * there and drew, [SpiralRevealOutcome.Silent] when it answered nothing in time (`:posts`' or this wait's), and
     * [SpiralRevealOutcome.NotMounted] when no mount stands in the slot.
     */
    suspend fun reveal(slot: Int, width: Int, height: Int): SpiralRevealOutcome {
        require(SpiralPostWire.isSlot(slot))
        val target = sink() ?: return SpiralRevealOutcome.NotMounted
        val answer = CompletableDeferred<SpiralRevealOutcome>()
        val (mount, number) = synchronized(lock) {
            val current = bound[slot] ?: return SpiralRevealOutcome.NotMounted
            val number = nextReveal++
            current.reveal?.second?.complete(SpiralRevealOutcome.NotMounted)
            current.reveal = number to answer
            current to number
        }
        target.reveal(slot, mount.generation, number, width, height)
        val outcome = withTimeoutOrNull(revealDeadline) { answer.await() } ?: SpiralRevealOutcome.Silent
        synchronized(lock) {
            if (mount.reveal?.first == number) mount.reveal = null
            if (bound[slot] !== mount) return SpiralRevealOutcome.NotMounted
        }
        return outcome
    }

    /**
     * Forwards a touch on [slot]'s row or viewer to its app (AD68 (1)): only to a mount that drew, and only a touch [SpiralPostWire.isTouch]
     * takes. Whether it went.
     */
    fun touch(slot: Int, touch: SpiralPostTouch): Boolean {
        if (!SpiralPostWire.isSlot(slot) || !SpiralPostWire.isTouch(touch)) return false
        val generation = synchronized(lock) { bound[slot]?.takeIf { it.isPainted }?.generation } ?: return false
        val target = sink() ?: return false
        target.touch(slot, generation, touch)
        return true
    }

    /**
     * Forwards a screen reader's exploring finger on [slot]'s row or viewer to its app, as [touch] does a touch: only to a mount that drew,
     * and only a hover [SpiralPostWire.isHover] takes. Whether it went. A hover is never a touch: nothing here or in the registry counts it.
     */
    fun hover(slot: Int, hover: SpiralPostHover): Boolean {
        if (!SpiralPostWire.isSlot(slot) || !SpiralPostWire.isHover(hover)) return false
        val generation = synchronized(lock) { bound[slot]?.takeIf { it.isPainted }?.generation } ?: return false
        val target = sink() ?: return false
        target.hover(slot, generation, hover)
        return true
    }

    /** BACK while [slot]'s page held the keyboard: the keyboard goes and the page's field lets go of focus. */
    fun blur(slot: Int) {
        if (!SpiralPostWire.isSlot(slot)) return
        val generation = synchronized(lock) { bound[slot]?.generation } ?: return
        sink()?.blur(slot, generation)
    }

    /** The answer to [slot]'s [Input.Field]: its row is placed, so the keyboard may open for the page's field. */
    fun keyboard(slot: Int) {
        if (!SpiralPostWire.isSlot(slot)) return
        val generation = synchronized(lock) { bound[slot]?.takeIf { it.isPainted }?.generation }
        if (generation == null) {
            Timber.d("A post's keyboard stays shut: its slot shows no painted app")
            return
        }
        sink()?.keyboard(slot, generation)
    }

    /** Takes the slot's app out; its requests are answered `gone` by `:posts` from now on. */
    fun unmount(slot: Int) {
        val generation = synchronized(lock) {
            // A mount still writing its document is given up too: a parked row's app would otherwise start unseen
            mountAsked[slot] = 0
            bound[slot]?.generation.also { unbind(slot) }
        } ?: return
        sink()?.unmount(slot, generation)
    }

    // Under `lock`
    private fun unbind(slot: Int) {
        val previous = bound[slot] ?: return
        bound[slot] = null
        previous.pushes?.cancel()
        previous.outcome.complete(SpiralMountOutcome.Abandoned)
        previous.reveal?.second?.complete(SpiralRevealOutcome.NotMounted)
        previous.reveal = null
    }

    /** The session's state after every change it vouches for, and its roster's changes, while the mount stands. */
    private suspend fun push(slot: Int, mount: Bound, atMount: SpiralPostShared): Unit = coroutineScope {
        val session = mount.binding.session
        launch {
            session.membersChanges().collect { data -> send(slot, mount, """{"kind":"members.changed","data":$data}""") }
        }
        // The state the app opened with is not news; nor is the same state drawn again (a new language redraws only the line)
        var last = (atMount as? SpiralPostShared.Vouched)?.let { it.stateJson to it.seq }
        session.shared.collect { shared ->
            if (shared !is SpiralPostShared.Vouched || shared.stateJson to shared.seq == last) return@collect
            last = shared.stateJson to shared.seq
            // A count, never the state: what a walk checks a move reached the running post by
            Timber.d("A post's state went to its app: seq ${shared.seq}")
            send(slot, mount, stateChanged(shared))
        }
    }

    private fun send(slot: Int, mount: Bound, message: String) {
        val stillBound = synchronized(lock) { bound[slot] === mount }
        if (stillBound) sink()?.push(slot, mount.generation, message)
    }

    // `:posts`' side: every argument is checked before it is used

    fun onReady(ready: SpiralPostsReady) {
        mutableState.value = if (ready.isLive) {
            State.Live
        } else {
            State.NotLive(SpiralPostWire.cut(ready.why, 200), ready.isWebViewRefused, SpiralPostWire.cut(ready.webViewVersion, 64), ready.isTransient)
        }
    }

    /** The slot's window for its newest open; one answering an older open (a closed one's, a move's before the last) is dropped. */
    fun onSurface(slot: Int, sequence: Long, surface: Any) {
        if (!SpiralPostWire.isSlot(slot)) return
        // Checked and written in one hold of the lock: a close in between must not leave a closed window's surface standing
        synchronized(lock) {
            if (opened[slot] && openSequence[slot] == sequence) surfaces[slot].value = surface
        }
    }

    fun onMounted(slot: Int, generation: Long, outcomeCode: Int) {
        if (!SpiralPostWire.isSlot(slot)) return
        val outcome = SpiralMountOutcome.of(outcomeCode) ?: return
        synchronized(lock) { bound[slot]?.takeIf { it.generation == generation } }?.outcome?.complete(outcome)
    }

    fun onRequest(slot: Int, generation: Long, requestId: String?, method: String?, args: String?) {
        val isWellFormed = SpiralPostWire.isSlot(slot) && SpiralPostWire.isRequestId(requestId) && SpiralPostWire.isMethod(method)
        if (!isWellFormed || args == null) {
            Timber.w("A malformed request from :posts: dropped")
            return
        }
        if (SpiralPostWire.utf8Length(args, SpiralPostWire.MAX_ARGS_BYTES) == null) {
            Timber.w("An oversized request from :posts: dropped")
            return
        }
        val mount = synchronized(lock) {
            val current = bound[slot]?.takeIf { it.generation == generation }
            if (current == null || current.inFlight >= SpiralPostWire.MAX_IN_FLIGHT) return@synchronized null
            current.inFlight++
            current
        } ?: run {
            Timber.w("A request from :posts for no bound mount, or over the in-flight limit: dropped")
            return
        }
        scope.launch {
            val payload = try {
                runCatchingExceptions { mount.binding.session.answer(method!!, args, mount.binding.instance) }.getOrElse {
                    // A request is always answered: the app waits on it, and a throw here would end the app's scope's work
                    Timber.w("A post's request failed to be answered: ${it.javaClass.simpleName}")
                    unanswered()
                }
            } finally {
                synchronized(lock) { mount.inFlight-- }
            }
            val stillBound = synchronized(lock) { bound[slot] === mount }
            if (stillBound) sink()?.reply(slot, mount.generation, requestId!!, payload)
        }
    }

    fun onClaim(slot: Int, generation: Long, downTime: Long) {
        if (isPaintedMount(slot, generation)) inputEvents.tryEmit(Input.Claim(slot, downTime))
    }

    fun onEditing(slot: Int, generation: Long, isEditing: Boolean) {
        if (isPaintedMount(slot, generation)) inputEvents.tryEmit(Input.Keyboard(slot, isEditing))
    }

    fun onField(slot: Int, generation: Long, left: Int, top: Int, right: Int, bottom: Int) {
        if (isPaintedMount(slot, generation)) inputEvents.tryEmit(Input.Field(slot, SpiralPostField(left, top, right, bottom)))
    }

    fun onActivated(slot: Int, generation: Long, field: Boolean) {
        if (isPaintedMount(slot, generation)) inputEvents.tryEmit(Input.Activated(slot, field))
    }

    fun onSight(slot: Int, generation: Long, left: Int, top: Int, right: Int, bottom: Int) {
        if (isPaintedMount(slot, generation)) inputEvents.tryEmit(Input.Sight(slot, SpiralPostField(left, top, right, bottom)))
    }

    private fun isPaintedMount(slot: Int, generation: Long): Boolean =
        SpiralPostWire.isSlot(slot) && synchronized(lock) { bound[slot]?.takeIf { it.isPainted }?.generation == generation }

    fun onGone(slot: Int, generation: Long, reasonCode: Int) {
        if (!SpiralPostWire.isSlot(slot)) return
        val reason = SpiralGoneReason.of(reasonCode) ?: return
        val gone = synchronized(lock) {
            val current = bound[slot]?.takeIf { it.generation == generation } ?: return@synchronized null
            current.outcome.complete(SpiralMountOutcome.Lost)
            unbind(slot)
            Gone(slot, reason, openSequence[slot])
        }
        if (gone != null) goneEvents.trySend(gone)
    }

    fun onRevealed(slot: Int, generation: Long, reveal: Long, outcomeCode: Int) {
        if (!SpiralPostWire.isSlot(slot)) return
        val outcome = SpiralRevealOutcome.of(outcomeCode) ?: return
        val answer = synchronized(lock) {
            val current = bound[slot]?.takeIf { it.generation == generation } ?: return
            current.reveal?.takeIf { it.first == reveal }?.second
        }
        answer?.complete(outcome)
    }

    /** `:posts` died: every slot's window and mount went with it. */
    fun onProcessDied() {
        val lost = synchronized(lock) {
            // Mounts still writing their documents were for the process that died
            mountAsked.fill(0)
            (0 until SpiralPostWire.MAX_SLOTS).filter { opened[it] || bound[it] != null }.map {
                bound[it]?.outcome?.complete(SpiralMountOutcome.Lost)
                unbind(it)
                opened[it] = false
                Gone(it, SpiralGoneReason.ProcessDied, openSequence[it])
            }
        }
        surfaces.forEach { it.value = null }
        mutableState.value = State.Connecting
        lost.forEach { goneEvents.trySend(it) }
    }

    fun onDisconnected() {
        onProcessDied()
        mutableState.value = State.Off
    }

    companion object {
        /** `viewport.changed` (shell `protocol.ts`): `textScale` again from a host that sends it at mount, as Android does. */
        fun viewportChanged(isExpanded: Boolean, textScale: Float): String =
            """{"kind":"viewport.changed","mode":"${if (isExpanded) "expanded" else "row"}","textScale":$textScale}"""

        /** `state.changed` (W9 § 3.1, shell README § Pushes): `catchUp` only on a re-read's state, absent otherwise. */
        fun stateChanged(shared: SpiralPostShared.Vouched): String =
            """{"kind":"state.changed","state":${shared.stateJson},"seq":${shared.seq}${if (shared.catchUp) ""","catchUp":true""" else ""}}"""
    }
}

/** An artifact's document and its policy for the [origin] it is served from, as the SDK writes them (P5): `:posts` loads no SDK. */
fun interface SpiralPostDocuments {
    fun of(source: ByteArray, isCompiled: Boolean, origin: String): SpiralPostDocument
}

/** The calls into `:posts`, as the relay makes them (a Binder in the app, a fake in tests). */
interface SpiralPostsSink {
    class Mount(
        val instanceId: String,
        val digest: String,
        val isCompiled: Boolean,
        val source: String,
        val document: String,
        val policy: String,
        val capabilities: List<String>,
        val runtimeVersion: String,
        val viewerId: String,
        val language: String,
        val textScale: Float,
        val title: String,
    )

    fun open(slot: Int, open: SpiralPostOpen)

    fun resize(slot: Int, width: Int, height: Int)

    fun setVisible(slot: Int, visible: Boolean)

    /** The slot's pixel rows from [top] to [bottom] (exclusive) show; the rest are hidden from a screen reader. */
    fun shown(slot: Int, top: Int, bottom: Int)

    /** [mount]'s texts made ready to cross, which may take megabytes: the relay asks it off the main thread, and closes it after [mount]. */
    interface Prepared : AutoCloseable {
        val mount: Mount
    }

    /** [mount] made ready to cross; by default as it is. */
    fun prepare(mount: Mount): Prepared = object : Prepared {
        override val mount = mount

        override fun close() = Unit
    }

    fun mount(slot: Int, generation: Long, prepared: Prepared)

    fun reply(slot: Int, generation: Long, requestId: String, payload: String)

    fun push(slot: Int, generation: Long, message: String)

    fun unmount(slot: Int, generation: Long)

    fun reveal(slot: Int, generation: Long, reveal: Long, width: Int, height: Int)

    fun touch(slot: Int, generation: Long, touch: SpiralPostTouch)

    fun hover(slot: Int, generation: Long, hover: SpiralPostHover)

    fun blur(slot: Int, generation: Long)

    fun keyboard(slot: Int, generation: Long)

    fun close(slot: Int)
}
