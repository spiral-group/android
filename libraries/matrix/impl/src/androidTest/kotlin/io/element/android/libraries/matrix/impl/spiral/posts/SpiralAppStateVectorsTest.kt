/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.posts

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.Test
import org.junit.runner.RunWith
import org.matrix.rustcomponents.sdk.SpiralAppPostSnapshot
import org.matrix.rustcomponents.sdk.SpiralAppPostState
import org.matrix.rustcomponents.sdk.SpiralNotifyKind
import org.matrix.rustcomponents.sdk.SpiralPendingWrite
import org.matrix.rustcomponents.sdk.SpiralTokenBucket
import org.matrix.rustcomponents.sdk.SpiralTokenBucketException
import org.matrix.rustcomponents.sdk.SpiralWriteOutcome
import org.matrix.rustcomponents.sdk.SpiralWriteRefusal
import org.matrix.rustcomponents.sdk.spiralActionNotification
import org.matrix.rustcomponents.sdk.spiralBuildAction
import org.matrix.rustcomponents.sdk.spiralIsLostWriteRedaction
import org.matrix.rustcomponents.sdk.spiralLostWriteRedactionReason
import org.matrix.rustcomponents.sdk.spiralParseAction
import org.matrix.rustcomponents.sdk.spiralPostArtifactMaxBytes
import org.matrix.rustcomponents.sdk.spiralPostArtifactOpens
import org.matrix.rustcomponents.sdk.spiralPostWriteBucket
import org.matrix.rustcomponents.sdk.spiralPrivateStateFits
import java.math.BigInteger
import java.security.MessageDigest

/**
 * Every section of W9-state-fold-vectors.json (W9 § 11.1), run through the SDK's own Kotlin bindings on a device: the same file the crate
 * runs in `cargo test` (crates/spiral-app-state/tests/vectors.rs) and iOS runs against its Swift. Each section takes the crate test's
 * route where the FFI has one. Where it has none the case goes another way through the FFI and the test says which:
 * - `operation`: the case's state is built from actions, the op applied as a pending write numbered after them (`echoState`); its
 *   owner is what `prepareWrite` refuses (`NotOwner`) for which user.
 * - `size`: the byte count through `spiralPrivateStateFits` at the budget's edge; the encoded text through a `set` action where the value
 *   is within the number rule (the FFI reads no other number from an action).
 * - `content_bytes`: the measure through `spiralParseAction` at the 32,768-byte edge, for contents within the number rule. The four
 *   beyond it are no action at any size, so they have no route: counted and named.
 * - `bucket`: the crate's [SpiralTokenBucket], and the presets the app takes for the cases named after them: the shared writes' preset
 *   itself, the haptics' through a new post's touches (`allowsHaptic`), the one way the app buzzes and the bucket it holds.
 * - `decided` with `answerable_for`, `echo` or `prepare_for`: a reader for that user (the FFI's reader is one user's) that absorbed the
 *   events one by one, in the crate's three orders of arrival.
 * - `summary_depth`: through `spiralBuildAction`, and what is built read back through `spiralParseAction`.
 */
@RunWith(AndroidJUnit4::class)
class SpiralAppStateVectorsTest {
    private val posts = RustSpiralAppPosts(CoroutineDispatchers(io = Dispatchers.IO, computation = Dispatchers.Default, main = Dispatchers.Unconfined))

    private val vectors: JsonObject by lazy {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open(VECTORS).use { it.readBytes() }
        assertThat(sha256(bytes)).isEqualTo(VECTORS_SHA256)
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject
    }

    // Section by section: every failure of a section, then the count
    private fun each(section: String, count: Int, check: (JsonObject) -> Unit) {
        val cases = vectors.getValue(section).jsonArray.map { it.jsonObject }
        assertThat(cases).hasSize(count)
        val failures = cases.mapNotNull { case ->
            try {
                check(case)
                null
            } catch (e: AssertionError) {
                "${case["name"]}: ${e.message}"
            }
        }
        assertWithMessage(section).that(failures).isEmpty()
    }

    @Test
    fun foldVectors() = each("fold", 53, ::checkFoldInAnyOrder)

