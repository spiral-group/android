/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.IBinder
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.SurfaceControlViewHost
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.webkit.ProfileStore
import io.element.android.features.spiralpost.host.ipc.ISpiralPostsClient
import io.element.android.features.spiralpost.host.ipc.ISpiralPostsService
import io.element.android.features.spiralpost.host.ipc.SpiralGoneReason
import io.element.android.features.spiralpost.host.ipc.SpiralMountOutcome
import io.element.android.features.spiralpost.host.ipc.SpiralPostDeadlines
import io.element.android.features.spiralpost.host.ipc.SpiralPostField
import io.element.android.features.spiralpost.host.ipc.SpiralPostHover
import io.element.android.features.spiralpost.host.ipc.SpiralPostMount
import io.element.android.features.spiralpost.host.ipc.SpiralPostOpen
import io.element.android.features.spiralpost.host.ipc.SpiralPostSurface
import io.element.android.features.spiralpost.host.ipc.SpiralPostText
import io.element.android.features.spiralpost.host.ipc.SpiralPostTouch
import io.element.android.features.spiralpost.host.ipc.SpiralPostWire
import io.element.android.features.spiralpost.host.ipc.SpiralPostsReady
import io.element.android.features.spiralpost.host.ipc.SpiralRevealOutcome
import io.element.android.features.spiralpost.host.process.SpiralPostWebHost.CallResult
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The `:posts` process (W9 § 8, I1b § 12): every post's WebView lives here, and nowhere else.
 *
 * **Who owns what (one rule).** `:posts` owns every WebView, its Profile, its window and the bytes it serves, and touches them only on
 * its main thread; the main process owns every decision (grants, sessions, which slot runs which mount) and believes nothing `:posts`
 * says without checking it. A slot is one window with one WebView; a generation is one mount in it, issued by the main process.
 * Everything about a mount carries its generation, and either side drops what carries another. When either process dies the other
 * forgets all of it: `:posts` kills itself shortly after the main process, the main process shows every post's card.
 *
 * At start, before anything of WebView runs here: the seccomp filter and its probes, then the gate, stale profiles deleted, and the
 * dead proxy. Only then is `:posts` live; until it is, or if any step fails, it plays nothing and says why.
 */
@RequiresApi(SpiralPostPlay.MIN_SDK)
class SpiralPostsService : Service() {
    private val main = SpiralPostsMainThread.handler
    private val scope = CoroutineScope(SupervisorJob() + SpiralPostsMainThread)
    private lateinit var assets: SpiralPostAssets
    private val slots = arrayOfNulls<Slot>(SpiralPostWire.MAX_SLOTS)

    // Asked on Binder's threads, then on the main thread: which forwarded touches reach a post
    private val touchAdmission = SpiralPostTouchAdmission(SystemClock::uptimeMillis)

    // Main thread only
    private var report: SpiralPostsReady? = null
    private var client: ISpiralPostsClient? = null
    private var clientDeath: IBinder.DeathRecipient? = null

    // Main thread only: the shell's policy, the SDK's, from the main process's hello; no slot opens before it
    private var shellPolicy: String? = null

    private inner class Slot(
        val index: Int,
        val scvh: SurfaceControlViewHost,
        val root: SpiralPostTouchRoot,
        val displayId: Int,
        val hostToken: IBinder?,
        val shellPolicy: String,
    ) {
        var isDark = false
        lateinit var web: SpiralPostWebHost
        val mounts = SpiralPostMountState { SystemClock.elapsedRealtime() }
        var mountJob: Job? = null
        var watchdog: Job? = null
        val exposure = SpiralPostExposure(root) { mounts.bound }
        var isVisible by exposure::isVisible
        var isHung by exposure::isHung

        // The mount whose page last drew for the main process (its mount's first paint, a reveal): until it has, its cover hides it
        var drawn by exposure::drawn

        // Which of the post's pixel rows the app shows: a screen reader keeps to them, in this page and the next one attached
        val shown = SpiralPostShownRows()

        /** A screen reader sees the page only while it shows a bound post that drew and answers: else its tree is hidden and says nothing. */
        fun expose() = exposure.refresh()
    }

