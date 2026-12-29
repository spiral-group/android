/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.registry

import io.element.android.features.spiralpost.api.SpiralAppArtifactStore
import io.element.android.features.spiralpost.api.SpiralAppPostSession
import io.element.android.features.spiralpost.api.SpiralArtifactOutcome
import io.element.android.features.spiralpost.api.SpiralPostCode
import io.element.android.features.spiralpost.api.SpiralPostInstance
import io.element.android.features.spiralpost.api.SpiralPostShared
import io.element.android.features.spiralpost.host.client.SpiralPostsRelay
import io.element.android.features.spiralpost.host.ipc.SpiralGoneReason
import io.element.android.features.spiralpost.host.ipc.SpiralMountOutcome
import io.element.android.features.spiralpost.host.ipc.SpiralPostField
import io.element.android.features.spiralpost.host.ipc.SpiralPostHover
import io.element.android.features.spiralpost.host.ipc.SpiralPostTouch
import io.element.android.features.spiralpost.host.ipc.SpiralRevealOutcome
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppManifest
import io.element.android.libraries.matrix.api.spiral.posts.SpiralHapticStrength
import io.element.android.libraries.matrix.api.spiral.posts.SpiralMountVerdict
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostTouches
import io.element.android.libraries.matrix.test.spiral.posts.aMount
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppManifest
import io.element.android.libraries.spiralrules.posts.SpiralPostFallback
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope

/** A timeline's registry over fake slots, rows, sessions and artifacts; one call log for slots and rows, in order. */
class SpiralPostWorld(private val scope: TestScope, maxLive: Int = 4) {
    val slots = FakeSpiralPostSlots()
    val artifacts = FakeSpiralAppArtifactStore()
    val sessions = mutableMapOf<String, FakeSpiralAppPostSession>()
    val phone = MutableStateFlow<SpiralPostFallback?>(null)

    /** The SDK's mount verdict for each (event runtime, manifest) asked, and the runtimes it plays: the SDK's answers, faked. */
    var verdict: (String, SpiralAppManifest) -> SpiralMountVerdict = { _, _ -> aMount() }
    var playsRuntime: (String) -> Boolean = { true }
    val verdictsAsked = mutableListOf<String>()
    private val rules = FakeSpiralPostArtifacts(
        mountVerdictResult = { runtime, manifest ->
            verdictsAsked += runtime
            verdict(runtime, manifest)
        },
        isRuntimeSupportedResult = { playsRuntime(it) },
    )

    /** Sessions made from now fail to start. */
    var sessionsFail = false

    /** Drafts' preview sessions made from now fail to start; the ones made, in order. */
    var previewsFail = false
    val previewsMade = mutableListOf<SpiralPostCode.Preview>()

    /** Sessions made from now wait for it to start. */
    var sessionsHold: CompletableDeferred<Unit>? = null
    val rows = mutableMapOf<String, FakeSpiralPostRow>()

    /** The posts the person asked for, told to the room's feed, in order. */
    val asked = mutableListOf<EventId>()
    private val states = mutableMapOf<String, StateFlow<SpiralPostLiveState>>()

    /** Every instance's touches, in the order the registry made them: the rules are the crate's, these record what they were told. */
    val touchesMade = mutableListOf<FakeSpiralPostTouches>()

    /** Whether a screen reader explores by touch on the phone (TalkBack), as the registry asks it. */
    var isReaderExploring = true

    /** Whether any accessibility service is on (TalkBack, Switch Access, Voice Access), as the registry asks it. */
    var isAssistiveOn = true

    val registry = SpiralPostRegistry(
        context = scope.backgroundScope.coroutineContext,
        slots = slots,
        sessions = { id ->
            FakeSpiralAppPostSession(id).also {
                it.failsToStart = sessionsFail
                it.startHold = sessionsHold
                sessions[id.value.removePrefix("$")] = it
            }
        },
        previewSessions = { preview ->
            previewsMade += preview
            FakeSpiralAppPostSession(EventId("\$preview")).also { it.failsToStart = previewsFail }
        },
        artifacts = artifacts,
        rules = rules,
        phone = phone,
        maxLive = maxLive,
        config = SpiralPostRegistry.Config(viewerId = "@me:spiral.test", language = { "en" }, textScale = { 1f }, density = 2f),
        nowMillis = { scope.testScheduler.currentTime },
        newTouches = { FakeSpiralPostTouches().also { touchesMade += it } },
        personAsked = { asked += it },
        isReaderExploring = { isReaderExploring },
        isAssistiveOn = { isAssistiveOn },
    )

