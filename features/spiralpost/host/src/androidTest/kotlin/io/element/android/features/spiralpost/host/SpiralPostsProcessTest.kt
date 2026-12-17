/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.view.Display
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralpost.host.client.SpiralPostsConnection
import io.element.android.features.spiralpost.host.client.SpiralPostsRelay
import io.element.android.features.spiralpost.host.ipc.SpiralGoneReason
import io.element.android.features.spiralpost.host.ipc.SpiralMountOutcome
import io.element.android.features.spiralpost.host.ipc.SpiralPostOpen
import io.element.android.features.spiralpost.host.ipc.SpiralPostOrigins
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostBridge
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostDocument
import io.element.android.libraries.matrix.impl.spiral.posts.RustSpiralPostBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.seconds

/** The real `:posts` through the real contract (W9 § 8, I1b § 9–11): the filter, a mount, and the process dying. */
@RunWith(AndroidJUnit4::class)
class SpiralPostsProcessTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val bridge = RecordingBridge(RustSpiralPostBridge())
    private val connection = SpiralPostsConnection(context, scope, bridge, CoroutineDispatchers.Default)

    /** The SDK's bridge, recording the origins it was asked to write policies for. */
    private class RecordingBridge(private val sdk: SpiralPostBridge) : SpiralPostBridge by sdk {
        val shellOrigins = CopyOnWriteArrayList<String>()

        // An artifact's own origin, then the shell's
        val documentOrigins = CopyOnWriteArrayList<Pair<String, String>>()

        override fun artifactDocument(source: ByteArray, isCompiled: Boolean, origin: String, shellOrigin: String): SpiralPostDocument {
            documentOrigins += origin to shellOrigin
            return sdk.artifactDocument(source, isCompiled, origin, shellOrigin)
        }

        override fun shellPolicy(shellOrigin: String): String {
            shellOrigins += shellOrigin
            return sdk.shellPolicy(shellOrigin)
        }
    }

    @After
    fun tearDown() {
        connection.disconnect()
        scope.cancel()
    }

    private suspend fun live() {
        connection.connect()
        val isLive = withTimeout(20.seconds) { connection.awaitLive() }
        assertWithMessage(connection.relay.state.value.toString()).that(isLive).isTrue()
    }

    private fun postsPid(): Int? = context.getSystemService(ActivityManager::class.java).runningAppProcesses
        ?.firstOrNull { it.processName.endsWith(":posts") }?.pid

    private fun open(slot: Int) = connection.relay.open(slot, SpiralPostOpen(Display.DEFAULT_DISPLAY, 400, 300, false, null, 0xFFF2F2F7.toInt()))

    private fun binding(session: SpiralPostsTestSession, source: String = "export default function App() { return <div>hi</div>; }") =
        SpiralPostsRelay.Binding(session, SpiralPostsTestInstance(), testArtifact(source), "1.3", "post-1", "@viewer:spiral.test", "en", 1f)

    @Test
    fun onlyThePostsProcessLosesItsNetwork() = runBlocking {
        live()
        val pid = checkNotNull(postsPid())
        val status = File("/proc/$pid/status").readLines()
        assertThat(status.first { it.startsWith("Seccomp:") }.substringAfter(':').trim()).isEqualTo("2")
        // The zygote's filter and ours
        assertThat(status.first { it.startsWith("Seccomp_filters:") }.substringAfter(':').trim().toInt()).isAtLeast(2)
        // This process, the app's main one in the product, keeps its network
        Os.close(Os.socket(OsConstants.AF_INET, OsConstants.SOCK_DGRAM, 0))
        Os.close(Os.socket(OsConstants.AF_UNIX, OsConstants.SOCK_STREAM, 0))
    }

    @Test
    fun aPostMountsInPostsAndItsHandshakeReachesTheSession() = runBlocking {
        live()
        open(0)
        val session = SpiralPostsTestSession()
        val binding = binding(session)
        assertThat(connection.relay.mount(0, binding)).isEqualTo(SpiralMountOutcome.Painted)
        // The policies were asked for the origins `:posts` serves from: the shell's at hello, the artifact's own and the shell's at the mount
        assertThat(bridge.shellOrigins.toSet()).containsExactly(SpiralPostOrigins.SHELL_ORIGIN)
        assertThat(bridge.documentOrigins).containsExactly(SpiralPostOrigins.artifactOrigin(binding.artifact.digest) to SpiralPostOrigins.SHELL_ORIGIN)
        // The shell's spiral-init asks these four through the transport, like any call (W9 § 3.3a)
        assertThat(session.asked.map { it.first }).containsAtLeast("state.shared.read", "state.private.read", "members.basic.read", "time.read")
        assertThat(withTimeout(5.seconds) { connection.relay.surface(0).first { it != null } }).isNotNull()
    }

    @Test
    fun aPostForANewerRuntimeIsNotRun() = runBlocking {
        live()
        open(0)
        val session = SpiralPostsTestSession()
        val newer = SpiralPostsRelay.Binding(session, SpiralPostsTestInstance(), testArtifact("export default 1"), "2.0", "post-2", "@v:x", "en", 1f)
        assertThat(connection.relay.mount(0, newer)).isEqualTo(SpiralMountOutcome.NeedsNewerApp)
        assertThat(session.asked).isEmpty()
    }

    @Test
    fun whenThePostsProcessDiesTheSlotsHearItAndItComesBack() = runBlocking {
        live()
        open(0)
        assertThat(connection.relay.mount(0, binding(SpiralPostsTestSession()))).isEqualTo(SpiralMountOutcome.Painted)
        val gone = async { withTimeout(10.seconds) { connection.relay.gone.first().let { it.slot to it.reason } } }
        delay(100)
        val pid = checkNotNull(postsPid())
        Process.killProcess(pid)
        assertThat(gone.await()).isEqualTo(0 to SpiralGoneReason.ProcessDied)
        // The system restarts a bound service that crashed; it says hello and is live again
        assertThat(withTimeout(20.seconds) { connection.relay.state.first { it == SpiralPostsRelay.State.Live } }).isEqualTo(SpiralPostsRelay.State.Live)
        assertThat(postsPid()).isNotEqualTo(pid)
        open(0)
        assertThat(connection.relay.mount(0, binding(SpiralPostsTestSession()))).isEqualTo(SpiralMountOutcome.Painted)
    }

    @Test
    fun aPostBeingReplacedNeverWritesIntoTheNextPostsSession() = runBlocking {
        live()
        open(0)
        // A writes as fast as the shell lets it, until its frame is gone
        val spammer = "export default function App() {\n" +
            "  const port = globalThis.__spiralPort; let n = 0;\n" +
            "  setInterval(() => { for (let i = 0; i < 8; i++) port.postMessage({ id: 'a-' + (n++), method: 'state.shared.write', " +
            "args: { op: { set: { path: ['who'], value: 'A' } } }, userActivation: false }); }, 1);\n" +
            "  return <div>A</div>;\n" +
            "}"
        val first = SpiralPostsTestSession()
        assertThat(connection.relay.mount(0, binding(first, spammer))).isEqualTo(SpiralMountOutcome.Painted)
        delay(500)
        assertThat(first.asked.count { it.second.contains("\"A\"") }).isGreaterThan(0)
        repeat(5) {
            val next = SpiralPostsTestSession()
            assertThat(connection.relay.mount(0, binding(next))).isEqualTo(SpiralMountOutcome.Painted)
            delay(300)
            assertThat(next.asked.filter { it.second.contains("\"A\"") }).isEmpty()
            assertThat(connection.relay.mount(0, binding(SpiralPostsTestSession(), spammer))).isEqualTo(SpiralMountOutcome.Painted)
            delay(300)
        }
    }

    @Test
    fun aPostThatSpinsOffScreenLosesItsRendererAndOneThatSpinsWhileMountingTakesItsWebViewAlong() = runBlocking {
        live()
        open(0)
        val spinLater = "export default function App() { setTimeout(() => { for (;;) {} }, 500); return <div>soon</div>; }"
        assertThat(connection.relay.mount(0, binding(SpiralPostsTestSession(), spinLater))).isEqualTo(SpiralMountOutcome.Painted)
        connection.relay.setVisible(0, false)
        val gone = withTimeout(15.seconds) { connection.relay.gone.first().let { it.slot to it.reason } }
        assertThat(gone).isEqualTo(0 to SpiralGoneReason.Hung)
        connection.relay.setVisible(0, true)
        // A post that spins before it paints never answers its mount; the slot is made fresh, and the next post plays
        val spinNow = "for (;;) {}\nexport default function App() { return <div>never</div>; }"
        val outcome = connection.relay.mount(0, binding(SpiralPostsTestSession(), spinNow))
        assertThat(outcome).isAnyOf(SpiralMountOutcome.TimedOut, SpiralMountOutcome.Lost, SpiralMountOutcome.Failed)
        assertThat(connection.relay.mount(0, binding(SpiralPostsTestSession()))).isEqualTo(SpiralMountOutcome.Painted)
    }

    @Test
    fun aPostThatSpinsDoesNotKeepTheNextOneFromPlaying() = runBlocking {
        live()
        open(0)
        val spinSoon = "export default function App() { setTimeout(() => { for (;;) {} }, 300); return <div>soon</div>; }"
        assertThat(connection.relay.mount(0, binding(SpiralPostsTestSession(), spinSoon))).isEqualTo(SpiralMountOutcome.Painted)
        delay(800)
        // The spinning shell can't answer its unmount: the next post goes to a fresh WebView
        assertThat(connection.relay.mount(0, binding(SpiralPostsTestSession()))).isEqualTo(SpiralMountOutcome.Painted)
    }

    @Test
    fun scrollingPastASpinningPostDoesNotLoseTheNextOne() = runBlocking {
        live()
        open(0)
        val spinSoon = "export default function App() { setTimeout(() => { for (;;) {} }, 300); return <div>soon</div>; }"
        assertThat(connection.relay.mount(0, binding(SpiralPostsTestSession(), spinSoon))).isEqualTo(SpiralMountOutcome.Painted)
        delay(800)
        // The spinning post is taken down (its shell can't answer), and the next one comes into the same slot at once
        connection.relay.unmount(0)
        assertThat(connection.relay.mount(0, binding(SpiralPostsTestSession()))).isEqualTo(SpiralMountOutcome.Painted)
    }

    @Test
    fun aSlowPostIsGivenItsMountDeadlineNotTheWatchdogs() = runBlocking {
        live()
        open(0)
        // Longer than the watchdog's 5 s, within the mount's 8 s
        val slow = "const t = Date.now(); while (Date.now() - t < 6500) {}\nexport default function App() { return <div>slow</div>; }"
        assertThat(connection.relay.mount(0, binding(SpiralPostsTestSession(), slow))).isEqualTo(SpiralMountOutcome.Painted)
    }

    @Test
    fun whenTheMainProcessDiesThePostsProcessAndItsRenderersGo() = runBlocking {
        val bound = CompletableDeferred<Unit>()
        val client = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                bound.complete(Unit)
            }

            override fun onServiceDisconnected(name: ComponentName?) = Unit
        }
        context.bindService(Intent(context, SpiralPostsTestClientService::class.java), client, Context.BIND_AUTO_CREATE)
        withTimeout(10.seconds) { bound.await() }
        // :posts is up and has drawn the client's post (its renderers are isolated processes this one can't see: the emulator step
        // with adb watches those)
        withTimeout(20.seconds) { while (postsPid() == null) delay(200) }
        delay(3_000)
        val main = checkNotNull(pidOf(":client"))
        Process.killProcess(main)
        context.unbindService(client)
        // :posts lets go and kills itself 300 ms after its main process
        withTimeout(5.seconds) { while (postsPid() != null) delay(100) }
    }

    private fun pidOf(suffix: String): Int? = context.getSystemService(ActivityManager::class.java).runningAppProcesses
        ?.firstOrNull { it.processName.endsWith(suffix) }?.pid
}
