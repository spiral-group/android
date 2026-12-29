/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.client

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.os.RemoteException
import androidx.annotation.RequiresApi
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralpost.host.ipc.ISpiralPostsClient
import io.element.android.features.spiralpost.host.ipc.ISpiralPostsService
import io.element.android.features.spiralpost.host.ipc.SpiralPostHover
import io.element.android.features.spiralpost.host.ipc.SpiralPostMount
import io.element.android.features.spiralpost.host.ipc.SpiralPostOpen
import io.element.android.features.spiralpost.host.ipc.SpiralPostOrigins
import io.element.android.features.spiralpost.host.ipc.SpiralPostSurface
import io.element.android.features.spiralpost.host.ipc.SpiralPostText
import io.element.android.features.spiralpost.host.ipc.SpiralPostTouch
import io.element.android.features.spiralpost.host.ipc.SpiralPostsReady
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.spiral.posts.SpiralBridgeCode
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostBridge
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds

/**
 * The main process's connection to `:posts` (W9 § 8, I1b § 11–12): a bound, unexported service; a typed AIDL contract each way; the
 * [relay] that checks what comes back. Bound while a timeline with posts is open ([connect], [disconnect]); the system restarts `:posts`
 * if it dies while bound, and the relay tells every slot's owner it lost its app. Loads no WebView code here: the service class is only
 * named in an intent, by its name.
 */
