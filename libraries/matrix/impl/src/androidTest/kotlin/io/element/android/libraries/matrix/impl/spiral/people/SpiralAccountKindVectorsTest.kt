/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.people

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.matrix.rustcomponents.sdk.spiralAccountKind
import java.security.MessageDigest

/**
 * account-kind.json, run through the SDK's own Kotlin bindings on a device: who an account is (`spiral_account_kind`), the one answer
 * `RustSpiralClient.accountKind` passes on to search, suggestions, presence and the feed's share picker.
 */
@RunWith(AndroidJUnit4::class)
class SpiralAccountKindVectorsTest {
    private val vectors: JsonObject by lazy {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open(VECTORS).use { it.readBytes() }
        assertThat(sha256(bytes)).isEqualTo(VECTORS_SHA256)
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject
    }

    @Test
    fun accountKindVectors() {
        val cases = vectors.getValue("cases").jsonArray.map { it.jsonObject }
        assertThat(cases).hasSize(54)
        val failures = cases.mapNotNull { case ->
            fun text(key: String) = case.getValue(key).jsonPrimitive.content
            val kind = spiralAccountKind(text("user_id"), text("own_server_name")).name.lowercase()
            if (kind == text("expect")) null else "${case["name"]}: got $kind, wanted ${text("expect")}"
        }
        assertWithMessage("account kind").that(failures).isEmpty()
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val VECTORS = "vectors/account-kind.json"

        // crates/spiral-platform/tests/vectors/account-kind.json of the SDK at spiral/main 5ee3dbc16, which Kotlin SDK 26.12.17-spiral.5 was
        // built from (PROVENANCE.json sourceCommit)
        const val VECTORS_SHA256 = "39c2c9400341558f4c435487b9a4b6544c68f860ba56838c95df0f2f50f1baaf"
    }
}
