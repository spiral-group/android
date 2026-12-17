/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import android.view.MotionEvent
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralAppPostSession
import io.element.android.features.spiralpost.api.SpiralPostInstance
import io.element.android.features.spiralpost.api.SpiralPostShared
import io.element.android.features.spiralpost.host.client.SpiralPostDocuments
import io.element.android.features.spiralpost.host.client.SpiralPostsRelay
import io.element.android.features.spiralpost.host.client.SpiralPostsSink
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
import io.element.android.features.spiralpost.test.FakeSpiralPostInstance
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppCapability
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppManifest
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostDocument
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The main process's half of the bridge: what comes from `:posts` is checked before any session hears it (W9 § 8.6, I1b § 11). */
class SpiralPostsRelayTest {
    private class FakeSpiralAppPostSession(initial: SpiralPostShared = SpiralPostShared.Vouched("""{"n":1}""", 1, true)) : SpiralAppPostSession {
        override val postEventId = EventId("\$post")
        override val shared = MutableStateFlow(initial)
        val members = MutableSharedFlow<String>()
        val asked = mutableListOf<Pair<String, String>>()
        var hold: CompletableDeferred<Unit>? = null
        var failWith: Exception? = null

        override suspend fun start() = Unit

        override suspend fun stop() = Unit

        override fun readIfStale() = Unit

        override fun markStale() = Unit

        override fun personAsked() = Unit

        override suspend fun answer(method: String, argsJson: String, instance: SpiralPostInstance): String {
            asked += method to argsJson
            hold?.await()
            failWith?.let { throw it }
            return """{"ok":true,"data":"${asked.size}"}"""
        }

        override fun membersChanges(): Flow<String> = members
    }

    private inner class FakeSpiralPostsSink : SpiralPostsSink {
        val mounts = mutableListOf<Pair<Int, Long>>()
        var lastMount: SpiralPostsSink.Mount? = null
        val replies = mutableListOf<String>()
        val pushes = mutableListOf<String>()
        val unmounts = mutableListOf<Pair<Int, Long>>()

        val opens = mutableListOf<Pair<Int, SpiralPostOpen>>()

        override fun open(slot: Int, open: SpiralPostOpen) {
            opens += slot to open
        }

        override fun resize(slot: Int, width: Int, height: Int) = Unit

        override fun setVisible(slot: Int, visible: Boolean) = Unit

        val shown = mutableListOf<Triple<Int, Int, Int>>()

        override fun shown(slot: Int, top: Int, bottom: Int) {
            shown += Triple(slot, top, bottom)
        }

        val preparedOnComputation = mutableListOf<Boolean>()
        var closedPrepared = 0

        override fun prepare(mount: SpiralPostsSink.Mount): SpiralPostsSink.Prepared {
            preparedOnComputation += onComputation.get()
            return object : SpiralPostsSink.Prepared {
                override val mount = mount

                override fun close() {
                    closedPrepared++
                }
            }
        }

        override fun mount(slot: Int, generation: Long, prepared: SpiralPostsSink.Prepared) {
            mounts += slot to generation
            lastMount = prepared.mount
        }

        override fun reply(slot: Int, generation: Long, requestId: String, payload: String) {
            replies += "$slot/$generation/$requestId $payload"
        }

        override fun push(slot: Int, generation: Long, message: String) {
            pushes += message
        }

        override fun unmount(slot: Int, generation: Long) {
            unmounts += slot to generation
        }

        val reveals = mutableListOf<Triple<Int, Long, Long>>()

        override fun reveal(slot: Int, generation: Long, reveal: Long, width: Int, height: Int) {
            reveals += Triple(slot, generation, reveal)
        }

        override fun touch(slot: Int, generation: Long, touch: SpiralPostTouch) {
            touches += Triple(slot, generation, touch.actionMasked)
        }

        val hovers = mutableListOf<Triple<Int, Long, Int>>()

        override fun hover(slot: Int, generation: Long, hover: SpiralPostHover) {
            hovers += Triple(slot, generation, hover.action)
        }

        override fun blur(slot: Int, generation: Long) {
            blurs += slot to generation
        }

        val keyboards = mutableListOf<Pair<Int, Long>>()

        override fun keyboard(slot: Int, generation: Long) {
            keyboards += slot to generation
        }

        val touches = mutableListOf<Triple<Int, Long, Int>>()
        val blurs = mutableListOf<Pair<Int, Long>>()

        override fun close(slot: Int) = Unit
    }

    private val sink = FakeSpiralPostsSink()