    @Test
    fun decidedVectors() = each("decided", 140) { case ->
        when {
            "line" in case -> checkLine(case, case.getValue("expect").jsonObject["line"])
            "push" in case -> checkPush(case.getValue("push").jsonObject, case.getValue("expect"))
            "answerable_for" in case || "echo" in case || "prepare_for" in case -> inAnyOrder(case, ::checkHeldReader)
            "countdown_to" in case -> checkCountdown(case.getValue("countdown_to"), case.getValue("expect").jsonObject["countdown_ms"])
            else -> checkFoldInAnyOrder(case)
        }
    }

    @Test
    fun parseVectors() = each("parse", 28) { case ->
        val event = case.getValue("event").jsonPrimitive.content
        val wanted = case.getValue("expect")
        val action = spiralParseAction(event, POST)
        if (action == null) {
            check("refused", wanted is JsonNull, true)
            return@each
        }
        check("read, wanted refused", wanted is JsonNull, false)
        wanted as JsonObject
        check("event_id", action.eventId, wanted.getValue("event_id").jsonPrimitive.content)
        check("sender", action.sender, wanted.getValue("sender").jsonPrimitive.content)
        check("ts", action.originServerTs.toLong(), wanted.getValue("ts").jsonPrimitive.long)
        check("seq", action.seq.toLong(), wanted.getValue("seq").jsonPrimitive.long)
        check("has_state", action.hasState, wanted.getValue("has_state").jsonPrimitive.boolean)
        check("mentions", action.mentions, wanted.getValue("mentions").jsonArray.map { it.jsonPrimitive.content })
        checkJson("op", action.opJson ?: "null", wanted.getValue("op"))
        // The summary the FFI hands out is the reader's: one that absorbed this action alone
        val summary = readerOf(listOf(event)).snapshot("en").summary
        check("line", summary?.line, wanted["line"].text)
        check("countdown_ms", summary?.countdownToMs, wanted["countdown_ms"].longOrNull)
    }

    @Test
    fun operationVectors() = each("operation", 55) { case ->
        val wanted = case.getValue("expect").jsonObject
        val owner = wanted["owner"].text
        val op = case.getValue("op").toString()
        val reader = stateOf(case.getValue("state").jsonObject, ownUser = owner?.takeIf { it.isNotEmpty() } ?: ME)
        val echo = try {
            reader.echoState(
                listOf(
                    SpiralPendingWrite(
                        op,
                        reader.snapshot("en").highestSeq + 1u,
                        isResend = false,
                        transactionId = UNREAD_ID,
                        mentions = emptyList(),
                        answers = emptyList()
                    )
                )
            )
        } catch (e: SpiralWriteRefusal.NotAnOperation) {
            null
        }
        check("parses", echo != null, wanted.getValue("parses").jsonPrimitive.boolean)
        if (echo == null) return@each
        // Nobody may write `by` itself: the fold refuses it whoever writes, so the echo keeps the state the case starts from
        if (owner == "") {
            checkJson("state (refused)", echo, case.getValue("state"))
        } else {
            checkJson("state", echo, wanted.getValue("state"))
        }
        check("its owner may write it", refusesAsNotOwner(reader, op), owner == "")
        if (owner != null) check("another may not", refusesAsNotOwner(stateOf(case.getValue("state").jsonObject, OTHER), op), true)
    }

    @Test
    fun sizeVectors() = each("size", 31) { case ->
        val json = case.getValue("json").jsonPrimitive.content
        val encoded = case.getValue("encoded").jsonPrimitive.content
        val bytes = case.getValue("bytes").jsonPrimitive.int
        check("bytes of encoded", encoded.encodeToByteArray().size, bytes)
        // {"p":"x…","v":<json>} is 13 + padding + bytes long: it fits at the budget, not one byte past it
        val padding = MAX_STATE_BYTES - 13 - bytes
        check("fits at the edge", spiralPrivateStateFits("""{"p":"${"x".repeat(padding)}","v":$json}"""), true)
        check("not past it", spiralPrivateStateFits("""{"p":"${"x".repeat(padding + 1)}","v":$json}"""), false)
        if (withinNumberRule(Json.parseToJsonElement(json))) {
            val state = SpiralAppPostState(POST, ME).use { reader ->
                reader.absorb(listOf(action("\$1", 1, """{"set":{"path":"v","value":$json}}""")))
                reader.snapshot("en").stateJson
            }
            check("encoded", state, """{"v":$encoded}""")
        }
    }

