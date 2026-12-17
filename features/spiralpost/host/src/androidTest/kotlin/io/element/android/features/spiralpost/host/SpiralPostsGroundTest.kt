/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.view.SurfaceView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.host.client.SpiralPostsConnection
import io.element.android.features.spiralpost.host.ipc.ISpiralPostsClient
import io.element.android.features.spiralpost.host.ipc.ISpiralPostsService
import io.element.android.features.spiralpost.host.ipc.SpiralPostOpen
import io.element.android.features.spiralpost.host.ipc.SpiralPostOrigins
import io.element.android.features.spiralpost.host.ipc.SpiralPostSurface
import io.element.android.features.spiralpost.host.ipc.SpiralPostsReady
import io.element.android.libraries.matrix.impl.spiral.posts.RustSpiralPostBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds

/**
 * `:posts` paints the row's ground under a post's page (the kit draws no background), on the slot's first frame and again when the row
 * opens the slot with another ground. Unpainted, the page shows the black of the surface below its window: a poll's dark text on black.
 */
@RunWith(AndroidJUnit4::class)
class SpiralPostsGroundTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val ready = CompletableDeferred<SpiralPostsReady>()
    private val surfaces = CopyOnWriteArrayList<Pair<Long, SpiralPostSurface>>()
    @Volatile private var service: ISpiralPostsService? = null

    // Unbound only if bound: a failure before the bind must stay the test's own, not `Service not registered`
    private var isBound = false

    private val client = object : ISpiralPostsClient.Stub() {
        override fun ready(ready: SpiralPostsReady?) {
            ready?.let(this@SpiralPostsGroundTest.ready::complete)
        }

        override fun surface(slot: Int, sequence: Long, surface: SpiralPostSurface?) {
            surface?.let { surfaces += sequence to it }
        }

        override fun mounted(slot: Int, generation: Long, outcome: Int, detail: String?) = Unit

        override fun request(slot: Int, generation: Long, requestId: String?, method: String?, args: String?) = Unit

        override fun gone(slot: Int, generation: Long, reason: Int) = Unit

        override fun revealed(slot: Int, generation: Long, reveal: Long, outcome: Int) = Unit

        override fun claim(slot: Int, generation: Long, downTime: Long) = Unit

        override fun editing(slot: Int, generation: Long, editing: Boolean) = Unit

        override fun field(slot: Int, generation: Long, left: Int, top: Int, right: Int, bottom: Int) = Unit

        override fun activated(slot: Int, generation: Long, field: Boolean) = Unit

        override fun sight(slot: Int, generation: Long, left: Int, top: Int, right: Int, bottom: Int) = Unit
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            // Known before hello: its answer, ready(), comes on a binder thread and may beat this assignment (both calls are oneway)
            val posts = ISpiralPostsService.Stub.asInterface(binder)
            service = posts
            posts.hello(client, RustSpiralPostBridge().shellPolicy(SpiralPostOrigins.SHELL_ORIGIN))
        }

        override fun onServiceDisconnected(name: ComponentName?) = Unit
    }

    @After
    fun tearDown() {
        if (isBound) context.unbindService(connection)
    }

    @Test
    fun theSlotPaintsTheRowsGroundOnItsFirstFrameAndAgainWhenTheGroundChanges() = runBlocking {
        ActivityScenario.launch(SpiralPostsGroundActivity::class.java).use { scenario ->
            lateinit var view: SurfaceView
            scenario.onActivity { view = it.surface }
            withTimeout(10.seconds) { while (!onMain { view.isAttachedToWindow && view.width > 0 && hostToken(view) != null }) delay(50) }
            isBound = context.bindService(Intent().setClassName(context, SpiralPostsConnection.SERVICE_CLASS), connection, Context.BIND_AUTO_CREATE)
            assertThat(withTimeout(20.seconds) { ready.await() }.isLive).isTrue()
            val posts = checkNotNull(service)

            show(scenario, view, posts, ground = MAGENTA, sequence = 1)
            assertThat(seenAt(view, MAGENTA)).isEqualTo(MAGENTA.hex())

            // The same window, another ground (the app went dark): the slot keeps its WebView and repaints under it
            show(scenario, view, posts, ground = CYAN, sequence = 2)
            assertThat(seenAt(view, CYAN)).isEqualTo(CYAN.hex())
        }
    }

    private suspend fun show(
        scenario: ActivityScenario<SpiralPostsGroundActivity>,
        view: SurfaceView,
        posts: ISpiralPostsService,
        ground: Int,
        sequence: Long,
    ) {
        val open = onMain { SpiralPostOpen(view.display.displayId, view.width, view.height, false, hostToken(view), ground, sequence) }
        posts.open(0, open)
        withTimeout(10.seconds) { while (surfaces.none { it.first == sequence }) delay(50) }
        val surface = surfaces.first { it.first == sequence }.second
        scenario.onActivity { view.setChildSurfacePackage(surface.surfacePackage) }
    }

    /** The colour at the middle of [view] on the screen, once it is [expected] or after 5 s, as `#RRGGBB`. */
    private suspend fun seenAt(view: SurfaceView, expected: Int): String {
        val (x, y) = onMain {
            val at = IntArray(2).also(view::getLocationOnScreen)
            at[0] + view.width / 2 to at[1] + view.height / 2
        }
        var seen = 0
        withTimeoutOrNull(5.seconds) {
            while (true) {
                val screen = instrumentation.uiAutomation.takeScreenshot()
                seen = screen?.getPixel(x, y) ?: 0
                screen?.recycle()
                if (isNear(seen, expected)) break
                delay(100)
            }
        }
        return if (isNear(seen, expected)) expected.hex() else seen.hex()
    }

    private fun <T> onMain(block: () -> T): T {
        val result = mutableListOf<T>()
        instrumentation.runOnMainSync { result += block() }
        return result.single()
    }

    private companion object {
        const val MAGENTA = 0xFFFF00FF.toInt()
        const val CYAN = 0xFF00FFFF.toInt()

        // `getHostToken` is what SurfaceControlViewHost takes, as SpiralPostRowView gives it
        @Suppress("DEPRECATION")
        fun hostToken(view: SurfaceView): IBinder? = view.hostToken

        fun Int.hex() = "#%06X".format(this and 0xFFFFFF)

        fun isNear(a: Int, b: Int) = listOf(16, 8, 0).all { shift -> abs((a shr shift and 0xFF) - (b shr shift and 0xFF)) <= 8 }
    }
}