    override fun onCreate() {
        super.onCreate()
        assets = SpiralPostAssets(this)
        SpiralPostsProcess.start(this, onReady)
    }

    private val onReady: (SpiralPostsReady) -> Unit = { announce(it) }

    private fun announce(ready: SpiralPostsReady) {
        report = ready
        if (!ready.isLive) Timber.w("Interactive posts can't play on this phone: ${ready.why}")
        client?.let { send { it.ready(ready) } }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onUnbind(intent: Intent?): Boolean {
        main.post { releaseAll() }
        return false
    }

    override fun onDestroy() {
        SpiralPostsProcess.forget(onReady)
        releaseAll()
        scope.cancel()
        super.onDestroy()
    }

    private val isLive get() = report?.isLive == true

    private val binder = object : ISpiralPostsService.Stub() {
        override fun hello(client: ISpiralPostsClient?, shellPolicy: String?) {
            client ?: return
            if (shellPolicy == null || shellPolicy.length !in 1..SpiralPostWire.MAX_POLICY_LENGTH) return
            main.post { greet(client, shellPolicy) }
        }

        override fun open(slot: Int, open: SpiralPostOpen?) {
            val hasSize = open != null && open.width > 0 && open.height > 0
            if (!SpiralPostWire.isSlot(slot) || !hasSize) return
            main.post { this@SpiralPostsService.open(slot, open!!) }
        }

        override fun resize(slot: Int, width: Int, height: Int) {
            if (!SpiralPostWire.isSlot(slot) || width <= 0 || height <= 0) return
            main.post { slots[slot]?.scvh?.relayout(width, height) }
        }

        override fun setVisible(slot: Int, visible: Boolean) {
            if (!SpiralPostWire.isSlot(slot)) return
            main.post { this@SpiralPostsService.setVisible(slot, visible) }
        }

        override fun shown(slot: Int, top: Int, bottom: Int) {
            if (!SpiralPostWire.isSlot(slot)) return
            main.post { slots[slot]?.shown?.rows = top until bottom }
        }

        override fun mount(slot: Int, generation: Long, mount: SpiralPostMount?) {
            if (!SpiralPostWire.isSlot(slot) || generation <= NONE || mount == null) return
            // Read here, off the main thread: an artifact may be 2 MiB, its document more
            val source = mount.source.read(SpiralPostWire.MAX_SOURCE_BYTES)
            val document = mount.document.read(SpiralPostWire.MAX_DOCUMENT_BYTES)
            main.post { this@SpiralPostsService.mount(slot, generation, mount, source, document) }
        }

        override fun reply(slot: Int, generation: Long, requestId: String?, payload: SpiralPostText?) {
            if (!SpiralPostWire.isSlot(slot) || !SpiralPostWire.isRequestId(requestId) || payload == null) return
            val text = payload.read(SpiralPostWire.MAX_PAYLOAD_BYTES) ?: return
            main.post { this@SpiralPostsService.reply(slot, generation, requestId!!, text) }
        }

        override fun push(slot: Int, generation: Long, message: SpiralPostText?) {
            if (!SpiralPostWire.isSlot(slot) || message == null) return
            val text = message.read(SpiralPostWire.MAX_PAYLOAD_BYTES) ?: return
            main.post { this@SpiralPostsService.push(slot, generation, text) }
        }

        override fun unmount(slot: Int, generation: Long) {
            if (!SpiralPostWire.isSlot(slot)) return
            main.post { this@SpiralPostsService.unmount(slot, generation) }
        }

        override fun reveal(slot: Int, generation: Long, reveal: Long, width: Int, height: Int) {
            val hasSize = width > 0 && height > 0
            if (!SpiralPostWire.isSlot(slot) || generation <= NONE || !hasSize) return
            main.post { this@SpiralPostsService.reveal(slot, generation, reveal, width, height) }
        }

        override fun touch(slot: Int, generation: Long, touch: SpiralPostTouch?) {
            if (!touchAdmission.arrives(slot, generation, touch)) return
            main.post { this@SpiralPostsService.touch(slot, generation, touch!!) }
        }

        override fun hover(slot: Int, generation: Long, hover: SpiralPostHover?) {
            if (!touchAdmission.hoverArrives(slot, generation, hover)) return
            main.post { this@SpiralPostsService.hover(slot, generation, hover!!) }
        }

        override fun blur(slot: Int, generation: Long) {
            if (!SpiralPostWire.isSlot(slot) || generation <= NONE) return
            main.post { slots[slot]?.takeIf { it.mounts.bound == generation }?.root?.dropKeyboard() }
        }

        override fun keyboard(slot: Int, generation: Long) {
            if (!SpiralPostWire.isSlot(slot) || generation <= NONE) return
            main.post {
                val root = slots[slot]?.takeIf { it.mounts.bound == generation && it.isVisible }?.root
                if (root == null) Timber.d("A post's keyboard stays shut: its slot shows another app, or none") else root.showKeyboard()
            }
        }

        override fun close(slot: Int) {
            if (!SpiralPostWire.isSlot(slot)) return
            main.post { this@SpiralPostsService.close(slot) }
        }
    }

    private fun greet(newClient: ISpiralPostsClient, policy: String) {
        clientDeath?.let { runCatchingExceptions { client?.asBinder()?.unlinkToDeath(it, 0) } }
        // A new main process starts from nothing: what the last one opened goes
        if (client != null && client?.asBinder() != newClient.asBinder()) releaseAll()
        val death = IBinder.DeathRecipient { main.post { mainDied() } }
        try {
            newClient.asBinder().linkToDeath(death, 0)
        } catch (ignored: RemoteException) {
            // Already dead: the same as its death notice
            mainDied()
            return
        }
        client = newClient
        clientDeath = death
        shellPolicy = policy
        report?.let { ready -> send { it.ready(ready) } }
    }

    /** Nothing here has a use without the main process; a profile's renderer outlives its WebView, so the process goes (I1b § 9). */
    private fun mainDied() {
        client = null
        releaseAll()
        stopSelf()
        main.postDelayed({ Process.killProcess(Process.myPid()) }, SELF_KILL_DELAY_MILLIS)
    }

    private fun send(call: (ISpiralPostsClient) -> Unit) {
        val target = client ?: return
        try {
            call(target)
        } catch (e: RemoteException) {
            Timber.w(e, "The main process didn't take a message from :posts")
        }
    }

    private fun open(index: Int, open: SpiralPostOpen) {
        if (!isLive) return
        val policy = shellPolicy ?: run {
            Timber.w("A slot asked to open before the main process said hello")
            return
        }
        val existing = slots[index]
        if (existing != null && existing.displayId == open.displayId && existing.hostToken == open.hostToken) {
            existing.scvh.relayout(open.width, open.height)
            existing.root.setBackgroundColor(open.ground)
            if (existing.isDark != open.isDark) {
                existing.isDark = open.isDark
                replaceWeb(existing, SpiralGoneReason.Restyled)
            }
            // The slot moves to another row (I3d): a row's SurfaceView releases its package when it leaves, so each row gets its own
            existing.scvh.surfacePackage?.let { surface -> send { it.surface(index, open.sequence, SpiralPostSurface(surface)) } }
            return
        }
        close(index)
        val display = getSystemService(DisplayManager::class.java).getDisplay(open.displayId) ?: return
        val displayContext = createDisplayContext(display)
        val scvh = SurfaceControlViewHost(displayContext, display, open.hostToken)
        // What the root reports names the mount bound in this slot when it happens, nothing once the slot closed or none is bound
        lateinit var slot: Slot
        val root = SpiralPostTouchRoot(
            displayContext,
            onClaim = { claim(slot, it) },
            onEditing = { editing(slot, it) },
            onField = { field(slot, it) },
            onKeyActivation = { keyActivated(slot) },
        )
        slot = Slot(index, scvh, root, open.displayId, open.hostToken, policy)
        slot.isDark = open.isDark
        // The row's ground under the page from the first frame: the kit draws no background, and below it the surface shows black
        root.setBackgroundColor(open.ground)
        slots[index] = slot
        attachWeb(slot)
        scvh.setView(root, open.width, open.height)
        val surface = scvh.surfacePackage ?: return
        send { it.surface(index, open.sequence, SpiralPostSurface(surface)) }
    }

    /**
     * A new WebView in [slot], in a Profile of its own (`spiral-post-<slot>-<n>`): a Profile keeps its renderer after its WebView, so a
     * WebView made in the last one's Profile could inherit a renderer that hung (seen in the corpus: every mount after a wedge failed).
     */
    private fun attachWeb(slot: Slot) {
        val profileName = "$PROFILE_PREFIX${Process.myPid()}-${slot.index}-${incarnations++}"
        SpiralPostWebHost.denyServiceWorkers(ProfileStore.getInstance().getOrCreateProfile(profileName))
        val web = SpiralPostWebHost(themed(slot.root.context, slot.isDark), profileName, assets, slot.shellPolicy, webListener)
        slot.web = web
        slot.isHung = false
        slot.root.page = web.view
        slot.shown.view = web.view as? SpiralPostWebView
        slot.root.addView(web.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (!slot.isVisible) web.view.onPause()
        // Every live renderer is watched, seen or not, mounted or not: a spin off screen or during a mount burns a core all the same
        slot.watchdog?.cancel()
        slot.watchdog = scope.launch { watch(slot, web) }
    }

    /** Its mount ends; a fresh WebView takes the slot. The main process hears [reason] and decides whether to mount again. */
    private fun replaceWeb(slot: Slot, reason: SpiralGoneReason) {
        // The bound mount, or the one still starting: either way the main process waits on it
        val generation = slot.mounts.bound.takeIf { it != NONE } ?: slot.mounts.newest.takeIf { slot.mountJob?.isActive == true } ?: NONE
        unbind(slot)
        renew(slot)
        send { it.gone(slot.index, generation, reason.code) }
    }

    /** A fresh WebView in [slot], the old one's renderer terminated: after a mount that failed, nothing of it may keep running. */
    private fun renew(slot: Slot) {
        retire(slot)
        attachWeb(slot)
    }

    /**
     * Out of its window and gone (W9 § 8.10): a renderer still running is terminated first, so a wedged one never outlives its WebView;
     * its Profile is deleted once nothing uses it.
     */
    private fun retire(slot: Slot) {
        val web = slot.web
        slot.watchdog?.cancel()
        slot.root.page = null
        slot.root.removeView(web.view)
        if (web.isAlive) {
            // WebView logs this ending as «Renderer process crash detected (code -1)»: it is ours, on purpose, not a crash. Never left to
            // `destroy()` alone: the renderer then outlives its WebView (measured on the emulator, API 37: a room's post renderers
            // still running, frozen, a minute after the room closed; plan «WebView renderer exits as a post leaves the screen»)
            Timber.i("A post's slot ${slot.index} let its page go: its renderer is terminated, which WebView logs next as a crash (code -1)")
            web.terminate()
        }
        web.destroy()
        deleteProfileLater(web.profileName, PROFILE_DELETE_TRIES)
    }

    private fun deleteProfileLater(name: String, tries: Int) {
        main.postDelayed({
            val deleted = runCatchingExceptions { ProfileStore.getInstance().deleteProfile(name) }.isSuccess
            if (!deleted && tries > 1) deleteProfileLater(name, tries - 1)
        }, PROFILE_DELETE_DELAY_MILLIS)
    }

    private val webListener = object : SpiralPostWebHost.Listener {
        override fun onRequest(host: SpiralPostWebHost, id: String, method: String, args: String) {
            val slot = slots.firstOrNull { it?.web === host } ?: return
            if (!SpiralPostWire.isMethod(method)) {
                host.reply(id, failure("rejected", SpiralPostWire.notGranted(method)))
                return
            }
            when (val decision = slot.mounts.request(id)) {
                SpiralPostMountState.Decision.Gone -> host.reply(id, failure("gone", "this app is no longer mounted"))
                SpiralPostMountState.Decision.Busy -> host.reply(id, failure("unavailable", "too many requests in flight"))
                is SpiralPostMountState.Decision.Forward -> send { it.request(slot.index, decision.generation, id, method, args) }
            }
        }

        override fun onGone(host: SpiralPostWebHost, reason: SpiralGoneReason) {
            val slot = slots.firstOrNull { it?.web === host } ?: return
            replaceWeb(slot, if (slot.isHung) SpiralGoneReason.Hung else reason)
        }

        /**
         * A screen reader acts on the page (TalkBack inside a live post): the reader reached it, so its page may move their focus a moment,
         * and an action that stands for a touch is told to the main process, which decides whether it counts. Never for a page not shown.
         */
        override fun onReaderAction(host: SpiralPostWebHost, action: Int, field: Rect?, isOnReaderFocus: Boolean) {
            val slot = slots.firstOrNull { it?.web === host } ?: return
            val generation = slot.mounts.bound
            val counts = SpiralPostTouchAdmission.readerAction(
                action = action,
                accessibility = getSystemService(AccessibilityManager::class.java),
                isOnReaderFocus = isOnReaderFocus,
                isLive = isLive,
                bound = generation,
                isShown = slot.isVisible,
                isHung = slot.isHung,
            )
            slot.root.readerActed(action, field, counts) { isField -> send { it.activated(slot.index, generation, isField) } }
        }

        /** The move came to nothing (the swipe out of the page): the reach it opened is taken back, so the page's focus() can't pull the reader back. */
        override fun onReaderMoveRefused(host: SpiralPostWebHost) {
            slots.firstOrNull { it?.web === host }?.root?.withdrawReach()
        }

        /** A screen reader's swipe landed on the page where the list hides it: the main process is asked to bring that place into sight. */
        override fun onReaderSight(host: SpiralPostWebHost, place: Rect) {
            val slot = slots.firstOrNull { it?.web === host } ?: return
            val generation = slot.mounts.bound
            // For the mount bound in the slot, shown and answering
            val isShown = slot.isVisible && !slot.isHung
            if (!isLive || generation == NONE || !isShown) return
            // In the slot's window, where the page sits in its root
            val view = host.view
            send { it.sight(slot.index, generation, place.left + view.left, place.top + view.top, place.right + view.left, place.bottom + view.top) }
        }
    }

    private fun setVisible(index: Int, visible: Boolean) {
        val slot = slots[index] ?: return
        slot.isVisible = visible
        // Out of sight, its page is no longer touched nor typed into
        if (!visible) slot.root.leave()
        // Never pauseTimers(): it stops every WebView of the process (W9 § 8.9)
        if (visible) slot.web.view.onResume() else slot.web.view.onPause()
    }

    private fun mount(index: Int, generation: Long, mount: SpiralPostMount, source: String?, document: String?) {
        val slot = slots[index]
        if (slot == null || !isLive) {
            send { it.mounted(index, generation, SpiralMountOutcome.NotReady.code, "") }
            return
        }
        if (!slot.mounts.accept(generation)) return
        // From here the old post's requests are answered `gone`
        unbind(slot)
        val refusal = refusal(mount, source, document)
        if (refusal != null) {
            send { it.mounted(index, generation, SpiralMountOutcome.Refused.code, refusal) }
            return
        }
        // Code written for a newer runtime must not run under this one (iOS corpus F6, decision 96). The main process decided it with the
        // SDK's mount verdict; this process loads no SDK, so this is the IPC input's guard, not a second rule
        if (!SpiralPostWire.isRuntime(mount.runtimeVersion)) {
            send { it.mounted(index, generation, SpiralMountOutcome.NeedsNewerApp.code, "") }
            return
        }
        slot.mountJob = scope.launch { start(slot, generation, mount, source!!, document!!) }
    }

    private fun refusal(mount: SpiralPostMount, source: String?, document: String?): String? = when {
        source == null -> "source"
        document == null -> "document"
        mount.policy.length !in 1..SpiralPostWire.MAX_POLICY_LENGTH -> "policy"
        !SpiralPostWire.isDigest(mount.digest) -> "digest"
        !SpiralPostWire.isLanguage(mount.language) -> "language"
        mount.instanceId.length !in 1..SpiralPostWire.MAX_ID_LENGTH -> "instance"
        mount.viewerId.length !in 1..MAX_USER_ID -> "viewer"
        mount.capabilities.any { !SpiralPostWire.isMethod(it) } -> "capabilities"
        !mount.textScale.isFinite() || mount.textScale <= 0f -> "text scale"
        else -> null
    }

    /**
     * The shell up, the old frame gone, then the new one: its requests are bound only after the shell answered `unmount`, so nothing
     * the old post sent can go out as the new post's (review H1). Any mount that doesn't paint takes its WebView with it.
     */
    private suspend fun start(slot: Slot, generation: Long, mount: SpiralPostMount, source: String, document: String) {
        var web = slot.web
        val isCurrent = { slot.mounts.newest == generation && web === slot.web }
        var dropped = web.awaitShell(SpiralPostDeadlines.SHELL_READY) && web.call("unmount", "{}", SpiralPostDeadlines.UNMOUNT) is CallResult.Ok
        if (!isCurrent()) return
        if (!dropped) {
            // The old post kept the shell from answering (a spin, say): a fresh WebView runs nothing, so the new post goes there
            renew(slot)
            web = slot.web
            dropped = web.awaitShell(SpiralPostDeadlines.SHELL_READY)
            if (!isCurrent()) return
        }
        if (!dropped) {
            send { it.mounted(slot.index, generation, SpiralMountOutcome.NotReady.code, "the shell didn't come up") }
            renew(slot)
            return
        }
        val documentUrl = web.bytes.register(generation, mount.digest, source, document, mount.policy)
        slot.mounts.bind(generation)
        slot.expose()
        val (outcome, detail) = when (val result = web.call("mount", shellMountRequest(mount, documentUrl), SpiralPostDeadlines.MOUNT)) {
            is CallResult.Ok -> SpiralMountOutcome.Painted to ""
            is CallResult.Failed -> if (result.error.contains(ABANDONED)) {
                SpiralMountOutcome.Abandoned to ""
            } else {
                SpiralMountOutcome.Failed to result.error
            }
            // A lost answer is not a failed mount: the shell knows what it runs
            null -> if (runs(web, mount.instanceId)) SpiralMountOutcome.Painted to "" else SpiralMountOutcome.TimedOut to ""
        }
        if (!isCurrent()) return
        send { it.mounted(slot.index, generation, outcome.code, detail) }
        if (outcome == SpiralMountOutcome.Painted) {
            // It drew for the main process, which lifts its cover now: from here a screen reader may see it
            slot.drawn = generation
        } else {
            unbind(slot)
            web.bytes.unregister(generation)
            if (outcome != SpiralMountOutcome.Abandoned) renew(slot)
        }
    }

    private suspend fun runs(web: SpiralPostWebHost, instanceId: String): Boolean {
        val status = web.call("status", "{}", SpiralPostDeadlines.STATUS) as? CallResult.Ok ?: return false
        val json = runCatchingExceptions { Json.parseToJsonElement(status.value) as? JsonObject }.getOrNull() ?: return false
        return (json["mounted"] as? JsonPrimitive)?.booleanOrNull == true && (json["instanceId"] as? JsonPrimitive)?.content == instanceId
    }

    /** A renderer that stops answering for [HUNG_AFTER] is terminated; one with a long frame isn't hung, so it gets that long. */
    private suspend fun watch(slot: Slot, web: SpiralPostWebHost) {
        var hung = false
        while (!hung && web === slot.web && web.isAlive) {
            delay(WATCH_EVERY)
            // While a mount starts, its own deadlines decide: a slow post isn't a hung one, and a spinning old one is the start's to
            // replace. Asked again after the ping, which may have begun before the mount arrived
            val answered = slot.mountJob?.isActive == true || web.ping(HUNG_AFTER)
            val startedMeanwhile = slot.mountJob?.isActive == true
            hung = !answered && !startedMeanwhile && web === slot.web && web.isAlive
        }
        if (!hung) return
        Timber.w("A post stopped answering: its renderer is terminated")
        slot.isHung = true
        if (!web.terminate()) replaceWeb(slot, SpiralGoneReason.Hung)
    }

    /**
     * A touch the main process forwarded (AD68 (1)): dispatched into the slot's window only while that mount is the bound one and its page
     * is shown, so no touch reaches a post that stopped, another post in the slot, or a page paused out of sight.
     */
    private fun touch(index: Int, generation: Long, touch: SpiralPostTouch) {
        val slot = slots[index] ?: return
        if (!SpiralPostTouchAdmission.dispatches(isLive, generation, slot.mounts.bound, slot.isVisible, slot.isHung)) return
        val event = touch.toMotionEvent()
        try {
            slot.root.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    /** A screen reader's exploring finger (TalkBack inside a live post): only where a touch would go, and never counted as one. */
    private fun hover(index: Int, generation: Long, hover: SpiralPostHover) {
        val slot = slots[index] ?: return
        if (!SpiralPostTouchAdmission.dispatches(isLive, generation, slot.mounts.bound, slot.isVisible, slot.isHung)) return
        val event = hover.toMotionEvent()
        try {
            slot.root.hover(event)
        } finally {
            event.recycle()
        }
    }

    private fun claim(slot: Slot, downTime: Long) {
        val generation = slot.mounts.bound.takeIf { it != NONE && slots[slot.index] === slot } ?: return
        send { it.claim(slot.index, generation, downTime) }
    }

    private fun editing(slot: Slot, editing: Boolean) {
        val generation = slot.mounts.bound.takeIf { it != NONE && slots[slot.index] === slot } ?: return
        send { it.editing(slot.index, generation, editing) }
    }

    /**
     * A hardware key activated what the page focuses (its window has the keys): told to the main process as an activation, which counts it
     * as the reader's touch while the post's window has the input there. Only for the mount bound in the slot, shown and answering.
     */
    private fun keyActivated(slot: Slot) {
        val generation = slot.mounts.bound
        if (!SpiralPostTouchAdmission.keyActivates(isLive, generation, slots[slot.index] === slot, slot.isVisible, slot.isHung)) return
        send { it.activated(slot.index, generation, false) }
    }

    private fun field(slot: Slot, field: SpiralPostField) {
        val generation = slot.mounts.bound.takeIf { it != NONE && slots[slot.index] === slot } ?: return
        send { it.field(slot.index, generation, field.left, field.top, field.right, field.bottom) }
    }

    private fun reply(index: Int, generation: Long, id: String, payload: String) {
        val slot = slots[index] ?: return
        if (slot.mounts.reply(generation, id)) slot.web.reply(id, payload)
    }

    private fun push(index: Int, generation: Long, message: String) {
        val slot = slots[index] ?: return
        if (slot.mounts.bound != generation || generation == NONE) return
        val web = slot.web
        scope.launch { web.call("push", message, PUSH_DEADLINE) }
    }

    private fun unmount(index: Int, generation: Long) {
        val slot = slots[index] ?: return
        // The bound mount, or the one still starting (the shell may already be mounting it): either is ended here
        val isStarting = slot.mounts.newest == generation && slot.mountJob?.isActive == true
        val wasBound = slot.mounts.bound == generation
        if (generation == NONE || !wasBound && !isStarting) return
        unbind(slot)
        val web = slot.web
        web.bytes.unregister(generation)
        // A start cancelled before it bound mounted nothing: the shell has nothing of it to drop, and a shell not up yet is no wedge
        if (!wasBound || !web.isShellUp) return
        scope.launch {
            val answered = web.call("unmount", "{}", SpiralPostDeadlines.UNMOUNT) is CallResult.Ok
            // Didn't unmount in time: destroyed, never reused (W9 § 4.5.10). A newer mount that is starting meanwhile owns the slot, and
            // its start makes the WebView fresh itself when the shell can't answer; nothing is reported, the main process let this one go
            val ownsTheSlot = web === slot.web && slot.mountJob?.isActive != true
            if (!answered && ownsTheSlot && web.isAlive) renew(slot)
        }
    }

    /**
     * A kept app back in a row (W9 § 4.5.1, § 8.9, iOS `waitForLayout`): the shell's page is asked to reach the row's size, for at most
     * [SpiralPostDeadlines.LAYOUT_BUDGET], then to draw twice. Any answer is a page that draws; none in [SpiralPostDeadlines.PAINT] is a
     * silent app, which the main process replaces. The main process decides; this only measures.
     */
    private fun reveal(index: Int, generation: Long, reveal: Long, width: Int, height: Int) {
        val slot = slots[index]
        if (slot == null || slot.mounts.bound != generation) {
            send { it.revealed(index, generation, reveal, SpiralRevealOutcome.NotMounted.code) }
            return
        }
        val web = slot.web
        // The page's size is in CSS pixels; the row's in the display's
        val density = slot.root.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
        val args = buildJsonObject {
            put("width", width / density)
            put("height", height / density)
            put("budget", SpiralPostDeadlines.LAYOUT_BUDGET.inWholeMilliseconds)
        }
        scope.launch {
            val answered = web.call("layout", args.toString(), SpiralPostDeadlines.PAINT) != null
            val outcome = when {
                web !== slot.web || slots[index] !== slot || slot.mounts.bound != generation -> SpiralRevealOutcome.NotMounted
                answered -> SpiralRevealOutcome.Drawn
                else -> SpiralRevealOutcome.Silent
            }
            if (outcome == SpiralRevealOutcome.Drawn) {
                slot.drawn = generation
            }
            send { it.revealed(index, generation, reveal, outcome.code) }
        }
    }

    /** Ends what is bound here: the page's requests are answered `gone` from now on, those waiting at once. */
    private fun unbind(slot: Slot) {
        // Before the mount is let go, so the page's keyboard is said to go as the bound mount's
        slot.root.leave()
        slot.mountJob?.cancel()
        val gone = failure("gone", "this app is no longer mounted")
        slot.mounts.unbind().forEach { slot.web.reply(it, gone) }
        slot.expose()
    }

    private fun close(index: Int) {
        val slot = slots[index] ?: return
        // Unbound while still the slot's, so what its page held is said to go as the bound mount's
        unbind(slot)
        slots[index] = null
        retire(slot)
        slot.scvh.release()
    }

    private fun releaseAll() {
        for (index in slots.indices) close(index)
    }

    companion object {
        const val PROFILE_PREFIX = "spiral-post-"

        /**
         * What the shell's `mount` is given for [mount], its document at [documentUrl]: the post's title among it when it has one, which
         * the shell names its page by, so a screen reader reads the post's root as the post; none, no key.
         */
        internal fun shellMountRequest(mount: SpiralPostMount, documentUrl: String): String = buildJsonObject {
            put("instanceId", mount.instanceId)
            put("documentUrl", documentUrl)
            put("capabilities", JsonArray(mount.capabilities.map(::JsonPrimitive)))
            put("runtimeVersion", mount.runtimeVersion)
            put("viewerId", mount.viewerId)
            put("language", mount.language)
            put("textScale", mount.textScale)
            if (mount.title.isNotEmpty()) put("title", mount.title)
        }.toString()
        const val NONE = SpiralPostMountState.NONE

        // Per process, across the service's lives: every WebView a Profile name never used before
        private var incarnations = 0
        private const val ABANDONED = "spiral-mount-abandoned"
        private const val SELF_KILL_DELAY_MILLIS = 300L
        private const val PROFILE_DELETE_DELAY_MILLIS = 2_000L
        private const val PROFILE_DELETE_TRIES = 5
        private const val MAX_USER_ID = 255

        // W9 § 4.2; the start's are SpiralPostDeadlines, which the main process waits on too
        private val PUSH_DEADLINE = 2.seconds
        private val WATCH_EVERY = 1.seconds
        private val HUNG_AFTER = 5_000.milliseconds

        private fun failure(code: String, message: String) = buildJsonObject {
            put("ok", false)
            put("code", code)
            put("message", message)
        }.toString()

        /** The WebView's context in the slot's theme: the shell's `prefers-color-scheme` follows it (I1b § 3.2). */
        fun themed(base: Context, isDark: Boolean): Context {
            val configuration = Configuration(base.resources.configuration)
            val night = if (isDark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            configuration.uiMode = configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or night
            return ContextThemeWrapper(base.createConfigurationContext(configuration), android.R.style.Theme_DeviceDefault_DayNight)
        }
    }
}