    @Test
    fun contentBytesVectors() {
        val cases = vectors.getValue("content_bytes").jsonArray.map { it.jsonObject }
        assertThat(cases).hasSize(7)
        val base = buildJsonObject {
            put("m.relates_to", buildJsonObject {
                put("rel_type", "m.reference")
                put("event_id", POST)
            })
            put("seq", 1)
        }
        val baseWeight = weightOf(base)
        val unreachable = mutableListOf<String>()
        val failures = mutableListOf<String>()
        for (case in cases) {
            val json = case.getValue("content_json").jsonPrimitive.content
            val content = Json.parseToJsonElement(json).jsonObject
            if (!withinNumberRule(content)) {
                unreachable += json
                continue
            }
            val wanted = case.getValue("bytes").jsonPrimitive.int
            val got = if ("m.relates_to" in content) {
                weightOf(content, postId = content.getValue("m.relates_to").jsonObject.getValue("event_id").jsonPrimitive.content)
            } else {
                // Its members join the base's: its two braces go, a comma comes
                weightOf(JsonObject(base + content)) - baseWeight + 1
            }
            if (got != wanted) failures += "$json: got $got, wanted $wanted"
        }
        assertThat(failures).isEmpty()
        // 0.1, 1.0 and the two integers past 2^53: no reader takes them as an action at any size
        assertThat(unreachable).hasSize(4)
    }

    @Test
    fun lineVectors() = each("line", 27) { case -> checkLine(case, case["expect"]) }

    @Test
    fun summaryDepthVectors() = each("summary_depth", 4) { case ->
        // The summary is level 1, so `x` nests one level less
        val depth = case.getValue("depth").jsonPrimitive.int
        val x = (1 until depth).fold("1") { inner, _ -> "[$inner]" }
        val built = try {
            spiralBuildAction(POST, """{"incr":{"path":"n","by":1}}""", 1u, """{"line":"hi","x":$x}""", emptyList())
        } catch (e: SpiralWriteRefusal.NotASummary) {
            null
        }
        if (built != null) {
            // What goes out, every reader reads
            val event = """{"type":"com.spiral.app.action","event_id":"${'$'}1","sender":"@a:x","origin_server_ts":1,"content":$built}"""
            check("read back", spiralParseAction(event, POST) != null, true)
        }
        check("refused", built == null, case.getValue("expect").jsonObject.getValue("refused").jsonPrimitive.boolean)
    }

    @Test
    fun artifactVectors() = each("artifact", 4) { case ->
        val opens = spiralPostArtifactOpens(case.getValue("bytes").jsonPrimitive.long.toULong())
        check("opens", opens, case.getValue("expect").jsonObject.getValue("opens").jsonPrimitive.boolean)
        check("the bound", spiralPostArtifactMaxBytes().toLong(), vectors.getValue("limits").jsonObject.getValue("max_artifact_bytes").jsonPrimitive.long)
    }

    @Test
    fun bucketVectors() = each("bucket", 4) { case ->
        val wanted = case.getValue("expect").jsonArray.map { it.jsonPrimitive.boolean }
        fun takes(bucket: SpiralTokenBucket) = bucket.use { case.getValue("take_at_s").jsonArray.map { at -> it.take(at.jsonPrimitive.double) } }
        check("taken", takes(SpiralTokenBucket(case.getValue("capacity").jsonPrimitive.int.toUInt(), case.getValue("refill_s").jsonPrimitive.double)), wanted)
        // The app takes the presets, never the numbers
        val name = case.getValue("name").jsonPrimitive.content
        when {
            name.startsWith("shared writes") -> check("taken by the preset", takes(spiralPostWriteBucket()), wanted)
            name.startsWith("haptics") -> check("allowed by a new post's touches", posts.newPostTouches().let { touches ->
                case.getValue("take_at_s").jsonArray.map { at -> touches.allowsHaptic(at.jsonPrimitive.double) }
            }, wanted)
        }
    }

    @Test
    fun ownWriteVectors() = each("own_write", 53) { case -> inAnyOrder(case, ::checkOwnWrite) }

    /** Q4: the redaction of a lost write, by its sender with the SDK's reason, is the one the timeline hides. */
    @Test
    fun lostWriteRedactionVectors() = each("lost_write_redaction", 28) { case ->
        check("hidden", spiralIsLostWriteRedaction(raw(case.getValue("event"))), case.getValue("expect").jsonPrimitive.boolean)
    }

