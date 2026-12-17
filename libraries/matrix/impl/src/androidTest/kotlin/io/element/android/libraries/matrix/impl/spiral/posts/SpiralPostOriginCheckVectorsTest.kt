/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.posts

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppOrigin
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostAgentDm
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostOriginCheck
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/**
 * post-draft-origin-vectors.json (SDK spiral.28), run on a device through the app's mapping of the SDK ([RustSpiralPostArtifacts.originCheck]):
 * whether a post's manifest `origin` is its generation thread, the question «Change» asks before it sends anything into the origin's room.
 * The same file the posts crate runs in `cargo test` and the FFI's own test.
 */
@RunWith(AndroidJUnit4::class)
class SpiralPostOriginCheckVectorsTest {
    private val sdk = RustSpiralPostArtifacts()

    private val vectors: JsonObject by lazy {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open(VECTORS).use { it.readBytes() }
        assertThat(sha256(bytes)).isEqualTo(VECTORS_SHA256)
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject
    }

    @Test
    fun originCheckVectors() {
        val cases = vectors.getValue("origin_check").jsonArray.map { it.jsonObject }
        assertThat(cases).hasSize(51)
        val failures = cases.mapNotNull { case ->
            val origin = case.getValue("origin").jsonObject
            val answer = sdk.originCheck(
                origin = SpiralAppOrigin(roomId = origin.text("room_id"), threadRootEventId = origin.text("thread_root")),
                agentDms = case.getValue("agent_dms").jsonArray.map {
                    val dm = it.jsonObject
                    SpiralPostAgentDm(agentUserId = dm.text("agent_user_id"), ownerDmRoomId = dm.text("owner_dm_room_id"))
                },
                rootEvent = case.getValue("root_event").takeUnless { it is JsonNull }?.let(::textOf),
                ownUserId = case.text("own_user_id"),
            )
            val wanted = when (val word = case.text("expect")) {
                "thread" -> SpiralPostOriginCheck.Thread
                "not_thread" -> SpiralPostOriginCheck.NotThread
                "root_not_at_hand" -> SpiralPostOriginCheck.RootNotAtHand
                else -> error("not an answer: $word")
            }
            if (answer == wanted) null else "${case.text("name")}: $answer, wanted $wanted"
        }
        assertThat(failures).isEmpty()
    }

    /** A string as it is, or a list of parts concatenated in order: `{"text": s}` its UTF-8 bytes, `{"repeat": s, "count": n}` s n times. */
    private fun textOf(value: JsonElement): String = when (value) {
        is JsonPrimitive -> value.content
        is JsonArray -> ByteArrayOutputStream().apply {
            for (part in value.map { it.jsonObject }) {
                val text = part["text"]?.jsonPrimitive?.content
                if (text != null) {
                    write(text.encodeToByteArray())
                } else {
                    val unit = part.text("repeat").encodeToByteArray()
                    repeat(part.getValue("count").jsonPrimitive.int) { write(unit) }
                }
            }
        }.toByteArray().decodeToString(throwOnInvalidSequence = true)
        else -> error("not a root event: $value")
    }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val VECTORS = "vectors/post-draft-origin-vectors.json"

        // crates/spiral-app-artifact/tests/data/SHA256 of the SDK at 62f8b6705, which Kotlin SDK spiral.28 was built from
        const val VECTORS_SHA256 = "1eeb348ac9c951ee9d0857cfc7fa9381538218f4ac830f7f2fc502cee8dc7223"
    }
}
