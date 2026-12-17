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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.matrix.rustcomponents.sdk.SpiralAppPostState
import org.matrix.rustcomponents.sdk.SpiralReadAction
import org.matrix.rustcomponents.sdk.SpiralReadEvent
import org.matrix.rustcomponents.sdk.SpiralReadVerdict
import java.security.MessageDigest
import kotlin.math.abs

/**
 * read-schedule-vectors.json (W9 § 6.9), run through the SDK's own Kotlin bindings on a device: the file the crate runs in `cargo test`
 * (crates/spiral-app-state/tests/schedule.rs) against its schedule, here through `SpiralAppPostState.nextRead` and `readVerdict`.
 *
 * The crate's test hands the schedule its facts in each event (`wants_more`, `known`); the FFI reads them from the reader's fold. So
 * before each step that carries them, the fold is brought to them with real events, and the snapshot says it got there:
 * - known actions are added one past the highest held `seq`, and taken away by redacting the lowest held one (a redaction explains the
 *   hole it leaves, so whether numbers are missing doesn't change);
 * - numbers go missing with an action far enough past the highest to outnumber the redactions' credit, the count kept by redacting the
 *   lowest held action; they stop missing with redactions of actions never seen, each explaining one hole.
 */
@RunWith(AndroidJUnit4::class)
class SpiralReadScheduleVectorsTest {
    private val vectors: JsonObject by lazy {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open(VECTORS).use { it.readBytes() }
        assertThat(sha256(bytes)).isEqualTo(VECTORS_SHA256)
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject
    }

    @Test
    fun readScheduleVectors() {
        val cases = vectors.getValue("cases").jsonArray.map { it.jsonObject }
        assertThat(cases).hasSize(25)
        val failures = cases.mapNotNull { case ->
            try {
                checkCase(case)
                null
            } catch (e: AssertionError) {
                "${case["name"]}: ${e.message}"
            }
        }
        assertWithMessage("read schedule").that(failures).isEmpty()
    }

    private fun checkCase(case: JsonObject) = SpiralAppPostState(POST, ME).use { reader ->
        val fold = Fold(reader)
        case.getValue("steps").jsonArray.forEachIndexed { index, element ->
            val step = element.jsonObject
            val name = step.getValue("event").jsonPrimitive.content
            step["wants_more"]?.let { wantsMore ->
                fold.shape(known = step["known"]?.jsonPrimitive?.int, wantsMore = wantsMore.jsonPrimitive.boolean)
            }
            val action = reader.nextRead(time(step.getValue("at")), event(name))
            if (!same(action, step.getValue("expect"))) throw AssertionError("step ${index + 1} ($name): got $action, wanted ${step["expect"]}")
            step["verdict"]?.let { wanted ->
                val verdict = verdictName(reader.readVerdict())
                if (verdict != wanted.jsonPrimitive.content) throw AssertionError("step ${index + 1} ($name): verdict $verdict, wanted $wanted")
            }
        }
    }

    /** The reader's fold, brought to the facts a step carries with real events. */
    private class Fold(private val reader: SpiralAppPostState) {
        private val held = sortedMapOf<Long, String>()
        private var credits = 0
        private var made = 0

        /** The numbers missing below the highest held. */
        private val missing: Long get() = if (held.isEmpty()) 0L else held.lastKey() - held.size

        fun shape(known: Int?, wantsMore: Boolean) {
            if (known != null) {
                while (held.size < known) add(next = held.highestOrZero() + 1)
                while (held.size > known) redactLowest()
            }
            if (wantsMore && missing <= credits) {
                // Where the count isn't said, one action to keep while the hole is made
                if (held.isEmpty() && known == null) add(next = 1)
                // A hole the credits don't explain, at the same count
                add(next = held.highestOrZero() + (credits - missing) + 2)
                redactLowest()
                if (missing <= credits) throw AssertionError("the harness can't leave a number missing with ${held.size} known")
            }
            if (!wantsMore) {
                while (missing > credits) redactUnknown()
            }
            val snapshot = reader.snapshot("en")
            if (known != null && snapshot.knownCount.toInt() != known) throw AssertionError("shaped to ${snapshot.knownCount} known, wanted $known")
            if (snapshot.missingSeqs.isNotEmpty() != wantsMore) throw AssertionError("shaped to missing ${snapshot.missingSeqs}, wanted $wantsMore")
        }

