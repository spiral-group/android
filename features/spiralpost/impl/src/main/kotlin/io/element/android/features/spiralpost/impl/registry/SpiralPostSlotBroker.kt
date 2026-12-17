/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.registry

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.IBinder
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralpost.host.client.SpiralPostsConnection
import io.element.android.features.spiralpost.host.client.SpiralPostsRelay
import io.element.android.features.spiralpost.host.ipc.SpiralGoneReason
import io.element.android.features.spiralpost.host.ipc.SpiralMountOutcome
import io.element.android.features.spiralpost.host.ipc.SpiralPostHover
import io.element.android.features.spiralpost.host.ipc.SpiralPostOpen
import io.element.android.features.spiralpost.host.ipc.SpiralPostSurface
import io.element.android.features.spiralpost.host.ipc.SpiralPostTouch
import io.element.android.features.spiralpost.host.ipc.SpiralPostWire
import io.element.android.features.spiralpost.host.ipc.SpiralRevealOutcome
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.spiralrules.posts.SpiralPostLive
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * `:posts`' slots, lent to timelines (W9 § 8.3, § 8.7). The phone has one budget of live posts, [maxLive], whichever timelines are open: a
 * room and a thread opened from it share it. Each timeline's registry numbers its own slots from 0; a slot is lent a slot of `:posts`
 * when it opens and gives it back when it closes, and what `:posts` says of a slot (its surface, its app gone) reaches only its borrower.
 * Everything here runs on the main thread ([AppCoroutineScope] is the main scope).
 *
 * @param relay `:posts`' relay.
 * @param connect binds `:posts` for one more user.
 * @param disconnect lets one user of `:posts` go.
 * @param retry binds `:posts` again now, after a failure a moment may cure (the reader's Retry).
 * @param budget the phone's budget of live posts (W9 § 8.7), shared by every open timeline.
 * @param scope where `:posts`' word is passed on: the main scope.
 */
class SpiralPostSlotBroker(
    private val relay: SpiralPostsRelay,
    private val connect: () -> Unit,
    private val disconnect: () -> Unit,
    private val retry: () -> Unit,
    budget: Int,
    scope: CoroutineScope,
) {
    /** [since]: the sequence of the lease's first open; `:posts`' word about the slot from before it was another borrower's. */
    private class Lease(val borrower: Borrower, val local: Int, var since: Long = Long.MAX_VALUE)

    /** The phone's budget of live posts, at most `:posts`' slots. */
    val maxLive: Int = budget.coerceIn(1, SpiralPostWire.MAX_SLOTS)

    private val leases = arrayOfNulls<Lease>(maxLive)

    init {
        scope.launch {
            relay.gone.collect { gone ->
                val lease = leases.getOrNull(gone.slot) ?: return@collect
                // Said of the slot while another timeline held it, and queued while it was closed and lent again: not this app's
                if (gone.openSequence < lease.since) return@collect
                // `:posts` forgot the window: the slot is nobody's
                if (gone.reason == SpiralGoneReason.ProcessDied) lease.borrower.forget(lease.local)
                lease.borrower.goneEvents.trySend(lease.local to gone.reason)
            }
        }
        for (slot in 0 until maxLive) {
            scope.launch { relay.surface(slot).collect { surface -> leases[slot]?.let { it.borrower.surfaces[it.local].value = surface } } }
        }
        // The relay checked it against the slot's bound mount, which only its borrower mounts
        scope.launch {
            relay.inputs.collect { input ->
                val lease = leases.getOrNull(input.slot) ?: return@collect
                val local = when (input) {
                    is SpiralPostsRelay.Input.Claim -> input.copy(slot = lease.local)
                    is SpiralPostsRelay.Input.Keyboard -> input.copy(slot = lease.local)
                    is SpiralPostsRelay.Input.Field -> input.copy(slot = lease.local)
                    is SpiralPostsRelay.Input.Activated -> input.copy(slot = lease.local)
                    is SpiralPostsRelay.Input.Sight -> input.copy(slot = lease.local)
                }
                lease.borrower.inputEvents.trySend(local)
            }
        }
    }

    /** A timeline's own numbering of the slots it borrows. */
    fun borrow(): SpiralPostSlots = Borrower()

    private inner class Borrower : SpiralPostSlots {
        private val globalOf = IntArray(maxLive) { NONE }
        val surfaces = Array(maxLive) { MutableStateFlow<Any?>(null) }
        val goneEvents = Channel<Pair<Int, SpiralGoneReason>>(Channel.UNLIMITED)

        // As the relay's: about now, so an old one goes under a flood
        val inputEvents = Channel<SpiralPostsRelay.Input>(SpiralPostWire.MAX_SLOTS * 4, BufferOverflow.DROP_OLDEST)

        override val state: StateFlow<SpiralPostsRelay.State> get() = relay.state
        override val gone: Flow<Pair<Int, SpiralGoneReason>> = goneEvents.receiveAsFlow()
        override val inputs: Flow<SpiralPostsRelay.Input> = inputEvents.receiveAsFlow()

        override fun surface(slot: Int): StateFlow<Any?> = surfaces[slot]

        override fun connect() = this@SpiralPostSlotBroker.connect()

        override fun retry() = this@SpiralPostSlotBroker.retry()

        override fun disconnect() {
            for (slot in 0 until maxLive) close(slot)
            this@SpiralPostSlotBroker.disconnect()
        }

        override fun canOpen() = leases.any { it == null }

        override fun open(slot: Int, window: SpiralPostWindow): Boolean {
            val hostToken = window.hostToken
            if (hostToken != null && hostToken !is IBinder) {
                // A row's window without its SurfaceView's token is a bug here, not a phone's state: said loudly, the post stays its card
                Timber.e("A post's row gave a host token of the wrong type: ${hostToken.javaClass.name}")
                return false
            }
            var global = globalOf[slot]
            val lease = if (global == NONE) {
                global = leases.indexOfFirst { it == null }.takeIf { it >= 0 } ?: return false
                globalOf[slot] = global
                Lease(this, slot).also { leases[global] = it }
            } else {
                leases[global]
            }
            val sequence = relay.open(global, SpiralPostOpen(window.displayId, window.width, window.height, window.isDark, hostToken, window.ground))
            if (lease != null && lease.since == Long.MAX_VALUE) lease.since = sequence
            return true
        }

        override fun resize(slot: Int, width: Int, height: Int) {
            globalOf[slot].takeIf { it != NONE }?.let { relay.resize(it, width, height) }
        }

        override fun setVisible(slot: Int, visible: Boolean) {
            globalOf[slot].takeIf { it != NONE }?.let { relay.setVisible(it, visible) }
        }

        override fun setViewport(slot: Int, isExpanded: Boolean, textScale: Float) {
            globalOf[slot].takeIf { it != NONE }?.let { relay.setViewport(it, isExpanded, textScale) }
        }

        override fun setShown(slot: Int, shown: IntRange?) {
            globalOf[slot].takeIf { it != NONE }?.let { relay.setShown(it, shown) }
        }

        override suspend fun mount(slot: Int, binding: SpiralPostsRelay.Binding): SpiralMountOutcome {
            val global = globalOf[slot].takeIf { it != NONE } ?: return SpiralMountOutcome.NotReady
            return relay.mount(global, binding)
        }

        override suspend fun reveal(slot: Int, width: Int, height: Int): SpiralRevealOutcome {
            val global = globalOf[slot].takeIf { it != NONE } ?: return SpiralRevealOutcome.NotMounted
            return relay.reveal(global, width, height)
        }

        override fun touch(slot: Int, touch: SpiralPostTouch): Boolean {
            val global = globalOf[slot].takeIf { it != NONE } ?: return false
            return relay.touch(global, touch)
        }

        override fun hover(slot: Int, hover: SpiralPostHover): Boolean {
            val global = globalOf[slot].takeIf { it != NONE } ?: return false
            return relay.hover(global, hover)
        }

        override fun blur(slot: Int) {
            globalOf[slot].takeIf { it != NONE }?.let { relay.blur(it) }
        }

        override fun keyboard(slot: Int) {
            globalOf[slot].takeIf { it != NONE }?.let { relay.keyboard(it) }
        }

        override fun discard(surface: Any) {
            if (Build.VERSION.SDK_INT >= SpiralPostPlay.MIN_SDK) (surface as? SpiralPostSurface)?.surfacePackage?.release()
        }

        override fun unmount(slot: Int) {
            globalOf[slot].takeIf { it != NONE }?.let { relay.unmount(it) }
        }

        override fun close(slot: Int) {
            val global = globalOf[slot].takeIf { it != NONE } ?: return
            relay.close(global)
            forget(slot)
        }

        /** Stand-in pictures need `:posts` to draw its own window into one: not built yet, so a post away shows its card. */
        override suspend fun picture(slot: Int, maxWidth: Int): Any? = null

        fun forget(slot: Int) {
            val global = globalOf[slot].takeIf { it != NONE } ?: return
            globalOf[slot] = NONE
            if (leases[global]?.borrower === this) leases[global] = null
            surfaces[slot].value = null
        }
    }

    private companion object {
        const val NONE = -1
    }
}

@BindingContainer
@ContributesTo(AppScope::class)
object SpiralPostSlotBrokerBindingContainer {
    @Provides
    @SingleIn(AppScope::class)
    fun providesSpiralPostSlotBroker(
        connection: SpiralPostsConnection,
        @ApplicationContext context: Context,
        @AppCoroutineScope scope: CoroutineScope,
    ): SpiralPostSlotBroker = SpiralPostSlotBroker(connection.relay, connection::connect, connection::disconnect, connection::retryNow, budget(context), scope)

    /** From the phone's memory (W9 § 8.7): its advertised size from Android 14, else what it reports. */
    private fun budget(context: Context): Int {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return 1
        val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        val advertised = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) info.advertisedMem else null
        return SpiralPostLive.maxLive(manager.isLowRamDevice, advertised, info.totalMem).also {
            Timber.d("Live posts at once on this phone: $it")
        }
    }
}
