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
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPendingWrite
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostTouches
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteRefusedException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest

/**
 * post-touches-vectors.json (P6), run on a device through the app's mapping of the SDK ([RustSpiralAppPosts]): a post's touches as
 * `newPostTouches` gives them, and whom a write pushes as the reader's `writeSummary` answers. The registry and the session call the same
 * objects, with the time in seconds (ms / 1000.0) and `joined` as the session computes it.
 */
@RunWith(AndroidJUnit4::class)
class SpiralPostTouchesVectorsTest {
    private val posts = RustSpiralAppPosts(CoroutineDispatchers(io = Dispatchers.IO, computation = Dispatchers.Default, main = Dispatchers.Unconfined))

    private val vectors: JsonObject by lazy {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open(VECTORS).use { it.readBytes() }
        assertThat(sha256(bytes)).isEqualTo(VECTORS_SHA256)
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject
    }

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
    fun touches() = each("touches", 23) { case ->
        val touches: SpiralPostTouches = posts.newPostTouches()
        case.getValue("steps").jsonArray.map { it.jsonObject }.forEachIndexed { index, step ->
            val at = step["at"]?.let(::seconds)
            val answer = when (val action = step.getValue("do").jsonPrimitive.content) {
                "record" -> touches.record(at!!).let { null }
                "revoke" -> touches.revoke().let { null }
                "viewer_closed" -> touches.viewerClosed(at!!).let { null }
                "is_recent" -> touches.isRecent(at!!)
                "consume_for_expand" -> touches.consumeForExpand(at!!)
                "allows_haptic" -> touches.allowsHaptic(at!!)
                else -> error("not a step: $action")
            }
            step["expect"]?.let { assertWithMessage("step $index").that(answer).isEqualTo(it.jsonPrimitive.boolean) }
        }
    }

    @Test
    fun writeSummary() = each("write_summary", 45) { case ->
        runBlocking {
            posts.newPostReader(EventId(POST), UserId(case.getValue("own").jsonPrimitive.content)).use { reader ->
                reader.absorb(case.getValue("actions").jsonArray.map { it.toString() }).getOrThrow()
                // The vectors give a write on its way by whom it pinged and what it answered: its op and seq are the app's, not read here
                val pending = case.getValue("pending").jsonArray.mapIndexed { index, write ->
                    SpiralPendingWrite(
                        opJson = """{"incr":{"path":"n","by":1}}""",
                        seq = 1_000L + index,
                        transactionId = "spiral-write-$index",
                        mentions = write.jsonObject.strings("mentions"),
                        answers = write.jsonObject.strings("answers"),
                    )
                }
                val said = reader.writeSummary(
                    summaryJson = summaryOf(case.getValue("summary")),
                    touched = case.getValue("touched").jsonPrimitive.boolean,
                    joined = case.getValue("joined").jsonArray.map { it.jsonPrimitive.content },
                    pending = pending,
                )
                val wanted = case.getValue("expect").jsonObject
                if ("refused" in wanted) {
                    assertThat(wanted.getValue("refused").jsonPrimitive.content).isEqualTo("not_a_summary")
                    assertThat((said.exceptionOrNull() as? SpiralWriteRefusedException)?.refusal).isEqualTo(SpiralWriteRefusal.NotASummary)
                } else {
                    val summary = said.getOrThrow()
                    assertWithMessage("summary").that(summary.summaryJson?.let(Json::parseToJsonElement) ?: JsonNull).isEqualTo(wanted.getValue("summary"))
                    assertWithMessage("mentions").that(summary.mentions).containsExactlyElementsIn(wanted.strings("mentions")).inOrder()
                    assertWithMessage("answers").that(summary.answers).containsExactlyElementsIn(wanted.strings("answers")).inOrder()
                }
            }
        }
    }

    // An object as its JSON text, a string as the summary's text as it is, null for none
    private fun summaryOf(value: JsonElement): String? = when {
        value is JsonNull -> null
        value is JsonPrimitive && value.isString -> value.content
        else -> value.toString()
    }

    private fun seconds(value: JsonElement): Double = value.jsonPrimitive.let {
        when (it.content) {
            "NaN" -> Double.NaN
            "inf" -> Double.POSITIVE_INFINITY
            "-inf" -> Double.NEGATIVE_INFINITY
            else -> it.double
        }
    }

    private fun JsonObject.strings(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.content }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val VECTORS = "vectors/post-touches-vectors.json"
        const val POST = "\$post"

        // crates/spiral-app-state/tests/data/SHA256 of the SDK at spiral/main 857c2919a, which Kotlin SDK spiral.22 was built from
        const val VECTORS_SHA256 = "7700631f8e5559831c849d34228c87515f49bbd02b938ef177011832e4263bda"
    }
}