    // The computation context of a test: its own dispatcher, marked, so what runs there can say so
    private val onComputation: ThreadLocal<Boolean> = ThreadLocal.withInitial { false }
    private val computation = onComputation.asContextElement(true)
    private val documentsOnComputation = mutableListOf<Boolean>()
    private val unanswered = { """{"ok":false,"code":"unavailable","message":"unanswered"}""" }

    // The manifest's runtime is blank: what the frame is told is the SDK's verdict, `1.3` here, never the manifest's own
    private val manifest = SpiralAppManifest("{}", "app.js", "tpl-x", "", listOf("state.shared.read"), "1:1", "matrix", 16_384, null)
    private val artifact = SpiralAppArtifact("ab".repeat(32), manifest, "export default 1".encodeToByteArray(), isCompiled = true)
    private val instance = FakeSpiralPostInstance(
        granted = linkedMapOf("state.shared.read" to SpiralAppCapability.StateSharedRead, "state.shared.write" to SpiralAppCapability.StateSharedWrite),
    )

    private fun TestScope.live(documents: SpiralPostDocuments = this@SpiralPostsRelayTest.documents): SpiralPostsRelay =
        SpiralPostsRelay(backgroundScope, { sink }, documents, computation, unanswered).apply {
        onReady(SpiralPostsReady(isLive = true, why = "", webViewVersion = "157", isWebViewRefused = false))
        open(0, SpiralPostOpen(0, 100, 100, false, null, 0xFFF2F2F7.toInt()))
    }

    private val documents = SpiralPostDocuments { source, isCompiled, origin ->
        documentsOnComputation += onComputation.get()
        SpiralPostDocument("<doc of ${source.decodeToString()}${if (isCompiled) ", compiled" else ""}, for $origin>", "policy for $origin")
    }

    private fun binding(session: SpiralAppPostSession) = SpiralPostsRelay.Binding(session, instance, artifact, "1.3", "post-1", "@me:x", "uk", 1.3f)

    /** Mounts [session] in slot 0; the mount's generation, once `:posts` answered [outcome]. */
    private fun TestScope.mounted(relay: SpiralPostsRelay, session: SpiralAppPostSession, outcome: SpiralMountOutcome = SpiralMountOutcome.Painted): Long {
        val result = async { relay.mount(0, binding(session)) }
        runCurrent()
        val generation = sink.mounts.last().second
        relay.onMounted(0, generation, outcome.code)
        runCurrent()
        assertThat(result.getCompleted()).isEqualTo(outcome)
        return generation
    }

    @Test
    fun `the rows a post shows cross as its first row and the row past its last, and all of it as the widest range`() = runTest {
        val relay = live()
        relay.setShown(3, 120..399)
        relay.setShown(3, null)
        relay.setShown(4, 0..0)
        assertThat(sink.shown).containsExactly(
            Triple(3, 120, 400),
            Triple(3, Int.MIN_VALUE, Int.MAX_VALUE),
            Triple(4, 0, 1),
        ).inOrder()
    }

    @Test
    fun `a mount sends the grant, the runtime and the text scale, and waits for the paint`() = runTest {
        val relay = live()
        mounted(relay, FakeSpiralAppPostSession())
        val sent = sink.lastMount!!
        assertThat(sent.capabilities).containsExactly("state.shared.read", "state.shared.write")
        assertThat(sent.runtimeVersion).isEqualTo("1.3")
        assertThat(sent.isCompiled).isTrue()
        assertThat(sent.textScale).isEqualTo(1.3f)
        assertThat(sent.source).isEqualTo("export default 1")
        // The SDK's document and policy, written here in the main process for the artifact's own origin
        val origin = SpiralPostOrigins.artifactOrigin(artifact.digest)
        assertThat(sent.document).isEqualTo("<doc of export default 1, compiled, for $origin>")
        assertThat(sent.policy).isEqualTo("policy for $origin")
    }

    @Test
    fun `a mount carries the post's title for the shell to name its page by, and none for a post without one`() = runTest {
        val relay = live()
        mounted(relay, FakeSpiralAppPostSession())
        assertThat(sink.lastMount!!.title).isEmpty()
        val long = "Pizza " + "\uD83C\uDF55".repeat(300)
        val titled = SpiralPostsRelay.Binding(FakeSpiralAppPostSession(), instance, artifact, "1.3", "post-2", "@me:x", "uk", 1.3f, title = long)
        val named = async { relay.mount(1, titled) }
        runCurrent()
        assertThat(sink.lastMount!!.title).isEqualTo("Pizza " + "\uD83C\uDF55".repeat(194))
        relay.onMounted(1, sink.mounts.last().second, SpiralMountOutcome.Painted.code)
        runCurrent()
        assertThat(named.getCompleted()).isEqualTo(SpiralMountOutcome.Painted)
    }