    @Test
    fun theLostWriteReasonIsTheOneTheHiddenCasesCarry() {
        val reason = spiralLostWriteRedactionReason()
        val hidden = vectors.getValue("lost_write_redaction").jsonArray.map { it.jsonObject }.filter { it.getValue("expect").jsonPrimitive.boolean }
        assertThat(hidden).isNotEmpty()
        hidden.forEach { assertWithMessage(it["name"].toString()).that(raw(it.getValue("event"))).contains("\"reason\":\"$reason\"") }
    }

    @Test
    fun aBucketRefusesARefillThatIsNoPositiveFiniteTime() {
        for (interval in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            val refused = runCatching { SpiralTokenBucket(10u, interval) }.exceptionOrNull()
            assertWithMessage("$interval").that(refused).isInstanceOf(SpiralTokenBucketException.InvalidRefillInterval::class.java)
        }
    }

    // ---- fold

    private fun events(case: JsonObject): List<String> {
        case["generate"]?.jsonObject?.let { generate ->
            val count = generate.getValue("count").jsonPrimitive.int
            val op = generate.getValue("op").toString()
            return (1..count).map { action("\$$it", it.toLong(), op) } + generate.getValue("then").jsonArray.map(::raw)
        }
        case["generate_path_components"]?.let { count ->
            val path = JsonArray(List(count.jsonPrimitive.int) { JsonPrimitive("a") })
            return listOf(action("\$1", 1, """{"set":{"path":$path,"value":1}}"""))
        }
        case["generate_value_depth"]?.let { depth ->
            val value = (0 until depth.jsonPrimitive.int).fold("1") { inner, _ -> "[$inner]" }
            return listOf(action("\$1", 1, """{"set":{"path":"v","value":$value}}"""))
        }
        return case.getValue("events").jsonArray.map(::raw)
    }

    private fun checkFoldInAnyOrder(case: JsonObject) = inAnyOrder(case, ::checkFold)

    /** In three orders of arrival, or in the one listed when the case says so (the crate's `in_any_order`). */
    private fun inAnyOrder(case: JsonObject, check: (List<String>, JsonObject) -> Unit) {
        val events = events(case)
        check(events, case)
        if (case["in_order"]?.jsonPrimitive?.booleanOrNull == true) return
        val reversed = events.reversed()
        withContext("reversed") { check(reversed, case) }
        val middle = reversed.size / 2
        withContext("rotated") { check(reversed.drop(middle) + reversed.take(middle), case) }
    }

    /**
     * A reader that absorbed the events one by one, asked what the case asks (the crate's `check_held_reader`): what a write by
     * `answerable_for` answers, the `echo` of a user's writes on the way, or a write it prepares and then reads back (`prepare_for`).
     */
    private fun checkHeldReader(events: List<String>, case: JsonObject) {
        val wanted = case.getValue("expect").jsonObject
        val user = case["answerable_for"]?.jsonPrimitive?.content
            ?: (case["echo"] ?: case.getValue("prepare_for")).jsonObject.getValue("user").jsonPrimitive.content
        SpiralAppPostState(POST, user).use { reader ->
            events.forEach { reader.absorb(listOf(it)) }
            when {
                "answerable_for" in case -> check("answerable", reader.answerableAfterOwn().map { it.eventId }, wanted.getValue("answerable").strings())
                "echo" in case -> {
                    // Always given here: only a prepare may leave it out
                    val pending = pendingWrites(case.getValue("echo").jsonObject.getValue("pending"))
                    checkJson("the echo", reader.echoState(pending), wanted.getValue("state"))
                }
                else -> {
                    val prepare = case.getValue("prepare_for").jsonObject
                    val op = prepare.getValue("op").toString()
                    val pending = prepare["pending"]?.let(::pendingWrites).orEmpty()
                    val write = reader.prepareWrite(op, pending)
                    check("seq", write.seq.toLong(), wanted.getValue("seq").jsonPrimitive.long)
                    checkJson("the write's echo", write.echoStateJson, wanted.getValue("echo"))
                    val all =
                        pending +
                            SpiralPendingWrite(
                                op,
                                write.seq,
                                isResend = false,
                                transactionId = write.transactionId,
                                mentions = emptyList(),
                                answers = emptyList()
                            )
                    checkJson("the echo", reader.echoState(all), wanted.getValue("echo"))
                    // The writes on the way land first, `$pending<n>` from 1, then this one, `$landed`: one millisecond apart from `lands_at`
                    val landsAt = prepare.getValue("lands_at").jsonPrimitive.long
                    val landed = all.mapIndexed { at, landing ->
                        val id = if (at == all.lastIndex) "${'$'}landed" else "${'$'}pending${at + 1}"
                        """{"type":"com.spiral.app.action","event_id":"$id","sender":"$user","origin_server_ts":${landsAt + at},""" +
                            """"content":{"m.relates_to":{"rel_type":"m.reference","event_id":"$POST"},"seq":${landing.seq},"op":${landing.opJson}}}"""
                    }
                    reader.absorb(landed)
                    checkJson("the state once it landed", reader.snapshot("en").stateJson, wanted.getValue("landed"))
                }
            }
        }
    }