    fun id(name: String) = EventId("$$name")

    fun post(name: String, sha: String = "sha-$name", runtime: String = "1") =
        SpiralPostSource(id(name), sha, SpiralPostCode.Remote(MediaSource("mxc://spiral.test/$name")), runtime)

    /** [name]'s row ([rowName]'s) in the list, [seen] of it in sight, its top at [top]. */
    fun show(name: String, seen: Double = 1.0, top: Int = 100, rowName: String = name, sha: String = "sha-$name", runtime: String = "1"): FakeSpiralPostRow {
        val row = rows.getOrPut(rowName) { FakeSpiralPostRow(rowName, slots.calls) }
        states[name] = registry.attach(post(name, sha, runtime), row)
        registry.moved(id(name), row, seen, top)
        return row
    }

    /** A draft [name]'s preview row (I6 § 2.9): its code in hand, opened on the phone already. */
    fun showPreview(name: String, seen: Double = 1.0, top: Int = 100): Pair<FakeSpiralPostRow, SpiralPostCode.Preview> {
        val row = rows.getOrPut(name) { FakeSpiralPostRow(name, slots.calls) }
        val artifact = SpiralAppArtifact("sha-$name", aSpiralAppManifest(), "export default () => null".encodeToByteArray(), isCompiled = false)
        val preview = SpiralPostCode.Preview(artifact) { Result.success(RoomId("!group:spiral.test")) }
        states[name] = registry.attach(SpiralPostSource(id(name), "sha-$name", preview, "1"), row)
        registry.moved(id(name), row, seen, top)
        return row to preview
    }

    fun state(name: String): SpiralPostLiveState = states.getValue(name).value

    fun close() = registry.close()
}

class FakeSpiralPostRow(
    private val name: String,
    private val calls: MutableList<String>,
    var width: Int = 1_000,
    var height: Int = 600,
) : SpiralPostRow {
    var cleared = 0
        private set
    var shown: Any? = null
        private set

    var isDark = false

    /** What the row paints behind its post (ARGB). */
    var ground = LIGHT_GROUND

    /** The haptics played on this row, in order. */
    val haptics = mutableListOf<SpiralHapticStrength>()

    override val window get() = SpiralPostWindow(displayId = 0, width = width, height = height, isDark = isDark, ground = ground, hostToken = "token")

    override fun haptic(strength: SpiralHapticStrength) {
        haptics += strength
    }

    override fun present(surface: Any) {
        shown = surface
        calls += "present $name"
    }

    /** The claims the app made on this row, by down time, in order. */
    val claims = mutableListOf<Long>()

    override fun claim(downTime: Long) {
        claims += downTime
    }

    /** Whether the row keeps itself in sight as the keyboard opens, as the registry last asked. */
    var isKeptInSight = false
        private set

    override fun keepInSight(keep: Boolean) {
        isKeptInSight = keep
    }

    /** The fields the registry placed the row for, in order; [place] ends the newest wait as the row would once it stood still. */
    val placedFor = mutableListOf<SpiralPostField>()
    private var placing: (() -> Unit)? = null

    override fun placeFor(field: SpiralPostField, placed: () -> Unit) {
        placedFor += field
        placing = placed
    }

    /** The places a screen reader moved to that the row was asked to bring into sight, in order. */
    val broughtIntoSight = mutableListOf<SpiralPostField>()

    override fun bringIntoSight(place: SpiralPostField) {
        broughtIntoSight += place
    }

    fun place() {
        placing?.invoke()
        placing = null
    }

    /** Whether a field keeps its place above the keyboard here; false: a room in landscape, whose list keeps no room for it. */
    var fitsAboveKeyboard = true

    override fun fitsAboveKeyboard(field: SpiralPostField) = fitsAboveKeyboard

    /** How many times the app's window was given the input for a screen reader's double-tap into a field. */
    var inputsTaken = 0
        private set

    /** Whether the app's window has the input (its surface holds the focus): a hardware key reaches its page. */
    override var hasInput = false

    override fun takeInput() {
        inputsTaken++
        calls += "take input $name"
    }

    override fun clear() {
        shown = null
        cleared++
    }
}

class FakeSpiralPostSlots : SpiralPostSlots {
    val calls = mutableListOf<String>()
    val open = mutableSetOf<Int>()
    val mounted = mutableMapOf<Int, String>()
    val mounts = mutableListOf<Pair<Int, String>>()

    /** Each slot's newest mount, as the registry bound it. */
    val bindings = mutableMapOf<Int, SpiralPostsRelay.Binding>()