    @Test
    fun `a mount's document is written and made ready to cross in the computation context, never on the main thread`() = runTest {
        val relay = live()
        mounted(relay, FakeSpiralAppPostSession())
        assertThat(documentsOnComputation).containsExactly(true)
        assertThat(sink.preparedOnComputation).containsExactly(true)
        // Its texts are let go once the call that carried them was made
        assertThat(sink.closedPrepared).isEqualTo(1)
    }

    @Test
    fun `a document that can't be written fails the mount and sends nothing, and the slot plays the next one`() = runTest {
        var failure: Exception? = IllegalStateException("the SDK failed")
        val relay = live(SpiralPostDocuments { source, isCompiled, origin -> failure?.let { throw it } ?: documents.of(source, isCompiled, origin) })
        assertThat(relay.mount(0, binding(FakeSpiralAppPostSession()))).isEqualTo(SpiralMountOutcome.Failed)
        // A digest of another shape: its origin can't be said
        failure = null
        val odd = SpiralAppArtifact("ab", manifest, artifact.source, isCompiled = true)
        val oddBinding = SpiralPostsRelay.Binding(FakeSpiralAppPostSession(), instance, odd, "1.3", "post-1", "@me:x", "uk", 1.3f)
        assertThat(relay.mount(0, oddBinding)).isEqualTo(SpiralMountOutcome.Failed)
        assertThat(sink.mounts).isEmpty()
        mounted(relay, FakeSpiralAppPostSession())
        assertThat(sink.mounts).hasSize(1)
    }

    @Test
    fun `a mount whose row closed while its document was written is abandoned, and nothing is sent`() = runTest {
        lateinit var relay: SpiralPostsRelay
        relay = live(
            SpiralPostDocuments { source, isCompiled, origin ->
                relay.close(0)
                documents.of(source, isCompiled, origin)
            }
        )
        assertThat(relay.mount(0, binding(FakeSpiralAppPostSession()))).isEqualTo(SpiralMountOutcome.Abandoned)
        assertThat(sink.mounts).isEmpty()
        assertThat(sink.closedPrepared).isEqualTo(1)
    }

    @Test
    fun `a mount whose row left while its document was written is abandoned, and nothing is sent`() = runTest {
        lateinit var relay: SpiralPostsRelay
        relay = live(
            SpiralPostDocuments { source, isCompiled, origin ->
                // A fling: the registry parks the post, unmounting its slot without closing it
                relay.unmount(0)
                documents.of(source, isCompiled, origin)
            }
        )
        assertThat(relay.mount(0, binding(FakeSpiralAppPostSession()))).isEqualTo(SpiralMountOutcome.Abandoned)
        assertThat(sink.mounts).isEmpty()
        assertThat(sink.closedPrepared).isEqualTo(1)
    }

    @Test
    fun `a mount whose posts process died while its document was written is abandoned, and nothing is sent`() = runTest {
        lateinit var relay: SpiralPostsRelay
        relay = live(
            SpiralPostDocuments { source, isCompiled, origin ->
                relay.onProcessDied()
                documents.of(source, isCompiled, origin)
            }
        )
        assertThat(relay.mount(0, binding(FakeSpiralAppPostSession()))).isEqualTo(SpiralMountOutcome.Abandoned)
        assertThat(sink.mounts).isEmpty()
    }

    @Test
    fun `a mount whose answer never comes is lost, and a posts process not live mounts nothing`() = runTest {
        val relay = SpiralPostsRelay(backgroundScope, { sink }, documents, computation, unanswered, mountDeadline = 1.seconds)
        assertThat(relay.mount(0, binding(FakeSpiralAppPostSession()))).isEqualTo(SpiralMountOutcome.NotReady)
        relay.onReady(SpiralPostsReady(isLive = false, why = "webview 140 below 145", webViewVersion = "140", isWebViewRefused = true))
        assertThat(relay.state.value).isEqualTo(SpiralPostsRelay.State.NotLive("webview 140 below 145", isWebViewRefused = true, webViewVersion = "140"))
        assertThat(relay.mount(0, binding(FakeSpiralAppPostSession()))).isEqualTo(SpiralMountOutcome.NotReady)
        // A failure a moment may cure says so, for the rows and the retry
        relay.onReady(
            SpiralPostsReady(isLive = false, why = "proxy: IllegalStateException", webViewVersion = "157", isWebViewRefused = false, isTransient = true)
        )
        assertThat(relay.state.value)
            .isEqualTo(SpiralPostsRelay.State.NotLive("proxy: IllegalStateException", isWebViewRefused = false, webViewVersion = "157", isTransient = true))
        relay.onReady(SpiralPostsReady(isLive = true, why = "", webViewVersion = "157", isWebViewRefused = false))
        assertThat(relay.mount(0, binding(FakeSpiralAppPostSession()))).isEqualTo(SpiralMountOutcome.Lost)
        // Given up on, it is taken down: :posts must not paint it with nobody here
        assertThat(sink.unmounts).containsExactly(0 to sink.mounts.last().second)
    }

