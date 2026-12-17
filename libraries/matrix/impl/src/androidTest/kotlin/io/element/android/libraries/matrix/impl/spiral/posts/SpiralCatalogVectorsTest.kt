/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.posts

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalog
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogFact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogParse
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogResolution
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogStill
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/**
 * I7 row 1 (and rows 5, 7, 11's Rust halves): the catalogue sections of W9-post-artifact-vectors.json, `catalog`, `catalog_title` and
 * `catalog_digest`, run on a device through the app's mapping of P4 ([RustSpiralCatalogs]), the route the crate's own test takes
 * (crates/spiral-app-artifact/tests/vectors.rs `catalog_vectors`). The FFI has no `needs_newer_build` and no `item(id)`: a template that
 * needs a newer build is checked through [SpiralCatalog.resolve], an item by its id in [SpiralCatalog.items].
 */
@RunWith(AndroidJUnit4::class)
class SpiralCatalogVectorsTest {
    private val sdk = RustSpiralCatalogs()

    private val vectors: JsonObject by lazy {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open(VECTORS).use { it.readBytes() }
        assertThat(sha256(bytes)).isEqualTo(VECTORS_SHA256)
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject
    }

    private val catalogCases by lazy { vectors.getValue("catalog").jsonArray.map { it.jsonObject } }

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
    fun theLimitIsTheVectors() {
        val limits = vectors.getValue("limits").jsonObject
        assertThat(sdk.maxBytes()).isEqualTo(limits.getValue("max_catalog_bytes").jsonPrimitive.content.toLong())
    }

    @Test
    fun catalogVectors() = each("catalog", 40) { case ->
        val parsed = sdk.parse(indexText(case), case.strings("languages"))
        val wanted = case.getValue("expect").jsonObject
        when (wanted.textOrNull("refused")) {
            "newer_format" -> return@each assertThat(parsed).isEqualTo(SpiralCatalogParse.NewerFormat)
            "unreadable" -> return@each assertThat(parsed).isEqualTo(SpiralCatalogParse.Unreadable)
            null -> Unit
            else -> error("not a catalogue refusal: $wanted")
        }
        assertWithMessage("refused").that(parsed).isInstanceOf(SpiralCatalogParse.Read::class.java)
        val catalog = (parsed as SpiralCatalogParse.Read).catalog
        val items = catalog.items()
        assertWithMessage("item ids").that(items.map { it.id }).isEqualTo(wanted.strings("item_ids"))
        for (item in wanted.getValue("items").jsonArray.map { it.jsonObject }) {
            val id = item.text("id")
            assertWithMessage("item $id").that(items.singleOrNull { it.id == id }).isEqualTo(itemOf(item))
        }
        for (id in wanted.strings("needs_newer_build")) {
            assertWithMessage("needs newer build $id").that(catalog.resolve(id)).isEqualTo(SpiralCatalogResolution.NeedsNewerApp)
        }
        for (order in wanted.getValue("sections").jsonArray.map { it.jsonObject }) {
            val people = order.getValue("people").jsonPrimitive.intOrNull
            val got = catalog.sections(people).map { Triple(it.id, it.title, it.items.map(SpiralCatalogItem::id)) }
            val shelves = order.getValue("sections").jsonArray.map { it.jsonObject }.map { Triple(it.text("id"), it.text("title"), it.strings("items")) }
            assertWithMessage("sections for $people").that(got).isEqualTo(shelves)
        }
        for ((id, resolution) in wanted.getValue("resolve").jsonObject) {
            val got = when (val resolved = catalog.resolve(id)) {
                is SpiralCatalogResolution.Template -> if (resolved.item.id == id) "template" else "another template"
                SpiralCatalogResolution.NeedsNewerApp -> "needs_newer_app"
                SpiralCatalogResolution.Unknown -> "unknown"
            }
            assertWithMessage("resolve \"$id\"").that(got).isEqualTo(resolution.jsonPrimitive.content)
        }
        for (search in wanted.getValue("search").jsonArray.map { it.jsonObject }) {
            val found = catalog.search(
                query = search.text("query"),
                people = search.getValue("people").jsonPrimitive.intOrNull,
                sectionId = search.textOrNull("section_id"),
            )?.map { it.id }
            val expected = (search.getValue("found") as? JsonArray)?.map { it.jsonPrimitive.content }
            assertWithMessage("search \"${search.text("query")}\"").that(found).isEqualTo(expected)
        }
        assertWithMessage("introduction").that(catalog.introduction().map { it.id }).isEqualTo(wanted.strings("introduction"))
        assertWithMessage("new items").that(catalog.newItems().map { it.id }).isEqualTo(wanted.strings("new_items"))
        wanted.textOrNull("titles_json")?.let { assertWithMessage("titles json").that(catalog.titlesJson()).isEqualTo(it) }
    }

