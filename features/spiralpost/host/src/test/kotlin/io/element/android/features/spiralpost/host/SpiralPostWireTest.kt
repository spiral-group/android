/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralpost.host.ipc.SpiralPostMount
import io.element.android.features.spiralpost.host.ipc.SpiralPostText
import io.element.android.features.spiralpost.host.ipc.SpiralPostWire
import io.element.android.features.spiralpost.host.process.SpiralPostsService
import io.element.android.features.spiralpost.test.ALL_GRANTED
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppCapability
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.io.File

class SpiralPostWireTest {
    @Test
    fun `the shell's mount request carries the post's title, and no title key for a post without one`() {
        fun mount(title: String) = SpiralPostMount(
            instanceId = "\$event",
            digest = "0".repeat(64),
            isCompiled = false,
            source = SpiralPostText.of("x"),
            document = SpiralPostText.of("<p>"),
            policy = "default-src 'none'",
            capabilities = listOf("state.shared.read"),
            runtimeVersion = "1.3",
            viewerId = "@v:x",
            language = "en",
            textScale = 1f,
            title = title,
        )
        val named = Json.parseToJsonElement(SpiralPostsService.shellMountRequest(mount("Pizza night"), "https://d/x")).jsonObject
        assertThat(named["title"]?.jsonPrimitive?.content).isEqualTo("Pizza night")
        assertThat(named["instanceId"]?.jsonPrimitive?.content).isEqualTo("\$event")
        val unnamed = Json.parseToJsonElement(SpiralPostsService.shellMountRequest(mount(""), "https://d/x")).jsonObject
        assertThat(unnamed.containsKey("title")).isFalse()
    }

    @Test
    fun `a mount's title keeps the shell's 200 code points, a pair never split`() {
        assertThat(SpiralPostWire.mountTitle("Pizza night")).isEqualTo("Pizza night")
        assertThat(SpiralPostWire.mountTitle("")).isEmpty()
        val title = "a".repeat(199) + "\uD83C\uDF55" + "b"
        // The pizza is the 200th code point: kept whole, the rest cut
        assertThat(SpiralPostWire.mountTitle(title)).isEqualTo("a".repeat(199) + "\uD83C\uDF55")
        assertThat(SpiralPostWire.mountTitle("\uD83C\uDF55".repeat(201))).isEqualTo("\uD83C\uDF55".repeat(200))
    }

    @Test
    fun `slots are the six a phone may have live`() {
        assertThat((-1..6).filter(SpiralPostWire::isSlot)).containsExactly(0, 1, 2, 3, 4, 5).inOrder()
    }

    @Test
    fun `a request id is the shell's kind, at most 128 characters`() {
        assertThat(SpiralPostWire.isRequestId("host-12")).isTrue()
        assertThat(SpiralPostWire.isRequestId("a".repeat(128))).isTrue()
        assertThat(SpiralPostWire.isRequestId("a".repeat(129))).isFalse()
        assertThat(SpiralPostWire.isRequestId("")).isFalse()
        assertThat(SpiralPostWire.isRequestId(null)).isFalse()
        assertThat(SpiralPostWire.isRequestId("id\"},{\"x")).isFalse()
        assertThat(SpiralPostWire.isRequestId("іd")).isFalse()
    }

    /** The shared vectors the SDK's posts crate is held to: `:posts` loads no SDK, so its guards are checked against the SDK's lists here. */
    private val vectors by lazy {
        Json.parseToJsonElement(File("../../../libraries/spiralrules/src/test/resources/vectors/W9-post-artifact-vectors.json").readText()).jsonObject
    }

    private fun names(section: String) = vectors.getValue(section).jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun `the methods are the SDK's nine capabilities, nothing else`() {
        assertThat(SpiralPostWire.methods).containsExactlyElementsIn(names("capability_names"))
        assertThat(SpiralPostWire.isMethod("spike.report")).isFalse()
        assertThat(SpiralPostWire.isMethod("eval")).isFalse()
        assertThat(SpiralPostWire.isMethod(null)).isFalse()
    }