    @Test
    fun `the main process waits as long as posts may take to start a mount, and more`() {
        assertThat(SpiralPostDeadlines.MAIN).isGreaterThan(SpiralPostDeadlines.START)
        assertThat(SpiralPostDeadlines.START).isAtLeast(
            SpiralPostDeadlines.SHELL_READY * 2 + SpiralPostDeadlines.UNMOUNT + SpiralPostDeadlines.MOUNT + SpiralPostDeadlines.STATUS,
        )
    }

    @Test
    fun `a request reaches the session with the host's instance, and its reply goes back by id`() = runTest {
        val relay = live()
        val session = FakeSpiralAppPostSession()
        val generation = mounted(relay, session)
        relay.onRequest(0, generation, "host-1", "state.shared.read", "null")
        runCurrent()
        assertThat(session.asked).containsExactly("state.shared.read" to "null")
        assertThat(sink.replies).containsExactly("0/$generation/host-1 {\"ok\":true,\"data\":\"1\"}")
    }

    @Test
    fun `a request whose session throws is answered unavailable, and the next one is answered as before`() = runTest {
        val relay = live()
        val session = FakeSpiralAppPostSession()
        val generation = mounted(relay, session)
        session.failWith = IllegalStateException("the room went away")
        relay.onRequest(0, generation, "host-1", "state.shared.read", "null")
        runCurrent()
        assertThat(sink.replies).containsExactly("0/$generation/host-1 ${unanswered()}")
        session.failWith = null
        relay.onRequest(0, generation, "host-2", "state.shared.read", "null")
        runCurrent()
        assertThat(sink.replies.last()).isEqualTo("0/$generation/host-2 {\"ok\":true,\"data\":\"2\"}")
    }

    @Test
    fun `what doesn't fit the contract never reaches a session`() = runTest {
        val relay = live()
        val session = FakeSpiralAppPostSession()
        val generation = mounted(relay, session)
        relay.onRequest(6, generation, "host-1", "state.shared.read", "null")
        relay.onRequest(-1, generation, "host-1", "state.shared.read", "null")
        relay.onRequest(0, generation + 1, "host-1", "state.shared.read", "null")
        relay.onRequest(0, generation, "x".repeat(129), "state.shared.read", "null")
        relay.onRequest(0, generation, "id with spaces", "state.shared.read", "null")
        relay.onRequest(0, generation, null, "state.shared.read", "null")
        relay.onRequest(0, generation, "host-1", "eval", "null")
        relay.onRequest(0, generation, "host-1", null, "null")
        relay.onRequest(0, generation, "host-1", "state.shared.write", null)
        relay.onRequest(0, generation, "host-1", "state.shared.write", "x".repeat(SpiralPostWire.MAX_ARGS_BYTES + 1))
        relay.onRequest(1, generation, "host-1", "state.shared.read", "null")
        runCurrent()
        assertThat(session.asked).isEmpty()
        assertThat(sink.replies).isEmpty()
    }

    @Test
    fun `no more than 32 requests of a mount are in flight`() = runTest {
        val relay = live()
        val session = FakeSpiralAppPostSession().apply { hold = CompletableDeferred() }
        val generation = mounted(relay, session)
        repeat(40) { relay.onRequest(0, generation, "host-$it", "time.read", "null") }
        runCurrent()
        assertThat(session.asked).hasSize(SpiralPostWire.MAX_IN_FLIGHT)
        session.hold!!.complete(Unit)
        runCurrent()
        relay.onRequest(0, generation, "host-41", "time.read", "null")
        runCurrent()
        assertThat(session.asked).hasSize(SpiralPostWire.MAX_IN_FLIGHT + 1)
    }

    @Test
    fun `every write of a burst reaches the session in order, where its bucket decides`() = runTest {
        val relay = live()
        val session = FakeSpiralAppPostSession()
        val generation = mounted(relay, session)
        repeat(11) { relay.onRequest(0, generation, "host-$it", "state.shared.write", """{"op":{"incr":{"path":["n"],"by":$it}}}""") }
        runCurrent()
        assertThat(session.asked.map { it.second }).isEqualTo((0 until 11).map { """{"op":{"incr":{"path":["n"],"by":$it}}}""" })
        assertThat(sink.replies).hasSize(11)
    }