    /**
     * What becomes of a user's write whose own event is back (the crate's `check_own_write`): the reader of the write's user absorbed the
     * events one by one, then the `relations` read, and answers as one that read it all at once. A resend lands after the writes on the
     * way, with the content built; a lost event, once redacted, changes nothing and its write is gone.
     */
    private fun checkOwnWrite(events: List<String>, case: JsonObject) {
        val relations = case["relations"]?.jsonArray?.map(::raw).orEmpty()
        val user = case.getValue("user").jsonPrimitive.content
        val sent = case.getValue("write").jsonObject
        val eventId = sent.getValue("event_id").jsonPrimitive.content
        val write =
            SpiralPendingWrite(
                sent.getValue("op").toString(),
                sent.getValue("seq").jsonPrimitive.long.toUInt(),
                sent.getValue("is_resend").jsonPrimitive.boolean,
                UNREAD_ID,
                mentions = emptyList(),
                answers = emptyList(),
            )
        var pending = case["pending"]?.let(::pendingWrites).orEmpty()
        val wanted = case.getValue("expect").jsonObject
        SpiralAppPostState(POST, user).use { reader ->
            events.forEach { reader.absorb(listOf(it)) }
            reader.absorb(relations)
            val outcome = settle(reader, eventId, write, pending)
            SpiralAppPostState(POST, user).use { atOnce ->
                atOnce.absorb(events + relations)
                check("the answer of a reader that read it all at once", settle(atOnce, eventId, write, pending), outcome)
            }
            val name = wanted.getValue("outcome").jsonPrimitive.content
            val redact = when (outcome) {
                SpiralWriteOutcome.Landed -> null.also { check("outcome", "landed", name) }
                SpiralWriteOutcome.Gone -> null.also { check("outcome", "gone", name) }
                is SpiralWriteOutcome.Superseded -> outcome.redactEventId.also { check("outcome", "superseded", name) }
                is SpiralWriteOutcome.Duplicate -> outcome.redactEventId.also { check("outcome", "duplicate", name) }
                is SpiralWriteOutcome.Refused -> outcome.redactEventId.also {
                    check("outcome", "refused", name)
                    check("reason", outcome.reason.name.lowercase(), wanted.getValue("reason").jsonPrimitive.content)
                }
                is SpiralWriteOutcome.Resend -> outcome.redactEventId.also {
                    check("outcome", "resend", name)
                    val resend = outcome.write
                    check("seq", resend.seq.toLong(), wanted.getValue("seq").jsonPrimitive.long)
                    check("the resend's mark", resend.isResend, true)
                    // Every try of the resend goes under it: derived from the lost event, so one event at the server
                    check("the resend's transaction id", resend.transactionId, wanted.getValue("transaction_id").jsonPrimitive.content)
                    check("the outcome's transaction id", outcome.transactionId, resend.transactionId)
                    checkJson("the resend's operation", resend.opJson, wanted["op"] ?: sent.getValue("op"))
                    checkJson("the resend's content", outcome.contentJson, wanted.getValue("content"))
                    checkJson("the resend's echo", outcome.echoStateJson, wanted.getValue("echo"))
                    // The resend takes the lost write's place among the writes on the way; they land first, then it does, as built
                    val onTheWay = pending + resend
                    checkJson("the echo", reader.echoState(onTheWay), wanted.getValue("echo"))
                    val landsAt = case.getValue("lands_at").jsonPrimitive.long
                    reader.absorb(landed(user, pending, landsAt))
                    val at = landsAt + pending.size
                    reader.absorb(
                        listOf(
                            """{"type":"com.spiral.app.action","event_id":"${'$'}resent","sender":"$user","origin_server_ts":$at,"content":${outcome.contentJson}}"""
                        )
                    )
                    pending = onTheWay
                }
            }
            if (redact != null) {
                check("the event to redact", redact, wanted.getValue("redact_event_id").jsonPrimitive.content)
                if (case["redact_lost"]?.jsonPrimitive?.booleanOrNull != false) {
                    // The lost event changed nothing, and once redacted it is gone
                    val before = reader.snapshot("en").stateJson
                    reader.absorb(listOf(redactedEvent(redact, user)))
                    checkJson("the state once the lost event is redacted", reader.snapshot("en").stateJson, Json.parseToJsonElement(before))
                    check("asked again", settle(reader, eventId, write, pending), SpiralWriteOutcome.Gone)
                }
            }
            wanted["awaiting"]?.let { check("awaiting", reader.snapshot("en").awaitingReply, it.strings()) }
            wanted["landed"]?.let { checkJson("the state once it landed", reader.snapshot("en").stateJson, it) }
            case["then"]?.let { then ->
                reader.absorb(then.jsonArray.map(::raw))
                val snapshot = reader.snapshot("en")
                checkJson("the state then", snapshot.stateJson, wanted.getValue("then_state"))
                wanted["then_completeness"]?.let { check("the completeness then", completeness(snapshot), it) }
            }
        }
    }