    @Test
    fun `sizes are counted in UTF-8 and stop at the cap`() {
        assertThat(SpiralPostWire.utf8Length("abc", 3)).isEqualTo(3)
        assertThat(SpiralPostWire.utf8Length("abcd", 3)).isNull()
        assertThat(SpiralPostWire.utf8Length("ї", 2)).isEqualTo(2)
        assertThat(SpiralPostWire.utf8Length("ї", 1)).isNull()
        assertThat(SpiralPostWire.utf8Length("€", 3)).isEqualTo(3)
        assertThat(SpiralPostWire.utf8Length("😀", 4)).isEqualTo(4)
        assertThat(SpiralPostWire.utf8Length("x".repeat(SpiralPostWire.MAX_ARGS_BYTES + 1), SpiralPostWire.MAX_ARGS_BYTES)).isNull()
    }

    @Test
    fun `a cut never splits a surrogate pair`() {
        assertThat(SpiralPostWire.cut("ab😀", 3)).isEqualTo("ab")
        assertThat(SpiralPostWire.cut("abc", 3)).isEqualTo("abc")
        assertThat(SpiralPostWire.cut("x".repeat(2_500))).hasLength(SpiralPostWire.MAX_TEXT)
    }

    @Test
    fun `digests and languages have their one shape`() {
        assertThat(SpiralPostWire.isDigest("ab".repeat(32))).isTrue()
        assertThat(SpiralPostWire.isDigest("AB".repeat(32))).isFalse()
        assertThat(SpiralPostWire.isDigest("ab".repeat(31))).isFalse()
        assertThat(SpiralPostWire.isLanguage("uk")).isTrue()
        assertThat(SpiralPostWire.isLanguage("en-GB")).isFalse()
    }

    @Test
    fun `the tests' grant of everything is the SDK's nine names, each its capability`() {
        val names = names("capability_names")
        assertThat(ALL_GRANTED.keys).containsExactlyElementsIn(names).inOrder()
        assertThat(ALL_GRANTED.values).containsExactlyElementsIn(SpiralAppCapability.entries).inOrder()
        // The device tests' instance grants the wire's list, in this order
        assertThat(SpiralPostWire.methods).containsExactlyElementsIn(names).inOrder()
    }

    @Test
    fun `the runtimes a mount may name are the SDK's, and its verdict sends a blank one as 1`() {
        assertThat(SpiralPostWire.runtimes).containsExactlyElementsIn(names("supported_runtimes"))
        assertThat(SpiralPostWire.isRuntime("1")).isTrue()
        assertThat(SpiralPostWire.isRuntime("")).isFalse()
        assertThat(SpiralPostWire.isRuntime("2")).isFalse()
    }

    @Test
    fun `a method posts doesn't know is refused in the SDK's words, cut to 64 bytes on a character`() {
        // Every vector of a method that isn't one of the nine: the long ones and the cut on a character among them
        val unknown = vectors.getValue("bridge_request").jsonArray.map { it.jsonObject }.filter { vector ->
            val method = vector.getValue("method").jsonPrimitive.content
            !SpiralPostWire.isMethod(method) && vector["expect"]?.jsonObject?.get("message")?.jsonPrimitive?.content.orEmpty().startsWith("not granted: ")
        }
        assertThat(unknown.map { it.getValue("name").jsonPrimitive.content })
            .containsAtLeast("a long method is echoed cut to 64 bytes", "a long method is cut on a character")
        unknown.forEach { vector ->
            val method = vector.getValue("method").jsonPrimitive.content
            val expected = vector.getValue("expect").jsonObject.getValue("message").jsonPrimitive.content
            assertWithMessage(vector.getValue("name").jsonPrimitive.content).that(SpiralPostWire.notGranted(method)).isEqualTo(expected)
        }
    }

    @Test
    fun `a lone surrogate in an unknown method is echoed as U+FFFD, a pair kept`() {
        assertThat(SpiralPostWire.notGranted("a\uD800b")).isEqualTo("not granted: a\uFFFDb")
        assertThat(SpiralPostWire.notGranted("a\uDC00")).isEqualTo("not granted: a\uFFFD")
        assertThat(SpiralPostWire.notGranted("a\uD83D\uDE00")).isEqualTo("not granted: a\uD83D\uDE00")
        // 21 lone surrogates are 63 bytes as U+FFFD: a 22nd would split at 64
        assertThat(SpiralPostWire.notGranted("\uD800".repeat(30))).isEqualTo("not granted: " + "\uFFFD".repeat(21))
    }
}