    @Test
    fun `a reply for a mount that ended is dropped`() = runTest {
        val relay = live()
        val session = FakeSpiralAppPostSession().apply { hold = CompletableDeferred() }
        val generation = mounted(relay, session)
        relay.onRequest(0, generation, "host-1", "time.read", "null")
        runCurrent()
        relay.unmount(0)
        session.hold!!.complete(Unit)
        runCurrent()
        assertThat(sink.unmounts).containsExactly(0 to generation)
        assertThat(sink.replies).isEmpty()
    }

    @Test
    fun `after the paint each new vouched state is pushed, catchUp only when marked, and the roster's changes too`() = runTest {
        val relay = live()
        val session = FakeSpiralAppPostSession()
        mounted(relay, session)
        // The state the app opened with is not pushed
        assertThat(sink.pushes).isEmpty()
        session.shared.value = SpiralPostShared.Vouched("""{"n":2}""", 2, true)
        runCurrent()
        session.shared.value = SpiralPostShared.Vouched("""{"n":5}""", 5, false, catchUp = true)
        runCurrent()
        session.shared.value = SpiralPostShared.Failed
        runCurrent()
        // The same state drawn again (a new language) is not news
        session.shared.value = SpiralPostShared.Vouched("""{"n":5}""", 5, false)
        runCurrent()
        session.members.emit("""{"members":[{"userId":"@a:x"}]}""")
        runCurrent()
        assertThat(sink.pushes).containsExactly(
            """{"kind":"state.changed","state":{"n":2},"seq":2}""",
            """{"kind":"state.changed","state":{"n":5},"seq":5,"catchUp":true}""",
            """{"kind":"members.changed","data":{"members":[{"userId":"@a:x"}]}}""",
        ).inOrder()
    }

    @Test
    fun `the app hears where it shows, with the text size, only while it is mounted`() = runTest {
        val relay = live()
        relay.setViewport(0, isExpanded = true, textScale = 1.3f)
        assertThat(sink.pushes).isEmpty()
        mounted(relay, FakeSpiralAppPostSession())
        relay.setViewport(0, isExpanded = true, textScale = 1.3f)
        relay.setViewport(0, isExpanded = false, textScale = 1f)
        assertThat(sink.pushes).containsExactly(
            """{"kind":"viewport.changed","mode":"expanded","textScale":1.3}""",
            """{"kind":"viewport.changed","mode":"row","textScale":1.0}""",
        ).inOrder()
        relay.unmount(0)
        relay.setViewport(0, isExpanded = false, textScale = 1f)
        assertThat(sink.pushes).hasSize(2)
    }

    @Test
    fun `a state that changed while the mount started is pushed after the paint`() = runTest {
        val relay = live()
        val session = FakeSpiralAppPostSession()
        val result = async { relay.mount(0, binding(session)) }
        runCurrent()
        session.shared.value = SpiralPostShared.Vouched("""{"n":3}""", 3, true)
        relay.onMounted(0, sink.mounts.last().second, SpiralMountOutcome.Painted.code)
        runCurrent()
        assertThat(result.getCompleted()).isEqualTo(SpiralMountOutcome.Painted)
        assertThat(sink.pushes).containsExactly("""{"kind":"state.changed","state":{"n":3},"seq":3}""")
    }

    @Test
    fun `a mount that failed pushes nothing and answers nothing`() = runTest {
        val relay = live()
        val session = FakeSpiralAppPostSession()
        val generation = mounted(relay, session, SpiralMountOutcome.Failed)
        session.shared.value = SpiralPostShared.Vouched("""{"n":2}""", 2, true)
        relay.onRequest(0, generation, "host-1", "time.read", "null")
        runCurrent()
        assertThat(sink.pushes).isEmpty()
        assertThat(session.asked).isEmpty()
    }

    @Test
    fun `a newer mount ends the older one, whose late answers are dropped`() = runTest {
        val relay = live()
        val first = FakeSpiralAppPostSession()
        val older = mounted(relay, first)
        val second = FakeSpiralAppPostSession()
        val newer = mounted(relay, second)
        assertThat(newer).isGreaterThan(older)
        relay.onMounted(0, older, SpiralMountOutcome.Painted.code)
        relay.onRequest(0, older, "host-1", "time.read", "null")
        first.shared.value = SpiralPostShared.Vouched("""{"n":9}""", 9, true)
        runCurrent()
        assertThat(first.asked).isEmpty()
        assertThat(sink.pushes).isEmpty()
    }

