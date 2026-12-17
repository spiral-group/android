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
import android.view.Display
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.host.client.SpiralPostsConnection
import io.element.android.features.spiralpost.host.ipc.ISpiralPostsClient
import io.element.android.features.spiralpost.host.ipc.ISpiralPostsService
import io.element.android.features.spiralpost.host.ipc.SpiralMountOutcome
import io.element.android.features.spiralpost.host.ipc.SpiralPostMount
import io.element.android.features.spiralpost.host.ipc.SpiralPostOpen
import io.element.android.features.spiralpost.host.ipc.SpiralPostOrigins
import io.element.android.features.spiralpost.host.ipc.SpiralPostSurface
import io.element.android.features.spiralpost.host.ipc.SpiralPostText
import io.element.android.features.spiralpost.host.ipc.SpiralPostWire
import io.element.android.features.spiralpost.host.ipc.SpiralPostsReady
import io.element.android.features.spiralpost.host.ipc.SpiralRevealOutcome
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
import kotlin.time.Duration.Companion.seconds

/** `:posts` through its contract alone, with no relay in front: what it does with the main process's calls, in order. */
@RunWith(AndroidJUnit4::class)
class SpiralPostsRawServiceTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val ready = CompletableDeferred<SpiralPostsReady>()
    private val mounted = CopyOnWriteArrayList<Pair<Long, Int>>()
    private val details = CopyOnWriteArrayList<Pair<Long, String>>()
    private val requests = CopyOnWriteArrayList<Pair<Long, String>>()
    private val gone = CopyOnWriteArrayList<Pair<Long, Int>>()
    private val revealed = CopyOnWriteArrayList<Triple<Long, Long, Int>>()
    private val surfaces = CopyOnWriteArrayList<Pair<Long, SpiralPostSurface>>()
    @Volatile private var service: ISpiralPostsService? = null

    private val shellPolicy by lazy { RustSpiralPostBridge().shellPolicy(SpiralPostOrigins.SHELL_ORIGIN) }

    // What the main process says first; by default the hello with the SDK's shell policy
    @Volatile private var greeting: (ISpiralPostsService) -> Unit = { it.hello(client, shellPolicy) }

    private val client = object : ISpiralPostsClient.Stub() {
        override fun ready(ready: SpiralPostsReady?) {
            ready?.let(this@SpiralPostsRawServiceTest.ready::complete)
        }

        override fun surface(slot: Int, sequence: Long, surface: SpiralPostSurface?) {
            surface?.let { surfaces += sequence to it }
        }

        override fun mounted(slot: Int, generation: Long, outcome: Int, detail: String?) {
            details += generation to detail.orEmpty()
            mounted += generation to outcome
        }

        override fun request(slot: Int, generation: Long, requestId: String?, method: String?, args: String?) {
            requests += generation to method.orEmpty()
        }

        override fun gone(slot: Int, generation: Long, reason: Int) {
            gone += generation to reason
        }

        override fun revealed(slot: Int, generation: Long, reveal: Long, outcome: Int) {
            revealed += Triple(generation, reveal, outcome)
        }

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
            greeting(posts)
        }

        override fun onServiceDisconnected(name: ComponentName?) = Unit
    }

    @After
    fun tearDown() {
        context.unbindService(connection)
    }

    private fun mount(source: String, html: String? = null, policy: String? = null) = testArtifact(source).let {
        val document = RustSpiralPostBridge().artifactDocument(it.source, false, SpiralPostOrigins.artifactOrigin(it.digest), SpiralPostOrigins.SHELL_ORIGIN)
        SpiralPostMount(
            "raw",
            it.digest,
            false,
            SpiralPostText.of(source),
            SpiralPostText.of(html ?: document.html),
            policy ?: document.csp,
            listOf("state.shared.read"),
            "1.3",
            "@v:x",
            "en",
            1f,
        )
    }

    private fun bind() = context.bindService(Intent().setClassName(context, SpiralPostsConnection.SERVICE_CLASS), connection, Context.BIND_AUTO_CREATE)

    private fun window(sequence: Long) = SpiralPostOpen(Display.DEFAULT_DISPLAY, 400, 300, false, null, 0xFFF2F2F7.toInt(), sequence = sequence)

    @Test
    fun aHelloWithoutAShellPolicyOrWithOnePastTheBoundIsDropped() = runBlocking {
        greeting = { posts ->
            posts.hello(client, "")
            posts.hello(client, "x".repeat(SpiralPostWire.MAX_POLICY_LENGTH + 1))
        }
        bind()
        // Neither was taken: nobody is greeted, so nobody hears ready
        assertThat(withTimeoutOrNull(8.seconds) { ready.await() }).isNull()
        checkNotNull(service).hello(client, shellPolicy)
        assertThat(withTimeout(20.seconds) { ready.await() }.isLive).isTrue()
    }

    @Test
    fun aSlotAskedToOpenBeforeHelloStaysClosed() = runBlocking {
        greeting = { }
        bind()
        withTimeout(10.seconds) { while (service == null) delay(50) }
        val posts = checkNotNull(service)
        // Over the time `:posts` takes to judge its WebView: no shell is opened without the main process's policy, live or not
        for (sequence in 1L..10L) {
            posts.open(0, window(sequence))
            delay(500)
        }
        posts.hello(client, shellPolicy)
        assertThat(withTimeout(20.seconds) { ready.await() }.isLive).isTrue()
        posts.mount(0, 1, mount("export default function App() { return <div>early</div>; }"))
        withTimeout(10.seconds) { while (mounted.none { it.first == 1L }) delay(50) }
        assertThat(mounted.single()).isEqualTo(1L to SpiralMountOutcome.NotReady.code)
        assertThat(surfaces).isEmpty()
    }

    @Test
    fun aMountWhoseDocumentOrPolicyIsOutOfBoundsIsRefusedSayingWhich() = runBlocking {
        bind()
        assertThat(withTimeout(20.seconds) { ready.await() }.isLive).isTrue()
        val posts = checkNotNull(service)
        posts.open(0, window(1))
        val source = "export default function App() { return <div>bounds</div>; }"
        posts.mount(0, 1, mount(source, html = "x".repeat(SpiralPostWire.MAX_DOCUMENT_BYTES + 1)))
        posts.mount(0, 2, mount(source, policy = ""))
        posts.mount(0, 3, mount(source, policy = "x".repeat(SpiralPostWire.MAX_POLICY_LENGTH + 1)))
        withTimeout(20.seconds) { while (mounted.size < 3) delay(50) }
        assertThat(mounted).containsExactly(
            1L to SpiralMountOutcome.Refused.code,
            2L to SpiralMountOutcome.Refused.code,
            3L to SpiralMountOutcome.Refused.code,
        ).inOrder()
        assertThat(details).containsExactly(1L to "document", 2L to "policy", 3L to "policy").inOrder()
        // The slot still plays a mount within bounds
        posts.mount(0, 4, mount(source))
        withTimeout(20.seconds) { while (mounted.none { it.first == 4L }) delay(100) }
        assertThat(mounted.last()).isEqualTo(4L to SpiralMountOutcome.Painted.code)
    }

    @Test
    fun aSlotOpenedAgainAnswersWithAFreshSurface() = runBlocking {
        context.bindService(Intent().setClassName(context, SpiralPostsConnection.SERVICE_CLASS), connection, Context.BIND_AUTO_CREATE)
        assertThat(withTimeout(20.seconds) { ready.await() }.isLive).isTrue()
        val posts = checkNotNull(service)
        posts.open(0, SpiralPostOpen(Display.DEFAULT_DISPLAY, 400, 300, false, null, 0xFFF2F2F7.toInt(), sequence = 1))
        withTimeout(10.seconds) { while (surfaces.none { it.first == 1L }) delay(50) }
        // The post moves to another row of the same window (I3d): the row's SurfaceView needs a package of its own
        posts.open(0, SpiralPostOpen(Display.DEFAULT_DISPLAY, 400, 300, false, null, 0xFFF2F2F7.toInt(), sequence = 2))
        withTimeout(10.seconds) { while (surfaces.none { it.first == 2L }) delay(50) }
        val first = surfaces.first { it.first == 1L }.second
        val second = surfaces.first { it.first == 2L }.second
        assertThat(second).isNotSameInstanceAs(first)
        assertThat(second.surfacePackage).isNotSameInstanceAs(first.surfacePackage)
        assertThat(surfaces.map { it.first }).containsExactly(1L, 2L).inOrder()
    }

    @Test
    fun aMountTakenDownWhileItStartsNeverPaints() = runBlocking {
        context.bindService(Intent().setClassName(context, SpiralPostsConnection.SERVICE_CLASS), connection, Context.BIND_AUTO_CREATE)
        assertThat(withTimeout(20.seconds) { ready.await() }.isLive).isTrue()
        val posts = checkNotNull(service)
        posts.open(0, SpiralPostOpen(Display.DEFAULT_DISPLAY, 400, 300, false, null, 0xFFF2F2F7.toInt()))
        // The row scrolled in and out before the start had bound the mount
        posts.mount(0, 1, mount("export default function App() { return <div>zombie</div>; }"))
        posts.unmount(0, 1)
        delay(8_000)
        assertThat(mounted.filter { it.second == SpiralMountOutcome.Painted.code }).isEmpty()
        assertThat(requests).isEmpty()
        // Nothing was mounted, and the fresh slot's shell wasn't up yet: no WebView is wedged for it
        assertThat(gone).isEmpty()
        // The slot still plays the next one
        posts.mount(0, 2, mount("export default function App() { return <div>next</div>; }"))
        withTimeout(20.seconds) { while (mounted.none { it.first == 2L }) delay(100) }
        assertThat(mounted.last()).isEqualTo(2L to SpiralMountOutcome.Painted.code)
    }

    /** `:posts`' outcome of reveal number [number], waited for; null when none comes in [seconds]. */
    private suspend fun revealOutcome(number: Long, seconds: Int = 10): Int? =
        withTimeoutOrNull(seconds.seconds) { while (revealed.none { it.second == number }) delay(50) }?.let { revealed.first { it.second == number }.third }

    @Test
    fun aKeptAppIsRevealedWhenItsPageDrawsAndNotForAnotherMount() = runBlocking {
        context.bindService(Intent().setClassName(context, SpiralPostsConnection.SERVICE_CLASS), connection, Context.BIND_AUTO_CREATE)
        assertThat(withTimeout(20.seconds) { ready.await() }.isLive).isTrue()
        val posts = checkNotNull(service)
        posts.open(0, SpiralPostOpen(Display.DEFAULT_DISPLAY, 400, 300, false, null, 0xFFF2F2F7.toInt(), sequence = 1))
        posts.mount(0, 1, mount("export default function App() { return <div>kept</div>; }"))
        withTimeout(20.seconds) { while (mounted.none { it.first == 1L }) delay(100) }
        assertThat(mounted.last()).isEqualTo(1L to SpiralMountOutcome.Painted.code)
        // Back in a row: the page lays out at the row's size and draws
        posts.reveal(0, 1, 1, 400, 300)
        assertThat(revealOutcome(1)).isEqualTo(SpiralRevealOutcome.Drawn.code)
        // Asked for a mount the slot doesn't run: not mounted, nothing measured
        posts.reveal(0, 7, 2, 400, 300)
        assertThat(revealOutcome(2)).isEqualTo(SpiralRevealOutcome.NotMounted.code)
        // Bad arguments are dropped, never answered
        posts.reveal(0, 1, 3, 0, 300)
        posts.reveal(SpiralPostWire.MAX_SLOTS, 1, 4, 400, 300)
        posts.reveal(0, 0, 5, 400, 300)
        assertThat(revealOutcome(3, seconds = 4)).isNull()
        assertThat(revealOutcome(4, seconds = 1)).isNull()
        assertThat(revealOutcome(5, seconds = 1)).isNull()
        // A paused page draws nothing: silent within the paint deadline
        posts.setVisible(0, false)
        posts.reveal(0, 1, 6, 400, 300)
        assertThat(revealOutcome(6)).isEqualTo(SpiralRevealOutcome.Silent.code)
    }
}
