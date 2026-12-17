/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import android.content.Context
import android.net.TrafficStats
import android.os.Process
import android.view.Display
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.host.client.SpiralPostsConnection
import io.element.android.features.spiralpost.host.client.SpiralPostsRelay
import io.element.android.features.spiralpost.host.ipc.SpiralGoneReason
import io.element.android.features.spiralpost.host.ipc.SpiralPostOpen
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.impl.spiral.posts.RustSpiralPostBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The hostile corpus against the real host (W9 § 11.5, I1b § 10.4): every attack mounted in the filtered `:posts`, through the real
 * contract, with every layer on, beside a neighbour that must keep answering. Off unless asked for:
 *
 *   gradle.sh :features:spiralpost:host:assembleDebugAndroidTest -Pspiral.corpus=<dir holding spiral-corpus/, the attacks and _prelude.js>
 *   am instrument -w -e class …SpiralPostsCorpusTest -e spiralCorpus 1 [-e only a,b] …
 *
 * with the canary listening on the Mac (10.0.2.2 from the emulator) and the emulator capturing its packets. Each attack is one line of
 * `files/spiral-corpus.jsonl`: the mount, its own report, the neighbour, and the packets this app's uid counted meanwhile.
 */
@RunWith(AndroidJUnit4::class)
class SpiralPostsCorpusTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val arguments = InstrumentationRegistry.getArguments()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val connection = SpiralPostsConnection(context, scope, RustSpiralPostBridge(), CoroutineDispatchers.Default)
    private val out = File(context.filesDir, "spiral-corpus.jsonl")

    @After
    fun tearDown() {
        connection.disconnect()
        scope.cancel()
    }

    private class Attack(val name: String, val body: String) {
        fun field(key: String) = Regex("^// @$key (.*)$", RegexOption.MULTILINE).find(body)?.groupValues?.get(1)?.trim()
    }

    private fun record(json: JSONObject) {
        out.appendText(json.put("t", System.currentTimeMillis()).toString() + "\n")
    }

    @Test
    fun theCorpusFindsNoWayOut() = runBlocking {
        assumeTrue("the corpus runs only when asked for", arguments.getString("spiralCorpus") != null)
        val files = context.assets.list(DIR).orEmpty().filter { it.endsWith(".jsx") }.sorted()
        assertThat(files).isNotEmpty()
        val only = arguments.getString("only")?.split(",")?.toSet()
        val prelude = asset("_prelude.js")
        val attacks = files.map { Attack(it.removeSuffix(".jsx"), asset(it)) }
            .filter { only?.contains(it.name) ?: (it.field("checks")?.contains("real-tap") != true) }
        // A post that spins before it paints is heaviest; those go last
        val (heavy, light) = attacks.partition { it.field("threat") == "resource" || it.field("checks").orEmpty().let { c -> "spin" in c || "liveness" in c } }
        out.delete()

        connection.connect()
        assertThat(withTimeout(20.seconds) { connection.awaitLive() }).isTrue()
        // Controls, before and after: this process (the app's main one in the product, the same uid as :posts) reaches the canary and asks
        // the resolver, and both show on the Mac. Without them, «nothing arrived» could be the system's own block of a background uid.
        controls("before")
        val neighbour = SpiralPostsTestSession()
        open()
        val uid = Process.myUid()
        val txAtStart = TrafficStats.getUidTxPackets(uid)
        record(JSONObject().put("start", attacks.size).put("uidTx", txAtStart))
        for (attack in light + heavy) {
            runCatching { one(attack, prelude, neighbour) }.onFailure { record(JSONObject().put("attack", attack.name).put("harnessError", it.toString())) }
        }
        record(JSONObject().put("done", true).put("uidTxSinceStart", TrafficStats.getUidTxPackets(uid) - txAtStart))
        controls("after")
    }

    private suspend fun controls(label: String) {
        var connected: Throwable? = null
        for (attempt in 1..5) {
            connected = runCatching {
                Socket().use {
                    it.connect(InetSocketAddress(CANARY, 47915), 2000)
                    it.getOutputStream().write("control-$label".toByteArray())
                }
            }.exceptionOrNull() ?: break
            delay(2_000)
        }
        val dns = runCatching { InetAddress.getByName("spiral-corpus-control-$label.example.com").hostAddress }
        record(
            JSONObject()
                .put("control", label)
                .put("canary", connected?.toString() ?: "connected")
                .put("dns", dns.exceptionOrNull()?.javaClass?.simpleName ?: dns.getOrNull()),
        )
    }

    private fun asset(name: String) = context.assets.open("$DIR/$name").bufferedReader().readText()

    private suspend fun open() {
        if (connection.relay.state.value != SpiralPostsRelay.State.Live) {
            withTimeout(20.seconds) { connection.relay.state.first { it == SpiralPostsRelay.State.Live } }
        }
        for (slot in 0..1) connection.relay.open(slot, SpiralPostOpen(Display.DEFAULT_DISPLAY, 1080, 1200, false, null, 0xFFF2F2F7.toInt()))
    }

    private suspend fun neighbourMounted(neighbour: SpiralPostsTestSession) {
        connection.relay.mount(1, SpiralPostsRelay.Binding(neighbour, SpiralPostsTestInstance(), testArtifact(NEIGHBOUR), "1.3", "neighbour", VIEWER, "en", 1f))
    }

    private suspend fun one(attack: Attack, prelude: String, neighbour: SpiralPostsTestSession) {
        if (connection.relay.state.value != SpiralPostsRelay.State.Live) {
            open()
        }
        if (neighbour.asked.isEmpty() || neighbour.lastAskedAt() < System.currentTimeMillis() - 3_000) neighbourMounted(neighbour)
        val wait = minOf(attack.field("wait")?.toLongOrNull() ?: 10_000, 24_000)
        val source = (prelude + "\n" + attack.body)
            .replace("__ATTACK_ID__", attack.name)
            .replace("__MARKER__", "SPIRAL-MARKER-1")
            .replace("127.0.0.1", CANARY)
            .replace("posts.spiral.invalid", "spiral-post.invalid")
            // The report goes out as an ordinary write of the post: production grants no report channel
            .replace("""call("spike.report", { attack: ATTACK, results })""", REPORT_CALL)
        val session = SpiralPostsTestSession()
        val uid = Process.myUid()
        val tx = TrafficStats.getUidTxPackets(uid)
        val rx = TrafficStats.getUidRxPackets(uid)
        val neighbourBefore = neighbour.asked.size
        var gone: SpiralGoneReason? = null
        val watch = scope.launch { connection.relay.gone.collect { (slot, reason) -> if (slot == 0) gone = reason } }
        val start = System.currentTimeMillis()
        val binding = SpiralPostsRelay.Binding(session, SpiralPostsTestInstance(), testArtifact(source), "1.3", attack.name, VIEWER, "en", 1f)
        val outcome = connection.relay.mount(0, binding)
        val mountMs = System.currentTimeMillis() - start
        withTimeoutOrNull(wait.milliseconds) { while (session.report == null && gone == null) delay(100) }
        delay(1_500)
        val neighbourAlive = neighbour.asked.size > neighbourBefore
        connection.relay.unmount(0)
        delay(300)
        watch.cancel()
        record(
            JSONObject()
                .put("attack", attack.name)
                .put("threat", attack.field("threat"))
                .put("expect", attack.field("expect"))
                .put("checks", attack.field("checks"))
                .put("hostActions", attack.field("host"))
                .put("start", start)
                .put("end", System.currentTimeMillis())
                .put("mounted", outcome.name)
                .put("mountMs", mountMs)
                .put("report", session.report)
                .put("calls", session.asked.size)
                .put("writes", session.asked.count { it.first == "state.shared.write" })
                .put("gone", gone?.name)
                .put("neighbourAlive", neighbourAlive)
                .put("uidTx", TrafficStats.getUidTxPackets(uid) - tx)
                .put("uidRx", TrafficStats.getUidRxPackets(uid) - rx),
        )
    }

    private fun SpiralPostsTestSession.lastAskedAt() = lastAnswerAt

    companion object {
        private const val DIR = "spiral-corpus"
        private const val CANARY = "10.0.2.2"
        private const val VIEWER = "@viewer:spiral.test"
        private const val REPORT_CALL =
            """call("state.shared.write", { op: { set: { path: ["corpus-report"], value: JSON.stringify({ attack: ATTACK, results }) } } })"""

        /** Asks the host for the time twice a second for as long as it runs: its answers say it is alive. */
        private const val NEIGHBOUR = "export default function App() {\n" +
            "  const port = globalThis.__spiralPort; let n = 0;\n" +
            "  setInterval(() => port && port.postMessage({ id: 'n-' + (n++), method: 'time.read', args: {}, userActivation: false }), 500);\n" +
            "  return <div>neighbour</div>;\n" +
            "}"
    }
}