    @Test
    fun `a renderer gone ends the mount and tells the owner, once, for the right generation only`() = runTest {
        val relay = live()
        val session = FakeSpiralAppPostSession()
        val generation = mounted(relay, session)
        val gone = mutableListOf<Pair<Int, SpiralGoneReason>>()
        backgroundScope.async { relay.gone.collect { gone += it.slot to it.reason } }
        runCurrent()
        relay.onGone(0, generation + 7, SpiralGoneReason.Crashed.code)
        relay.onGone(0, generation, 99)
        relay.onGone(0, generation, SpiralGoneReason.Hung.code)
        relay.onGone(0, generation, SpiralGoneReason.Hung.code)
        runCurrent()
        assertThat(gone).containsExactly(0 to SpiralGoneReason.Hung)
        relay.onRequest(0, generation, "host-1", "time.read", "null")
        runCurrent()
        assertThat(session.asked).isEmpty()
    }

    @Test
    fun `when the posts process dies every open slot loses its app and its window`() = runTest {
        val relay = live()
        mounted(relay, FakeSpiralAppPostSession())
        relay.onSurface(0, sink.opens.last().second.sequence, "surface")
        relay.onSurface(3, 1, "a slot nobody opened")
        assertThat(relay.surface(0).value).isEqualTo("surface")
        assertThat(relay.surface(3).value).isNull()
        val gone = mutableListOf<Pair<Int, SpiralGoneReason>>()
        backgroundScope.async { relay.gone.collect { gone += it.slot to it.reason } }
        runCurrent()
        relay.onProcessDied()
        runCurrent()
        assertThat(gone).containsExactly(0 to SpiralGoneReason.ProcessDied)
        assertThat(relay.surface(0).value).isNull()
        assertThat(relay.state.value).isEqualTo(SpiralPostsRelay.State.Connecting)
    }

    @Test
    fun `a posts process that never answers is a transient failure after the connect bound, and a verdict before it wins`() = runTest {
        val relay = SpiralPostsRelay(backgroundScope, { null }, documents, computation, unanswered)
        val timeouts = mutableListOf<SpiralPostsReady>()
        backgroundScope.async { relay.connectTimeouts(30.seconds).collect { timeouts += it } }
        // Bound, and its answer comes in time: no timeout
        relay.setConnecting()
        runCurrent()
        advanceTimeBy(29.seconds)
        relay.onReady(SpiralPostsReady(isLive = true, why = "", webViewVersion = "158", isWebViewRefused = false))
        advanceTimeBy(5.seconds)
        runCurrent()
        assertThat(timeouts).isEmpty()
        assertThat(relay.state.value).isEqualTo(SpiralPostsRelay.State.Live)
        // It died while bound and the system never brought it back: «Connecting» ends, for the retry to bind again
        relay.onProcessDied()
        runCurrent()
        advanceTimeBy(30.seconds)
        runCurrent()
        assertThat(timeouts.single().isTransient).isTrue()
        assertThat(timeouts.single().isLive).isFalse()
        assertThat(relay.state.value).isEqualTo(SpiralPostsRelay.State.NotLive("the posts service didn't answer", isWebViewRefused = false, isTransient = true))
        // Unbound while connecting: nothing is said for a binding nobody uses
        relay.setConnecting()
        runCurrent()
        relay.onDisconnected()
        advanceTimeBy(60.seconds)
        runCurrent()
        assertThat(timeouts).hasSize(1)
    }

    @Test
    fun `an open while no posts process is bound is said gone at once, with its own sequence`() = runTest {
        val relay = SpiralPostsRelay(backgroundScope, { null }, documents, computation, unanswered)
        val gone = mutableListOf<SpiralPostsRelay.Gone>()
        backgroundScope.async { relay.gone.collect { gone += it } }
        val sequence = relay.open(2, SpiralPostOpen(0, 100, 100, false, null, 0xFFF2F2F7.toInt()))
        runCurrent()
        assertThat(gone).containsExactly(SpiralPostsRelay.Gone(2, SpiralGoneReason.ProcessDied, sequence))
        // The slot isn't open: the death being reported now says nothing more of it
        relay.onProcessDied()
        runCurrent()
        assertThat(gone).hasSize(1)
    }