@SingleIn(AppScope::class)
@Inject
class SpiralPostsConnection(
    @ApplicationContext private val context: Context,
    @AppCoroutineScope scope: CoroutineScope,
    private val bridge: SpiralPostBridge,
    dispatchers: CoroutineDispatchers,
) {
    @Volatile
    private var service: ISpiralPostsService? = null

    // Under this object's lock
    private val bindings = SpiralPostsBindings(bind = ::bind, unbind = ::unbind)

    // The document and both policies are the SDK's, written here: `:posts` loads no SDK
    val relay = SpiralPostsRelay(
        scope = scope,
        sink = { if (Build.VERSION.SDK_INT >= SpiralPostPlay.MIN_SDK) service?.let(::BinderSink) else null },
        documents = { source, isCompiled, origin -> bridge.artifactDocument(source, isCompiled, origin, SpiralPostOrigins.SHELL_ORIGIN) },
        computation = dispatchers.computation,
        unanswered = { bridge.failure(SpiralBridgeCode.Unavailable, "this request could not be answered") },
    )

    // A failure a moment may cure binds `:posts` again, backed off (I3d)
    // A bind, or a restart of a killed `:posts`, that never answers is a transient failure after a bound, retried as the others are
    private val retry = SpiralPostsRetry(scope, relay.connectTimeouts(CONNECT_BOUND)) { synchronized(this) { bindings.rebind() } }

    /** Binds `:posts` (for the first user); posts can't run below Android 14 ([SpiralPostPlay.MIN_SDK]), so there it stays off. */
    @Synchronized
    fun connect() {
        if (Build.VERSION.SDK_INT >= SpiralPostPlay.MIN_SDK) bindings.connect()
    }

    @Synchronized
    fun disconnect() {
        if (Build.VERSION.SDK_INT < SpiralPostPlay.MIN_SDK) return
        bindings.disconnect()
        if (!bindings.isBound) retry.reset()
    }

    /** The app came to the foreground or left it: a retry of a transient failure waits for the foreground (I3d review, 2026-12-05). */
    fun setForeground(foreground: Boolean) = retry.setForeground(foreground)

    /** The reader asked a post to try again (Retry): `:posts` is bound again now if it failed for a reason a moment may cure. */
    fun retryNow() {
        if (retry.now()) Timber.i("Posts are bound again at the reader's Retry")
    }

    /**
     * The WebView package is now [webViewVersion]: a `:posts` that refused another version's WebView is made anew to judge this one. Its
     * refusal came before WebView loaded, so the update didn't kill it, and it would keep saying no until the app's process ended.
     */
    @Synchronized
    fun onWebViewVersion(webViewVersion: String) {
        val state = relay.state.value as? SpiralPostsRelay.State.NotLive ?: return
        if (!state.isWebViewRefused || state.webViewVersion == webViewVersion || !bindings.isBound) return
        Timber.i("The WebView changed since :posts refused it: :posts judges it again")
        bindings.rebind()
    }

    // Under this object's lock
    private fun bind() {
        relay.setConnecting()
        val bound = context.bindService(Intent().setClassName(context, SERVICE_CLASS), connection, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
        // The system may refuse a bind for a moment (the package being updated, say): tried again, not «this phone can't play»
        if (!bound) {
            verdict(
                SpiralPostsReady(isLive = false, why = "the posts service couldn't be bound", webViewVersion = "", isWebViewRefused = false, isTransient = true)
            )
        }
    }

    private fun verdict(ready: SpiralPostsReady) {
        relay.onReady(ready)
        retry.onVerdict(ready)
    }

    // Under this object's lock
    private fun unbind() {
        service = null
        runCatchingExceptions { context.unbindService(connection) }
        relay.onDisconnected()
    }

    /** Whether `:posts` came up live; waits for its verdict. */
    suspend fun awaitLive(): Boolean =
        relay.state.first { it is SpiralPostsRelay.State.Live || it is SpiralPostsRelay.State.NotLive } is SpiralPostsRelay.State.Live

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val remote = ISpiralPostsService.Stub.asInterface(binder ?: return)
            service = remote
            try {
                remote.hello(client, bridge.shellPolicy(SpiralPostOrigins.SHELL_ORIGIN))
            } catch (e: RemoteException) {
                Timber.w(e, "The posts service went away at once")
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            // :posts died; the system brings it back while the binding stands, and onServiceConnected says hello again
            service = null
            relay.onProcessDied()
        }

        override fun onBindingDied(name: ComponentName?) {
            // Every user keeps its count: a room and its thread both still use `:posts`
            synchronized(this@SpiralPostsConnection) { bindings.bindingDied() }
        }
    }

    private val client = object : ISpiralPostsClient.Stub() {
        override fun ready(ready: SpiralPostsReady?) {
            verdict(ready ?: return)
        }

        override fun surface(slot: Int, sequence: Long, surface: SpiralPostSurface?) {
            relay.onSurface(slot, sequence, surface ?: return)
        }

        override fun mounted(slot: Int, generation: Long, outcome: Int, detail: String?) {
            if (!detail.isNullOrEmpty()) Timber.d("A post's mount ended with $outcome")
            relay.onMounted(slot, generation, outcome)
        }

        override fun request(slot: Int, generation: Long, requestId: String?, method: String?, args: String?) =
            relay.onRequest(slot, generation, requestId, method, args)

        override fun gone(slot: Int, generation: Long, reason: Int) = relay.onGone(slot, generation, reason)

        override fun revealed(slot: Int, generation: Long, reveal: Long, outcome: Int) = relay.onRevealed(slot, generation, reveal, outcome)

        override fun claim(slot: Int, generation: Long, downTime: Long) = relay.onClaim(slot, generation, downTime)

        override fun editing(slot: Int, generation: Long, editing: Boolean) = relay.onEditing(slot, generation, editing)

        override fun field(slot: Int, generation: Long, left: Int, top: Int, right: Int, bottom: Int) =
            relay.onField(slot, generation, left, top, right, bottom)

        override fun activated(slot: Int, generation: Long, field: Boolean) = relay.onActivated(slot, generation, field)

        override fun sight(slot: Int, generation: Long, left: Int, top: Int, right: Int, bottom: Int) =
            relay.onSight(slot, generation, left, top, right, bottom)
    }

    /** The relay's calls as Binder transactions; a dead `:posts` is the disconnect's to report, not each call's. */
    @RequiresApi(SpiralPostPlay.MIN_SDK)
    private class BinderSink(private val remote: ISpiralPostsService) : SpiralPostsSink {
        private inline fun call(block: () -> Unit) {
            try {
                block()
            } catch (e: RemoteException) {
                Timber.w(e, "A call to :posts failed")
            }
        }

        override fun open(slot: Int, open: SpiralPostOpen) = call { remote.open(slot, open) }

        override fun resize(slot: Int, width: Int, height: Int) = call { remote.resize(slot, width, height) }

        override fun setVisible(slot: Int, visible: Boolean) = call { remote.setVisible(slot, visible) }

        override fun shown(slot: Int, top: Int, bottom: Int) = call { remote.shown(slot, top, bottom) }

        /** A mount's source and document, in shared memory when large. */
        private class Texts(override val mount: SpiralPostsSink.Mount, val source: SpiralPostText, val document: SpiralPostText) : SpiralPostsSink.Prepared {
            override fun close() {
                source.close()
                document.close()
            }
        }

        override fun prepare(mount: SpiralPostsSink.Mount): SpiralPostsSink.Prepared {
            val source = SpiralPostText.of(mount.source)
            // The document didn't fit in memory: the source's region isn't left behind
            return runCatchingExceptions { Texts(mount, source, SpiralPostText.of(mount.document)) }.onFailure { source.close() }.getOrThrow()
        }

        override fun mount(slot: Int, generation: Long, prepared: SpiralPostsSink.Prepared) {
            val texts = prepared as Texts
            val mount = texts.mount
            call {
                remote.mount(
                    slot,
                    generation,
                    SpiralPostMount(
                        instanceId = mount.instanceId,
                        digest = mount.digest,
                        isCompiled = mount.isCompiled,
                        source = texts.source,
                        document = texts.document,
                        policy = mount.policy,
                        capabilities = mount.capabilities,
                        runtimeVersion = mount.runtimeVersion,
                        viewerId = mount.viewerId,
                        language = mount.language,
                        textScale = mount.textScale,
                        title = mount.title,
                    ),
                )
            }
        }

        override fun reply(slot: Int, generation: Long, requestId: String, payload: String) = text(payload) { remote.reply(slot, generation, requestId, it) }

        override fun push(slot: Int, generation: Long, message: String) = text(message) { remote.push(slot, generation, it) }

        override fun unmount(slot: Int, generation: Long) = call { remote.unmount(slot, generation) }

        override fun reveal(slot: Int, generation: Long, reveal: Long, width: Int, height: Int) = call {
            remote.reveal(slot, generation, reveal, width, height)
        }

        override fun touch(slot: Int, generation: Long, touch: SpiralPostTouch) = call { remote.touch(slot, generation, touch) }

        override fun hover(slot: Int, generation: Long, hover: SpiralPostHover) = call { remote.hover(slot, generation, hover) }

        override fun blur(slot: Int, generation: Long) = call { remote.blur(slot, generation) }

        override fun keyboard(slot: Int, generation: Long) = call { remote.keyboard(slot, generation) }

        override fun close(slot: Int) = call { remote.close(slot) }

        private inline fun text(value: String, send: (SpiralPostText) -> Unit) {
            val text = SpiralPostText.of(value)
            try {
                call { send(text) }
            } finally {
                text.close()
            }
        }
    }

    companion object {
        /**
         * How long `:posts` may take to answer a bind or come back after it died: its start (the filter, the gate, WebView's first load)
         * takes about a second, more on a slow phone; the system's restart of a service killed again and again is backed off longer.
         */
        val CONNECT_BOUND = 30.seconds

        /** Named, not referenced: nothing of `:posts`' code, WebView's least of all, is loaded in this process (I1b § 11). */
        const val SERVICE_CLASS = "io.element.android.features.spiralpost.host.process.SpiralPostsService"

        /** The phone's text size for a post (W9 § 8.8): `fontScale` with `textZoom` 100, held to the range the kit takes. */
        fun textScale(configuration: Configuration): Float = configuration.fontScale.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.5f, 3.5f) ?: 1f
    }
}