    @Test
    fun catalogTitleVectors() = each("catalog_title", 21) { case ->
        val stored = case.textOrNull("stored_of")?.let { name ->
            val from = catalogCases.single { it.text("name") == name }
            (sdk.parse(indexText(from), emptyList()) as SpiralCatalogParse.Read).catalog.titlesJson()
        } ?: textOf(case.getValue("stored"))
        val title = sdk.templateTitle(stored, case.text("app_id"), case.strings("languages"))
        assertThat(title).isEqualTo(case.getValue("expect").jsonObject.textOrNull("title"))
    }

    @Test
    fun catalogDigestVectors() = each("catalog_digest", 10) { case ->
        val matches = sdk.digestMatches(bytes(case.getValue("bytes")), case.text("expected"))
        assertThat(matches).isEqualTo(case.getValue("expect").jsonObject.getValue("matches").jsonPrimitive.boolean)
    }

    /** A case's `index.json`: its `index` written as JSON, its `index_text` exactly, or the index of the earlier case `index_of`. */
    private fun indexText(case: JsonObject): String {
        var from = case
        while (true) {
            val earlier = from.textOrNull("index_of") ?: break
            from = catalogCases.single { it.text("name") == earlier }
        }
        from["index_text"]?.let { return textOf(it) }
        return Json.encodeToString(JsonElement.serializer(), from.getValue("index"))
    }

    private fun itemOf(item: JsonObject) = SpiralCatalogItem(
        id = item.text("id"),
        title = item.text("title"),
        description = item.text("description"),
        ask = item.textOrNull("ask"),
        aspect = item.text("aspect"),
        runtime = item.text("runtime"),
        source = item.text("source"),
        module = item.text("module"),
        moduleSha256 = item.textOrNull("module_sha256"),
        manifest = item.text("manifest"),
        still = (item.getValue("still") as? JsonObject)?.let {
            SpiralCatalogStill(path = it.text("path"), sha256 = it.textOrNull("sha256"), language = it.text("language"))
        },
        facts = item.strings("facts").map(::factOf),
        isNew = item.getValue("is_new").jsonPrimitive.boolean,
    )

    private fun factOf(name: String) = when (name) {
        "players_solo" -> SpiralCatalogFact.PlayersSolo
        "players_two" -> SpiralCatalogFact.PlayersTwo
        "players_group" -> SpiralCatalogFact.PlayersGroup
        "sealed" -> SpiralCatalogFact.Sealed
        "sealed_two" -> SpiralCatalogFact.SealedTwo
        "secret" -> SpiralCatalogFact.Secret
        "turns" -> SpiralCatalogFact.Turns
        "live" -> SpiralCatalogFact.Live
        "same_for_all" -> SpiralCatalogFact.SameForAll
        "score" -> SpiralCatalogFact.Score
        "names" -> SpiralCatalogFact.Names
        "agent_fills" -> SpiralCatalogFact.AgentFills
        "shown" -> SpiralCatalogFact.Shown
        "together" -> SpiralCatalogFact.Together
        else -> error("not a fact: $name")
    }

    /** A list of parts: text, hex, base64, or a text repeated `count` times. */
    private fun bytes(parts: JsonElement): ByteArray {
        val out = ByteArrayOutputStream()
        for (part in parts.jsonArray.map { it.jsonObject }) {
            when {
                "text" in part -> out.write(part.text("text").encodeToByteArray())
                "hex" in part -> out.write(part.text("hex").chunked(2).map { it.toInt(16).toByte() }.toByteArray())
                "base64" in part -> out.write(Base64.decode(part.text("base64"), Base64.DEFAULT))
                "repeat" in part -> {
                    val unit = part.text("repeat").encodeToByteArray()
                    repeat(part.getValue("count").jsonPrimitive.int) { out.write(unit) }
                }
                else -> error("not a part: $part")
            }
        }
        return out.toByteArray()
    }

    private fun textOf(value: JsonElement): String = (value as? JsonPrimitive)?.content ?: bytes(value).decodeToString(throwOnInvalidSequence = true)

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    private fun JsonObject.textOrNull(key: String) = (get(key)?.takeUnless { it is JsonNull } as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.strings(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.content }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val VECTORS = "W9-post-artifact-vectors.json"

        // crates/spiral-app-artifact/tests/data/SHA256 of the SDK at spiral/main c5a8bf86b, which Kotlin SDK spiral.30 was built from
        const val VECTORS_SHA256 = "d081818e0de9e12f7a7ca90e6f887e9dfcb7e62c71b813a9dfdf2676ecca9618"
    }
}