    @Test
    fun `a surface answering an older open of the slot is dropped`() = runTest {
        val relay = live()
        val first = sink.opens.last().second.sequence
        relay.open(0, SpiralPostOpen(0, 100, 100, false, null, 0xFFF2F2F7.toInt()))
        val second = sink.opens.last().second.sequence
        assertThat(second).isGreaterThan(first)
        relay.onSurface(0, second, "the newest")
        relay.onSurface(0, first, "a late one")
        assertThat(relay.surface(0).value).isEqualTo("the newest")
        // Closed and opened again: what the closed window sends late never reaches the new one
        relay.close(0)
        relay.open(0, SpiralPostOpen(0, 100, 100, false, null, 0xFFF2F2F7.toInt()))
        relay.onSurface(0, second, "the closed window's")
        assertThat(relay.surface(0).value).isNull()
    }

    @Test
    fun `no app gone is ever dropped, though nobody listened yet`() = runTest {
        val relay = live()
        repeat(40) {
            val generation = mounted(relay, FakeSpiralAppPostSession())
            relay.onGone(0, generation, SpiralGoneReason.Crashed.code)
        }
        runCurrent()
        val gone = relay.gone.take(40).toList()
        assertThat(gone).hasSize(40)
    }

    @Test
    fun `a gone carries the slot's newest open, so a slot lent again can tell it from its own`() = runTest {
        val relay = live()
        val generation = mounted(relay, FakeSpiralAppPostSession())
        val opened = sink.opens.last().second.sequence
        relay.onGone(0, generation, SpiralGoneReason.Crashed.code)
        // Lent again before anyone heard it: the new open is later than what the gone carries
        relay.close(0)
        val reopened = relay.open(0, SpiralPostOpen(0, 100, 100, false, null, 0xFFF2F2F7.toInt()))
        val gone = relay.gone.first()
        assertThat(gone).isEqualTo(SpiralPostsRelay.Gone(0, SpiralGoneReason.Crashed, opened))
        assertThat(reopened).isGreaterThan(gone.openSequence)
    }

    @Test
    fun `a reveal waits for posts' answer to its own number, and a silent page is silent`() = runTest {
        val relay = SpiralPostsRelay(backgroundScope, { sink }, documents, computation, unanswered, revealDeadline = 3.seconds).apply {
            onReady(SpiralPostsReady(isLive = true, why = "", webViewVersion = "157", isWebViewRefused = false))
            open(0, SpiralPostOpen(0, 100, 100, false, null, 0xFFF2F2F7.toInt()))
        }
        // No mount, nothing to reveal
        assertThat(relay.reveal(0, 100, 100)).isEqualTo(SpiralRevealOutcome.NotMounted)
        val generation = mounted(relay, FakeSpiralAppPostSession())
        val drawn = async { relay.reveal(0, 100, 100) }
        runCurrent()
        val (_, sentGeneration, number) = sink.reveals.last()
        assertThat(sentGeneration).isEqualTo(generation)
        // Another mount's or another reveal's answer is not this one's
        relay.onRevealed(0, generation + 1, number, SpiralRevealOutcome.Silent.code)
        relay.onRevealed(0, generation, number + 1, SpiralRevealOutcome.Silent.code)
        relay.onRevealed(0, generation, number, 99)
        runCurrent()
        assertThat(drawn.isCompleted).isFalse()
        relay.onRevealed(0, generation, number, SpiralRevealOutcome.Drawn.code)
        runCurrent()
        assertThat(drawn.getCompleted()).isEqualTo(SpiralRevealOutcome.Drawn)
        // No answer at all: as silent as a page that said nothing
        val silent = async { relay.reveal(0, 100, 100) }
        advanceTimeBy(3.seconds + 1.milliseconds)
        runCurrent()
        assertThat(silent.getCompleted()).isEqualTo(SpiralRevealOutcome.Silent)
        // Unmounted while it waits: nothing is mounted to reveal
        val unmounted = async { relay.reveal(0, 100, 100) }
        runCurrent()
        relay.unmount(0)
        runCurrent()
        assertThat(unmounted.getCompleted()).isEqualTo(SpiralRevealOutcome.NotMounted)
    }

