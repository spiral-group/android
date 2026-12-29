/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.agentcenter

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndTry
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndsClock
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndsStep
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndsStore
import io.element.android.libraries.matrix.impl.spiral.calls.differs
import io.element.android.libraries.matrix.impl.spiral.calls.items
import io.element.android.libraries.matrix.impl.spiral.calls.text
import io.element.android.libraries.matrix.impl.spiral.calls.textOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest
import org.matrix.rustcomponents.sdk.SpiralOwedEnds as RustOwedEnds

/**
 * owed-end.json: the removals the server never answered, as scripts through the app's own way to Rust ([RustSpiralOwedEnds]) and
 * the SDK's bindings, on a device. It follows the SDK's `tests/owed_end.rs`.
 */
@RunWith(AndroidJUnit4::class)
class SpiralOwedEndsVectorsTest {
    @Test
    fun rustRunsEveryScriptAsAgreed() {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open("vectors/owed-end.json").use { it.readBytes() }
        assertThat(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }).isEqualTo(VECTORS_SHA256)
        val cases = Json.parseToJsonElement(bytes.decodeToString()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
        val failures = cases.mapNotNull { case -> run(case)?.let { "${case.text("id")} «${case.text("what")}»: $it" } }
        assertWithMessage("${failures.size} of ${cases.size}").that(failures).isEmpty()
        assertThat(cases).hasSize(90)
    }

    private fun run(case: JsonObject): String? {
        val given = case.getValue("given").jsonObject
        var stored = given.textOrNull("stored")
        var rust = RustOwedEnds(stored, given.clock().toRust())
        case.items("steps").map { it.jsonObject }.forEachIndexed { index, step ->
            val what = step.getValue("do").jsonObject
            val clock = what.clock()
            val ends = RustSpiralOwedEnds(rust, closeEnds = rust::close)
            var own: OwedEndTry? = null
            val got = when (val op = what.text("op")) {
                "restart" -> {
                    ends.close()
                    rust = RustOwedEnds(stored, clock.toRust())
                    return@forEachIndexed
                }
                "sending" -> ends.sending(what.text("session"), clock).let {
                    own = it.ownTry
                    it.step
                }
                "answer" -> ends.answered(
                    OwedEndTry(what.text("session"), what.getValue("try").jsonPrimitive.long),
                    what.getValue("status").jsonPrimitive.int,
                    what.textOrNull("retry_after"),
                    clock,
                )
                "used_again" -> ends.usedAgain(what.text("session"), clock)
                "adding" -> ends.adding(clock)
                "added" -> ends.added(what.getValue("status").jsonPrimitive.int, what.text("body"), clock)
                "wake" -> ends.wake(clock)
                "look" -> ends.look(clock)
                // The app has no use for it: the account's scope ends the object, and the session store's clean-up takes the text
                "sign_out" -> rust.signOut().map()
                else -> error("unknown op $op")
            }
            when (val store = got.store) {
                is OwedEndsStore.Write -> stored = store.data
                OwedEndsStore.Remove -> stored = null
                null -> Unit
            }
            differs("step $index", got.json() + ("send" to own?.json()), step["expect"])?.let { return it }
        }
        rust.close()
        return null
    }

    private fun JsonObject.clock() = OwedEndsClock(getValue("now").jsonPrimitive.long, getValue("epoch").jsonPrimitive.long)

    private fun OwedEndsStep.json() = mapOf(
        "store" to when (val store = store) {
            is OwedEndsStore.Write -> Json.parseToJsonElement(store.data)
            OwedEndsStore.Remove -> "remove"
            null -> null
        },
        "sends" to sends.map { it.json() },
        "next_look_at_ms" to nextLookAtMs,
    )

    private fun OwedEndTry.json() = mapOf("session" to sessionId, "try" to tryId)

    private companion object {
        // crates/spiral-platform/tests/vectors/SHA256 of the SDK at d359c260a, which Kotlin SDK 26.12.17-spiral.19 was built from
        const val VECTORS_SHA256 = "89fc86891dacc1194487366df763e5c49ee99516602abeeaa8f0ac90a17772b5"
    }
}
