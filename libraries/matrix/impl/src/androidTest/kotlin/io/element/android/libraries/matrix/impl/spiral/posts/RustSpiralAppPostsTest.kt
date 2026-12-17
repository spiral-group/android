/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.posts

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppActionNotification
import io.element.android.libraries.matrix.api.spiral.posts.SpiralNotifyKind
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPendingWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralRedaction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteOutcome
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteRefusedException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

/** The wrapper over the SDK's fold, on a device with the real library: what it maps, and where it runs. */
@RunWith(AndroidJUnit4::class)
class RustSpiralAppPostsTest {
    /** The computation dispatcher, counting what it is given. */
    private class Counting : CoroutineDispatcher() {
        val dispatched = AtomicInteger()
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            dispatched.incrementAndGet()
            Dispatchers.Default.dispatch(context, block)
        }
    }

    private val computation = Counting()
    private val sut = RustSpiralAppPosts(CoroutineDispatchers(io = Dispatchers.IO, computation = computation, main = Dispatchers.Unconfined))
    private val post = EventId("\$post")
    private val bob = UserId("@bob:spiral.md")

    private fun action(id: String, seq: Int, sender: String = "@alice:spiral.md", extra: String = "") =
        """{"type":"com.spiral.app.action","event_id":"$id","sender":"$sender","origin_server_ts":${1000 + seq},""" +
            """"content":{"m.relates_to":{"rel_type":"m.reference","event_id":"${'$'}post"},"seq":$seq,"op":{"incr":{"path":"n","by":1}}$extra}}"""

    @Test
    fun aPostsSnapshotIsMappedFieldByField() = runBlocking {
        val summary = ""","summary":{"line":{"en":"Your move","uk":"Ваш хід"},"countdown_to":"2027-01-01T00:00:00Z",""" +
            """"notify":"ping","notify_users":["@bob:spiral.md"],"notify_kind":"challenge"},"m.mentions":{"user_ids":["@bob:spiral.md"]}"""
        sut.newPostReader(post, bob).use { reader ->
            assertThat(reader.absorb(listOf(action("\$1", 1), action("\$3", 3, extra = summary))).getOrThrow()).isTrue()
            val snapshot = reader.snapshot("uk").getOrThrow()
            assertThat(snapshot.stateJson).isEqualTo("""{"n":2}""")
            assertThat(snapshot.highestSeq).isEqualTo(3)
            assertThat(snapshot.missingSeqs).containsExactly(2L)
            assertThat(snapshot.isReady).isFalse()
            assertThat(snapshot.knownCount).isEqualTo(2)
            assertThat(snapshot.isTruncated).isFalse()
            assertThat(snapshot.newestTs).isEqualTo(1003)
            assertThat(snapshot.awaitingReply).containsExactly("@bob:spiral.md")
            val line = snapshot.summary!!
            assertThat(line.line).isEqualTo("Ваш хід")
            assertThat(line.countdownToMs).isEqualTo(1_798_761_600_000)
            assertThat(line.notify).isEqualTo("ping")
            assertThat(line.notifyUsers).containsExactly("@bob:spiral.md")
            assertThat(line.notifyKind).isEqualTo("challenge")
            assertThat(line.writer).isEqualTo("@alice:spiral.md")
            // Bob hasn't acted: Alice's moves are what his write answers; he pings her, joined and not awaited
            val said = reader.writeSummary(
                """{"notify":"ping","notify_users":["@alice:spiral.md"]}""",
                true,
                listOf("@alice:spiral.md", "@bob:spiral.md"),
                emptyList()
            )
                .getOrThrow()
            assertThat(said.summaryJson).isEqualTo("""{"notify":"ping","notify_users":["@alice:spiral.md"]}""")
            assertThat(said.mentions).containsExactly("@alice:spiral.md")
            assertThat(said.answers).containsExactly("\$1", "\$3").inOrder()
            // Not an object: the SDK's refusal, typed
            assertThat((reader.writeSummary("[]", true, emptyList(), emptyList()).exceptionOrNull() as SpiralWriteRefusedException).refusal)
                .isEqualTo(SpiralWriteRefusal.NotASummary)
        }
        // newPostReader, absorb, snapshot, two writeSummary: each once on the computation dispatcher
        assertThat(computation.dispatched.get()).isEqualTo(5)
    }

    @Test
    fun anActionIsParsedAsEveryReaderReadsIt() = runBlocking {
        val parsed = sut.parseAction(action("\$7", 7, extra = ""","m.mentions":{"user_ids":["@bob:spiral.md"]}"""), post).getOrThrow()!!
        assertThat(parsed.eventId).isEqualTo("\$7")
        assertThat(parsed.sender).isEqualTo("@alice:spiral.md")
        assertThat(parsed.originServerTs).isEqualTo(1007)
        assertThat(parsed.seq).isEqualTo(7)
        // Compact, its members in the order written
        assertThat(parsed.opJson).isEqualTo("""{"incr":{"path":"n","by":1}}""")
        assertThat(parsed.hasState).isFalse()
        assertThat(parsed.mentions).containsExactly("@bob:spiral.md")
        assertThat(sut.parseAction(action("\$7", 7), EventId("\$other")).getOrThrow()).isNull()
        assertThat(sut.actionPostId(action("\$7", 7)).getOrThrow()).isEqualTo("\$post")
    }

    @Test
    fun aRedactionSaysWhatItMayHaveBeen() = runBlocking {
        val typed = """{"type":"com.spiral.app.action","event_id":"${'$'}r","sender":"@a:x","origin_server_ts":1,"content":{},""" +
            """"unsigned":{"redacted_because":{"type":"m.room.redaction","event_id":"${'$'}x","sender":"@a:x","origin_server_ts":2,"content":{}}}}"""
        assertThat(sut.redaction(typed).getOrThrow()).isEqualTo(SpiralRedaction("\$r", isAction = true))
        assertThat(sut.redaction(action("\$1", 1)).getOrThrow()).isNull()
    }

    @Test
    fun aRealPushGoesThroughTheRealFold() = runBlocking {
        val mentionsBob = ""","m.mentions":{"user_ids":["@bob:spiral.md"]}"""
        // Each kind, mapped; the line written for "" first, whatever the language
        val kinds = listOf(
            null to SpiralNotifyKind.Turn,
            "challenge" to SpiralNotifyKind.Challenge,
            "record" to SpiralNotifyKind.Record,
            "result" to SpiralNotifyKind.Result,
            "mention" to SpiralNotifyKind.Mention,
        )
        for ((written, kind) in kinds) {
            val notifyKind = written?.let { ""","notify_kind":"$it"""" }.orEmpty()
            val event = action("\$m", 2, extra = """$mentionsBob,"summary":{"line":{"":"emm2 placed O","uk":"emm2 поставив O"}$notifyKind}""")
            assertThat(sut.actionNotification(event, bob, "uk").getOrThrow())
                .isEqualTo(SpiralAppActionNotification(kind, "emm2 placed O", "\$post"))
        }
        // Not an action of the post it names: no push, however it mentions Bob
        val noRelation = """{"type":"com.spiral.app.action","event_id":"${'$'}m","sender":"@alice:spiral.md","origin_server_ts":1,""" +
            """"content":{"seq":1$mentionsBob}}"""
        assertThat(sut.actionNotification(noRelation, bob, "en").getOrThrow()).isNull()
        val aMessage = """{"type":"m.room.message","event_id":"${'$'}m","sender":"@alice:spiral.md","origin_server_ts":1,""" +
            """"content":{"msgtype":"m.text","body":"hi"$mentionsBob}}"""
        assertThat(sut.actionNotification(aMessage, bob, "en").getOrThrow()).isNull()
        // An action that doesn't mention Bob
        assertThat(sut.actionNotification(action("\$m", 2), bob, "en").getOrThrow()).isNull()
    }

    @Test
    fun aWriteIsNumberedEchoedAndBuiltByTheRealFold() = runBlocking {
        val own = """{"set":{"path":["by","@bob:spiral.md","v"],"value":1}}"""
        sut.newPostReader(post, bob).use { reader ->
            reader.absorb(listOf(action("\$1", 1))).getOrThrow()
            val first = reader.prepareWrite(own, emptyList()).getOrThrow()
            assertThat(first.seq).isEqualTo(2)
            // One on its way: the next follows it
            val onItsWay = listOf(SpiralPendingWrite(own, first.seq, first.transactionId))
            val second = reader.prepareWrite(own, onItsWay).getOrThrow()
            assertThat(second.seq).isEqualTo(3)
            assertThat(reader.echoState(onItsWay)).isEqualTo(Result.success(first.echoStateJson))
            // A seq no reader takes: the fold's refusal, never the app's crash
            assertThat((reader.echoState(listOf(SpiralPendingWrite(own, 0, "spiral-write-0"))).exceptionOrNull() as SpiralWriteRefusedException).refusal)
                .isEqualTo(SpiralWriteRefusal.SequenceExhausted)
            // Somebody else's namespace, and a fraction written raw: the fold's refusals, typed
            val theirs = """{"set":{"path":["by","@carol:spiral.md","v"],"value":1}}"""
            assertThat((reader.prepareWrite(theirs, emptyList()).exceptionOrNull() as SpiralWriteRefusedException).refusal)
                .isEqualTo(SpiralWriteRefusal.NotOwner)
            val fraction = """{"set":{"path":["x"],"value":0.5}}"""
            assertThat((reader.prepareWrite(fraction, emptyList()).exceptionOrNull() as SpiralWriteRefusedException).refusal)
                .isEqualTo(SpiralWriteRefusal.NotAnOperation)
        }
        val content = sut.buildAction(post, own, 2, """{"line":"Your move","notify":"ping"}""", listOf("@bob:spiral.md")).getOrThrow()
        assertThat(content).contains(""""seq":2""")
        assertThat(content).contains(""""m.mentions":{"user_ids":["@bob:spiral.md"]}""")
        assertThat((sut.buildAction(post, own, 2, "[]", emptyList()).exceptionOrNull() as SpiralWriteRefusedException).refusal)
            .isEqualTo(SpiralWriteRefusal.NotASummary)
    }

    @Test
    fun aWriteOnARedactedActionsSeqIsEchoed() = runBlocking {
        val own = """{"set":{"path":"w","value":"b"}}"""
        sut.newPostReader(post, bob).use { reader ->
            reader.absorb(listOf(action("\$1", 1))).getOrThrow()
            val onItsWay = listOf(SpiralPendingWrite(own, 1, "spiral-write-1"))
            // Seq 1 is spent: the write lands after it and is dropped
            assertThat(reader.echoState(onItsWay).getOrThrow()).doesNotContain(""""w":"b"""")
            // Redacted, it spends nothing: the write on it is the one the room applies
            val redacted = """{"type":"com.spiral.app.action","event_id":"${'$'}1","sender":"@alice:spiral.md","origin_server_ts":1001,""" +
                """"content":{},"unsigned":{"redacted_because":{}}}"""
            reader.absorb(listOf(redacted)).getOrThrow()
            assertThat(reader.echoState(onItsWay).getOrThrow()).contains(""""w":"b"""")
        }
    }

    @Test
    fun aLostWritesResendKeepsWhomItPingedAndWhatItAnswered() = runBlocking<Unit> {
        val a = UserId("@a:x")
        val vote = { voter: String, value: String -> """{"set":{"path":["by","$voter","vote"],"value":"$value"}}""" }
        fun cast(id: String, sender: String, seq: Int, ts: Int) =
            """{"type":"com.spiral.app.action","event_id":"$id","sender":"$sender","origin_server_ts":$ts,""" +
                """"content":{"m.relates_to":{"rel_type":"m.reference","event_id":"${'$'}post"},"seq":$seq,"op":${vote(sender, "lviv")}}}"""
        // W9 own_write «a lost vote, keyed by the voter, is sent again at the next seq»: B took seq 2 first
        sut.newPostReader(post, a).use { reader ->
            reader.absorb(listOf(cast("\$1", "@c:x", 1, 1), cast("\$2", "@b:x", 2, 2), cast("\$mine", "@a:x", 2, 3))).getOrThrow()
            val lost = SpiralPendingWrite(vote("@a:x", "lviv"), 2, "spiral-write-2", mentions = listOf("@b:x"), answers = listOf("\$1"))
            val outcome = reader.settleOwnWrite("\$mine", lost, emptyList()).getOrThrow() as SpiralWriteOutcome.Resend
            assertThat(outcome.write.seq).isEqualTo(3)
            assertThat(outcome.write.isResend).isTrue()
            // Still on its way: the next write's summary must neither ping B again nor answer $1 twice
            assertThat(outcome.write.mentions).containsExactly("@b:x")
            assertThat(outcome.write.answers).containsExactly("\$1")
        }
    }

    @Test
    fun aLoneSurrogateInAnOpOrASummaryReachesTheSdkAsUFFFD() = runBlocking {
        // A frame that bypasses the shell writes "\ud800" raw: the bindings would refuse it, so it crosses as U+FFFD, as on iOS
        val own = "{\"set\":{\"path\":[\"by\",\"@bob:spiral.md\",\"v\"],\"value\":\"a\ud800\"}}"
        sut.newPostReader(post, bob).use { reader ->
            reader.absorb(listOf(action("\$1", 1))).getOrThrow()
            val write = reader.prepareWrite(own, emptyList()).getOrThrow()
            assertThat(write.echoStateJson).contains("a\uFFFD")
            val onItsWay = listOf(SpiralPendingWrite(own, write.seq, write.transactionId))
            assertThat(reader.echoState(onItsWay).getOrThrow()).contains("a\uFFFD")
            val said = reader.writeSummary("{\"line\":\"\ud800\"}", true, emptyList(), onItsWay).getOrThrow()
            assertThat(said.summaryJson).isEqualTo("{\"line\":\"\uFFFD\"}")
        }
        val content = sut.buildAction(post, own, 2, "{\"line\":\"x\udc00\"}", emptyList()).getOrThrow()
        assertThat(content).contains("a\uFFFD")
        assertThat(content).contains("x\uFFFD")
    }

    @Test
    fun anArtifactOpensUpToTheSdksBound() {
        assertThat(sut.artifactOpens(0)).isTrue()
        assertThat(sut.artifactOpens(2L * 1024 * 1024)).isTrue()
        assertThat(sut.artifactOpens(2L * 1024 * 1024 + 1)).isFalse()
        assertThat(sut.artifactOpens(-1)).isFalse()
    }
}