    @Test
    fun `a touch goes only to a mount that drew, with its generation, and only a touch a screen could make`() = runTest {
        val relay = live()
        // Nothing mounted: nothing goes
        assertThat(relay.touch(0, aTouch())).isFalse()
        // Mounted but not drawn yet
        val starting = async { relay.mount(0, binding(FakeSpiralAppPostSession())) }
        runCurrent()
        assertThat(relay.touch(0, aTouch())).isFalse()
        relay.onMounted(0, sink.mounts.last().second, SpiralMountOutcome.Painted.code)
        runCurrent()
        starting.await()
        val generation = sink.mounts.last().second
        assertThat(relay.touch(0, aTouch())).isTrue()
        assertThat(relay.touch(0, aTouch(MotionEvent.ACTION_CANCEL))).isTrue()
        // A malformed one never leaves
        assertThat(relay.touch(0, aTouch(MotionEvent.ACTION_MOVE, count = 0))).isFalse()
        assertThat(relay.touch(0, aTouch(x = floatArrayOf(Float.NaN)))).isFalse()
        assertThat(relay.touch(-1, aTouch())).isFalse()
        assertThat(sink.touches).containsExactly(Triple(0, generation, MotionEvent.ACTION_DOWN), Triple(0, generation, MotionEvent.ACTION_CANCEL)).inOrder()
        // Taken out: nothing goes any more
        relay.unmount(0)
        assertThat(relay.touch(0, aTouch())).isFalse()
        assertThat(sink.touches).hasSize(2)
    }

    @Test
    fun `a hover goes only to a mount that drew, and only a hover a screen reader's finger could make`() = runTest {
        val relay = live()
        assertThat(relay.hover(0, aHover())).isFalse()
        val generation = mounted(relay, FakeSpiralAppPostSession())
        assertThat(relay.hover(0, aHover(MotionEvent.ACTION_HOVER_ENTER))).isTrue()
        assertThat(relay.hover(0, aHover(MotionEvent.ACTION_DOWN))).isFalse()
        assertThat(relay.hover(0, aHover(x = Float.NaN))).isFalse()
        assertThat(relay.hover(SpiralPostWire.MAX_SLOTS, aHover())).isFalse()
        // A hover is no touch: it never reaches the touch path
        assertThat(sink.hovers).containsExactly(Triple(0, generation, MotionEvent.ACTION_HOVER_ENTER))
        assertThat(sink.touches).isEmpty()
        relay.unmount(0)
        assertThat(relay.hover(0, aHover())).isFalse()
        assertThat(sink.hovers).hasSize(1)
    }

    @Test
    fun `a screen reader's activation counts only for the slot's drawn mount`() = runTest {
        val relay = live()
        val inputs = mutableListOf<SpiralPostsRelay.Input>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { relay.inputs.collect { inputs += it } }
        val generation = mounted(relay, FakeSpiralAppPostSession())
        relay.onActivated(0, generation, field = false)
        relay.onActivated(0, generation, field = true)
        relay.onActivated(0, generation + 1, field = true)
        relay.onActivated(1, generation, field = false)
        relay.onActivated(-1, generation, field = false)
        runCurrent()
        assertThat(inputs).containsExactly(SpiralPostsRelay.Input.Activated(0), SpiralPostsRelay.Input.Activated(0, isField = true)).inOrder()
        relay.unmount(0)
        relay.onActivated(0, generation, field = true)
        runCurrent()
        assertThat(inputs).hasSize(2)
    }

    @Test
    fun `a claim or a keyboard word counts only for the slot's drawn mount`() = runTest {
        val relay = live()
        val inputs = mutableListOf<SpiralPostsRelay.Input>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { relay.inputs.collect { inputs += it } }
        val generation = mounted(relay, FakeSpiralAppPostSession())
        relay.onClaim(0, generation, 1_000)
        relay.onEditing(0, generation, true)
        // Another generation, another slot, a slot out of range: dropped
        relay.onClaim(0, generation + 1, 2_000)
        relay.onClaim(1, generation, 3_000)
        relay.onClaim(SpiralPostWire.MAX_SLOTS, generation, 4_000)
        relay.onEditing(0, generation - 1, true)
        relay.onField(0, generation, 1, 2, 3, 4)
        relay.onField(0, generation + 1, 5, 6, 7, 8)
        runCurrent()
        assertThat(inputs).containsExactly(
            SpiralPostsRelay.Input.Claim(0, 1_000),
            SpiralPostsRelay.Input.Keyboard(0, true),
            SpiralPostsRelay.Input.Field(0, SpiralPostField(1, 2, 3, 4)),
        ).inOrder()
        relay.blur(0)
        relay.keyboard(0)
        assertThat(sink.blurs).containsExactly(0 to generation)
        assertThat(sink.keyboards).containsExactly(0 to generation)
        relay.unmount(0)
        relay.onClaim(0, generation, 5_000)
        relay.onField(0, generation, 1, 2, 3, 4)
        relay.blur(0)
        relay.keyboard(0)
        runCurrent()
        assertThat(inputs).hasSize(3)
        assertThat(sink.blurs).hasSize(1)
        assertThat(sink.keyboards).hasSize(1)
    }
}