    /** The outcomes of the next mounts, in order; Painted when none is left. */
    val outcomes = ArrayDeque<SpiralMountOutcome>()

    /** Set: the next mounts wait for it (or for their slot's death). */
    var hold: CompletableDeferred<Unit>? = null

    private val pending = mutableMapOf<Int, CompletableDeferred<SpiralMountOutcome>>()
    private val surfaces = Array(SpiralPostRegistry.MAX_LIVE) { MutableStateFlow<Any?>(null) }
    private val goneEvents = MutableSharedFlow<Pair<Int, SpiralGoneReason>>(extraBufferCapacity = 64)

    override val state = MutableStateFlow<SpiralPostsRelay.State>(SpiralPostsRelay.State.Live)
    override val gone: Flow<Pair<Int, SpiralGoneReason>> = goneEvents

    /** What the pages say; a test emits here as `:posts` would, through the relay's checks. */
    val inputEvents = MutableSharedFlow<SpiralPostsRelay.Input>(extraBufferCapacity = 64)
    override val inputs: Flow<SpiralPostsRelay.Input> = inputEvents

    /** The touches that went, by slot, as their masked actions, in order. */
    val touches = mutableListOf<Pair<Int, Int>>()

    override fun touch(slot: Int, touch: SpiralPostTouch): Boolean {
        if (slot !in mounted) return false
        touches += slot to touch.actionMasked
        return true
    }

    /** The hovers that went, by slot, as their actions, in order. */
    val hovers = mutableListOf<Pair<Int, Int>>()

    override fun hover(slot: Int, hover: SpiralPostHover): Boolean {
        if (slot !in mounted) return false
        hovers += slot to hover.action
        return true
    }

    override fun blur(slot: Int) {
        calls += "blur $slot"
    }

    override fun keyboard(slot: Int) {
        calls += "keyboard $slot"
    }

    override fun surface(slot: Int): StateFlow<Any?> = surfaces[slot]

    override fun connect() {
        calls += "connect"
    }

    override fun disconnect() {
        calls += "disconnect"
    }

    override fun retry() {
        calls += "retry"
    }

    /** How many slots the other timelines leave this one. */
    var budget = SpiralPostRegistry.MAX_LIVE

    override fun canOpen() = open.size < budget

    override fun open(slot: Int, window: SpiralPostWindow): Boolean {
        if (slot !in open && !canOpen()) return false
        val dark = if (window.isDark) " dark" else ""
        val ground = if (window.ground != LIGHT_GROUND) " ground ${Integer.toHexString(window.ground)}" else ""
        calls += "open $slot$dark$ground"
        open += slot
        surfaces[slot].value = Any()
        return true
    }

    override fun resize(slot: Int, width: Int, height: Int) {
        calls += "resize $slot"
    }

    override fun setVisible(slot: Int, visible: Boolean) {
        calls += "visible $slot $visible"
    }

    /** What each slot was last told its place shows, apart from [calls]: every move of a list may tell it. */
    val shown = mutableListOf<Pair<Int, IntRange?>>()

    override fun setShown(slot: Int, shown: IntRange?) {
        this.shown += slot to shown
    }

    override fun setViewport(slot: Int, isExpanded: Boolean, textScale: Float) {
        calls += "viewport $slot ${if (isExpanded) "expanded" else "row"} $textScale"
    }

    override suspend fun mount(slot: Int, binding: SpiralPostsRelay.Binding): SpiralMountOutcome {
        val name = binding.instanceId.removePrefix("$")
        calls += "mount $slot $name"
        mounts += slot to name
        mounted[slot] = name
        bindings[slot] = binding
        val outcome = CompletableDeferred<SpiralMountOutcome>()
        pending[slot] = outcome
        val wait = hold
        if (wait == null) {
            outcome.complete(outcomes.removeFirstOrNull() ?: SpiralMountOutcome.Painted)
        } else {
            wait.invokeOnCompletion { outcome.complete(outcomes.removeFirstOrNull() ?: SpiralMountOutcome.Painted) }
        }
        return outcome.await().also { if (it != SpiralMountOutcome.Painted) mounted.remove(slot) }
    }

    override fun unmount(slot: Int) {
        calls += "unmount $slot"
        mounted.remove(slot)
    }

    override fun close(slot: Int) {
        calls += "close $slot"
        open -= slot
        mounted.remove(slot)
        surfaces[slot].value = null
    }

    /** The pictures asked for, by slot, in order. */
    val pictures = mutableListOf<Int>()