    private fun settle(reader: SpiralAppPostState, eventId: String, write: SpiralPendingWrite, pending: List<SpiralPendingWrite>) = try {
        reader.settleOwnWrite(eventId, write, pending)
    } catch (e: SpiralWriteRefusal) {
        throw AssertionError("settling refused: $e")
    }

    /** [writes] as the room gives them back, one millisecond apart from [landsAt]: `$pending<n>` from 1. */
    private fun landed(user: String, writes: List<SpiralPendingWrite>, landsAt: Long) = writes.mapIndexed { at, write ->
        """{"type":"com.spiral.app.action","event_id":"${'$'}pending${at + 1}","sender":"$user","origin_server_ts":${landsAt + at},""" +
            """"content":{"m.relates_to":{"rel_type":"m.reference","event_id":"$POST"},"seq":${write.seq},"op":${write.opJson}}}"""
    }

    private fun redactedEvent(eventId: String, sender: String) =
        """{"type":"com.spiral.app.action","event_id":"$eventId","sender":"$sender","origin_server_ts":1,"content":{},"unsigned":{"redacted_because":{}}}"""

    /** `[{seq, op}]`, oldest first. */
    private fun pendingWrites(pending: JsonElement): List<SpiralPendingWrite> = pending.jsonArray.map { write ->
        SpiralPendingWrite(
            write.jsonObject.getValue("op").toString(),
            write.jsonObject.getValue("seq").jsonPrimitive.long.toUInt(),
            isResend = false,
            transactionId = UNREAD_ID,
            mentions = emptyList(),
            answers = emptyList(),
        )
    }

    private fun checkFold(events: List<String>, case: JsonObject) {
        val wanted = case.getValue("expect").jsonObject
        val byBytesOnly = "state_by_bytes_only" in case
        SpiralAppPostState(POST, ME).use { reader ->
            events.forEach { reader.absorb(listOf(it)) }
            val snapshot = reader.snapshot("en")
            wanted["known"]?.let { check("known", snapshot.knownCount.toLong(), it.jsonPrimitive.long) }
            if (!byBytesOnly && "state" in wanted) checkJson("the reader's state", snapshot.stateJson, wanted.getValue("state"))
            wanted["highest_seq"]?.let { check("the reader's highest_seq", snapshot.highestSeq.toLong(), it.jsonPrimitive.long) }
            wanted["completeness"]?.let { check("the reader's completeness", completeness(snapshot), it) }
            check("the same events again changed something", reader.absorb(events), false)
            if ("known" in wanted) return
            val parsed = events.mapNotNull { spiralParseAction(it, POST) }
            for ((name, value) in wanted) {
                when (name) {
                    "parsed" -> check(name, parsed.size.toLong(), value.jsonPrimitive.long)
                    "highest_seq" -> check(name, parsed.maxOfOrNull { it.seq.toLong() } ?: 0, value.jsonPrimitive.long)
                    "state" -> if (!byBytesOnly) checkJson(name, snapshot.stateJson, value)
                    "state_text" -> check(name, snapshot.stateJson, value.jsonPrimitive.content)
                    "state_bytes" -> check(name, snapshot.stateJson.encodeToByteArray().size.toLong(), value.jsonPrimitive.long)
                    "items_count" -> {
                        val items = Json.parseToJsonElement(snapshot.stateJson).jsonObject.getValue("items").jsonArray
                        check(name, items.size.toLong(), value.jsonPrimitive.long)
                    }
                    "skipped" -> check(name, snapshot.skipped, value.strings())
                    "refused" -> check(name, snapshot.refused, value.strings())
                    "awaiting" -> check(name, snapshot.awaitingReply, value.strings())
                    "over_budget" -> check(name, snapshot.isOverBudget, value.jsonPrimitive.boolean)
                    "summary_line" -> check(name, snapshot.summary?.line, value.text)
                    "completeness" -> check(name, completeness(snapshot), value)
                    else -> throw AssertionError("nothing checks `$name`")
                }
            }
        }
    }