        private fun add(next: Long) {
            val id = "\$made${++made}"
            reader.absorb(listOf(action(id, next)))
            held[next] = id
        }

        private fun redactLowest() {
            if (held.isEmpty()) return
            val seq = held.firstKey()
            reader.absorb(listOf(redacted(held.getValue(seq))))
            held.remove(seq)
            credits++
        }

        private fun redactUnknown() {
            reader.absorb(listOf(redacted("\$unseen${++made}")))
            credits++
        }

        private fun java.util.SortedMap<Long, String>.highestOrZero() = if (isEmpty()) 0L else lastKey()
    }

    private fun time(at: JsonElement): Double = when (val text = at.jsonPrimitive.content) {
        "NaN" -> Double.NaN
        "Infinity" -> Double.POSITIVE_INFINITY
        "-Infinity" -> Double.NEGATIVE_INFINITY
        else -> text.toDouble()
    }

    private fun event(name: String): SpiralReadEvent = when (name) {
        "shown" -> SpiralReadEvent.SHOWN
        "hidden" -> SpiralReadEvent.HIDDEN
        "requested" -> SpiralReadEvent.REFRESH_REQUESTED
        "live" -> SpiralReadEvent.LIVE_ABSORBED
        "person_asked" -> SpiralReadEvent.PERSON_ASKED
        "read_succeeded" -> SpiralReadEvent.READ_SUCCEEDED
        "read_failed" -> SpiralReadEvent.READ_FAILED
        "due" -> SpiralReadEvent.DUE
        else -> throw AssertionError("no event `$name`")
    }

    private fun same(got: SpiralReadAction, wanted: JsonElement): Boolean = when (got) {
        SpiralReadAction.ReadNow -> wanted is JsonPrimitive && wanted.content == "read_now"
        SpiralReadAction.Idle -> wanted is JsonPrimitive && wanted.content == "idle"
        is SpiralReadAction.WakeAt -> (wanted as? JsonObject)?.get("wake_at")?.let { at ->
            val time = time(at)
            got.atS == time || abs(got.atS - time) <= 1e-9
        } == true
    }

    private fun verdictName(verdict: SpiralReadVerdict) = when (verdict) {
        SpiralReadVerdict.NOT_READ -> "not_read"
        SpiralReadVerdict.FAILED -> "failed"
        SpiralReadVerdict.READ -> "read"
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val VECTORS = "vectors/read-schedule-vectors.json"

        // crates/spiral-app-state/tests/data/read-schedule-vectors.json of the SDK at spiral/main 6c03c6703, which Kotlin SDK spiral.14 was
        // built from
        const val VECTORS_SHA256 = "876f2a778321171ac4daa0da1e43617ad15dc5623e045e0a6d81891ced9539dc"
        const val POST = "\$post"
        const val ME = "@me:x"

        fun action(id: String, seq: Long) =
            """{"type":"com.spiral.app.action","event_id":"$id","sender":"@a:x","origin_server_ts":$seq,""" +
                """"content":{"m.relates_to":{"rel_type":"m.reference","event_id":"$POST"},"op":{"set":{"path":["n"],"value":$seq}},"seq":$seq}}"""

        fun redacted(id: String) =
            """{"type":"com.spiral.app.action","event_id":"$id","sender":"@a:x","origin_server_ts":1,"content":{},"unsigned":{"redacted_because":{}}}"""
    }
}