    /** Set: a picture waits for it. */
    var pictureHold: CompletableDeferred<Unit>? = null

    override suspend fun picture(slot: Int, maxWidth: Int): Any? {
        pictures += slot
        pictureHold?.await()
        return mounted[slot]?.let { "picture of $it" }
    }

    /** The outcomes of the next reveals, in order; Drawn when none is left. */
    val revealOutcomes = ArrayDeque<SpiralRevealOutcome>()

    /** Set: the next reveals wait for it. */
    var revealHold: CompletableDeferred<Unit>? = null

    override suspend fun reveal(slot: Int, width: Int, height: Int): SpiralRevealOutcome {
        calls += "reveal $slot"
        // Decided when asked: a reveal cut short never takes the next one's answer
        val outcome = revealOutcomes.removeFirstOrNull() ?: SpiralRevealOutcome.Drawn
        revealHold?.await()
        return outcome
    }

    /** The surfaces let go of because no row took them. */
    val discarded = mutableListOf<Any>()

    override fun discard(surface: Any) {
        discarded += surface
    }

    /** `:posts` sends [slot] a surface nobody asked for (a late answer, say). */
    fun strayPackage(slot: Int): Any = Any().also { surfaces[slot].value = it }

    /** [slot]'s app went away; `:posts` gave the slot a fresh WebView. A mount still waiting there is lost. */
    fun die(slot: Int, reason: SpiralGoneReason) {
        mounted.remove(slot)
        pending.remove(slot)?.complete(SpiralMountOutcome.Lost)
        goneEvents.tryEmit(slot to reason)
    }

    /** `:posts` died: every slot's window with it, as the relay says it. */
    fun processDied() {
        state.value = SpiralPostsRelay.State.Connecting
        open.toList().forEach { slot ->
            pending.remove(slot)?.complete(SpiralMountOutcome.Lost)
            surfaces[slot].value = null
            goneEvents.tryEmit(slot to SpiralGoneReason.ProcessDied)
        }
        open.clear()
        mounted.clear()
    }
}

class FakeSpiralAppArtifactStore : SpiralAppArtifactStore {
    val unavailable = mutableSetOf<String>()

    /** A final answer of the store for a digest: [SpiralArtifactOutcome.Refused] or [SpiralArtifactOutcome.TooLarge]. */
    val final = mutableMapOf<String, SpiralArtifactOutcome>()
    var hold: CompletableDeferred<Unit>? = null

    /** Set: every fetch waits for it. */
    var holdEvery: CompletableDeferred<Unit>? = null
    var asked = 0
        private set

    override suspend fun artifact(sha256: String, source: MediaSource): SpiralArtifactOutcome {
        asked++
        hold?.takeIf { sha256.startsWith("edited") }?.await()
        holdEvery?.await()
        if (sha256 in unavailable) return SpiralArtifactOutcome.Unavailable
        final[sha256]?.let { return it }
        val source = "export default () => null".encodeToByteArray()
        return SpiralArtifactOutcome.Fetched(SpiralAppArtifact(sha256, aSpiralAppManifest(), source, isCompiled = false))
    }

    override fun isReady(sha256: String) = false

    /** The digests whose final answer the registry asked to forget, in order. */
    val forgotten = mutableListOf<String>()

    override fun forgetFinal(sha256: String) {
        forgotten += sha256
        final.remove(sha256)
    }
}

class FakeSpiralAppPostSession(override val postEventId: EventId) : SpiralAppPostSession {
    var starts = 0
        private set
    var stops = 0
        private set
    var staleMarks = 0
        private set
    var staleReads = 0
        private set
    var personAsks = 0
        private set
    var failsToStart = false

    /** Set: a start waits for it. */
    var startHold: CompletableDeferred<Unit>? = null

    override val shared = MutableStateFlow<SpiralPostShared>(SpiralPostShared.NotRead)

    override suspend fun start() {
        starts++
        startHold?.await()
        if (failsToStart) error("the feed couldn't be read")
    }

    override suspend fun stop() {
        stops++
    }

    override fun readIfStale() {
        staleReads++
    }

    override fun markStale() {
        staleMarks++
    }

    override fun personAsked() {
        personAsks++
    }

    override suspend fun answer(method: String, argsJson: String, instance: SpiralPostInstance) = """{"ok":true}"""

    override fun membersChanges(): Flow<String> = emptyFlow()
}

/** A row's ground in light (`bgSubtleSecondary`), what every test row paints unless it says otherwise. */
internal const val LIGHT_GROUND = 0xFFF2F2F7.toInt()