    private fun completeness(snapshot: SpiralAppPostSnapshot): JsonElement =
        if (snapshot.missingSeqs.isEmpty()) {
            JsonPrimitive("complete")
        } else {
            JsonObject(mapOf("gaps" to JsonArray(snapshot.missingSeqs.map { JsonPrimitive(it.toLong()) })))
        }

    // ---- push, countdown, line

    private fun checkPush(push: JsonObject, wanted: JsonElement) {
        val notification = spiralActionNotification(
            push.getValue("event").jsonPrimitive.content,
            push.getValue("receiver").jsonPrimitive.content,
            push.getValue("language").jsonPrimitive.content,
        )
        if (notification == null) {
            check("pushed", false, wanted !is JsonNull)
            return
        }
        check("pushed, wanted no push", wanted is JsonNull, false)
        wanted as JsonObject
        val kind = when (notification.kind) {
            SpiralNotifyKind.TURN -> "turn"
            SpiralNotifyKind.CHALLENGE -> "challenge"
            SpiralNotifyKind.RECORD -> "record"
            SpiralNotifyKind.RESULT -> "result"
            SpiralNotifyKind.MENTION -> "mention"
        }
        check("kind", kind, wanted.getValue("kind").jsonPrimitive.content)
        check("line", notification.line, wanted["line"].text)
        check("post", notification.postEventId, wanted["post"].text)
    }

    private fun summaryAction(summary: String) =
        """{"type":"com.spiral.app.action","event_id":"${'$'}1","sender":"@a:x","origin_server_ts":1,""" +
            """"content":{"m.relates_to":{"rel_type":"m.reference","event_id":"$POST"},"seq":1,"summary":$summary}}"""

    private fun checkCountdown(value: JsonElement, wanted: JsonElement?) {
        val summary = readerOf(listOf(summaryAction("""{"line":"x","countdown_to":$value}"""))).snapshot("en").summary
            ?: throw AssertionError("no summary")
        check("countdown_ms", summary.countdownToMs, wanted.longOrNull)
    }

    private fun checkLine(case: JsonObject, wanted: JsonElement?) {
        val language = case.getValue("language").jsonPrimitive.content
        val summary = readerOf(listOf(summaryAction("""{"line":${case.getValue("line")}}"""))).snapshot(language).summary
            ?: throw AssertionError("no summary")
        check("line", summary.line, wanted.text)
    }

    // ---- operation, content bytes

    /** A reader for [ownUser] whose state is [state], each top-level member set by its own action. */
    private fun stateOf(state: JsonObject, ownUser: String): SpiralAppPostState {
        val reader = SpiralAppPostState(POST, ownUser)
        val actions = state.entries.mapIndexed { index, (name, value) ->
            action("\$s$index", index + 1L, """{"set":{"path":[${JsonPrimitive(name)}],"value":$value}}""")
        }
        reader.absorb(actions)
        checkJson("the state built", reader.snapshot("en").stateJson, state)
        return reader
    }

    private fun refusesAsNotOwner(reader: SpiralAppPostState, op: String): Boolean = try {
        reader.prepareWrite(op, emptyList())
        false
    } catch (e: SpiralWriteRefusal.NotOwner) {
        true
    } catch (e: SpiralWriteRefusal) {
        false
    }

    /** The bytes of [content] as an action's bound measures them: the most padding a reader still takes, from 32,768. */
    private fun weightOf(content: JsonObject, postId: String = POST): Int {
        fun fits(padding: Int): Boolean {
            val padded = JsonObject(content + ("pad" to JsonPrimitive("x".repeat(padding))))
            val event = """{"type":"com.spiral.app.action","event_id":"${'$'}w","sender":"@a:x","origin_server_ts":1,"content":$padded}"""
            return spiralParseAction(event, postId) != null
        }
        check("taken unpadded", fits(0), true)
        var (low, high) = 0 to MAX_CONTENT_BYTES
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (fits(middle)) low = middle else high = middle - 1
        }
        // ,"pad":"…" is 9 bytes and the padding
        return MAX_CONTENT_BYTES - 9 - low
    }

    // ---- helpers

    private fun readerOf(events: List<String>): SpiralAppPostState = SpiralAppPostState(POST, ME).also { it.absorb(events) }

    private fun action(id: String, seq: Long, op: String) =
        """{"type":"com.spiral.app.action","event_id":"$id","sender":"@a:x","origin_server_ts":$seq,""" +
            """"content":{"m.relates_to":{"rel_type":"m.reference","event_id":"$POST"},"op":$op,"seq":$seq}}"""

    private fun raw(event: JsonElement): String = (event as? JsonPrimitive)?.takeIf { it.isString }?.content ?: event.toString()

    private fun withinNumberRule(json: JsonElement): Boolean = when (json) {
        is JsonObject -> json.values.all(::withinNumberRule)
        is JsonArray -> json.all(::withinNumberRule)
        JsonNull -> true
        is JsonPrimitive -> json.isString || json.booleanOrNull != null ||
            json.content.toBigIntegerOrNull()?.let { it.abs() <= MAX_SAFE && json.content != "-0" } == true
    }

    private fun check(what: String, got: Any?, wanted: Any?) {
        if (got != wanted) throw AssertionError("$what: got $got, wanted $wanted")
    }

    private fun checkJson(what: String, got: String, wanted: JsonElement) {
        val read = try {
            Json.parseToJsonElement(got)
        } catch (e: IllegalArgumentException) {
            throw AssertionError("$what is not JSON: $got")
        }
        if (!same(read, wanted)) throw AssertionError("$what: got $got, wanted $wanted")
    }

    /** Equal as JSON values whose numbers are doubles, as the crate's test compares them. */
    private fun same(a: JsonElement, b: JsonElement): Boolean = when {
        a is JsonObject && b is JsonObject -> a.size == b.size && a.all { (name, value) -> b[name]?.let { same(value, it) } == true }
        a is JsonArray && b is JsonArray -> a.size == b.size && a.indices.all { same(a[it], b[it]) }
        a is JsonNull || b is JsonNull -> a == b
        a is JsonPrimitive && b is JsonPrimitive && !a.isString && !b.isString && a.booleanOrNull == null && b.booleanOrNull == null ->
            a.content.toDouble() == b.content.toDouble()
        a is JsonPrimitive && b is JsonPrimitive -> a.isString == b.isString && a.content == b.content
        else -> false
    }

    private inline fun withContext(context: String, block: () -> Unit) = try {
        block()
    } catch (e: AssertionError) {
        throw AssertionError("$context: ${e.message}")
    }

    private val JsonElement?.text: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
    private val JsonElement?.longOrNull: Long? get() = (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content?.toLongOrNull()
    private fun JsonElement.strings() = jsonArray.map { it.jsonPrimitive.content }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val VECTORS = "W9-state-fold-vectors.json"

        // crates/spiral-app-state/tests/data/SHA256 of the SDK at spiral/main 857c2919a, which Kotlin SDK spiral.22 was built from
        const val VECTORS_SHA256 = "f32fe790a640034fa9e90caa09bfcb062ab8a232a6bd3e9ed17f52a55ce49ce7"
        const val POST = "\$post"
        const val ME = "@me:x"

        /** A write's transaction id where the vectors name none: the fold reads nothing of it. */
        const val UNREAD_ID = "spiral-write-unread"
        const val OTHER = "@other:x"
        const val MAX_STATE_BYTES = 16 * 1024
        const val MAX_CONTENT_BYTES = 32 * 1024
        val MAX_SAFE: BigInteger = BigInteger.TWO.pow(53) - BigInteger.ONE
    }
}
