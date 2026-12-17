/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.konsist

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.lemonappdev.konsist.api.Konsist
import org.junit.Test

/**
 * Every client the app builds gets Spiral's settings: the «Not translated» marker silent (the SDK's `docs/silent-event-types.md`). A
 * sign-in client can become the session's, and push uses the session's client, so a builder without them is a marker that wakes a phone.
 */
class KonsistSpiralClientBuilderTest {
    private val settings = Regex("""\.spiralClientSettings\(\)""")

    /** One function or property that may make builders: where it is, its own text, and its file's. */
    private class Maker(val where: String, val text: String, val fileText: String)

    /**
     * The builders [maker] makes: `ClientBuilder()`, or a `provide()` of a [ClientBuilderProvider] under whatever name its file gives it
     * (a constructor parameter, a property, a lambda's `::provide`).
     */
    private fun builders(maker: Maker): Int {
        val providers = Regex("""\b(\w+)\s*:\s*ClientBuilderProvider\b""").findAll(maker.fileText).map { it.groupValues[1] }.toSet()
        val provided = providers.sumOf { name -> Regex("""\b${Regex.escape(name)}\s*(\.|::)\s*provide\b""").findAll(maker.text).count() }
        return Regex("""\bClientBuilder\(\)""").findAll(maker.text).count() + provided
    }

    /** The makers that make more builders than they give Spiral's settings: each builder needs its own call. */
    private fun bare(makers: List<Maker>): List<String> = makers.filter { builders(it) > settings.findAll(it.text).count() }.map { it.where }

    @Test
    fun `every function or property that makes a client builder gives each one Spiral's settings`() {
        val scope = Konsist.scopeFromProduction()
        val functions = scope.functions(includeNested = true, includeLocal = true).map {
            Maker("${it.containingFile.name}.${it.name}", it.text, it.containingFile.text)
        }
        val properties = scope.properties(includeNested = true).map { Maker("${it.containingFile.name}.${it.name}", it.text, it.containingFile.text) }
        val makers = functions + properties
        // The provider itself only makes the builder its callers set up
        val making = makers.filter { builders(it) > 0 }.filterNot { it.where.startsWith("ClientBuilderProvider.") }
        assertWithMessage("no function makes a client builder").that(making.map { it.where.substringAfter('.') })
            .containsAtLeast("getBaseClientBuilder", "check")
        assertWithMessage("a client builder without its own .spiralClientSettings()").that(bare(making)).isEmpty()
    }

    @Test
    fun `a builder is seen under any provider name, in a property, and two builders need two settings calls`() {
        val file = "class F(private val clientBuilderProvider: ClientBuilderProvider, private val builders: ClientBuilderProvider)"
        fun maker(text: String) = Maker("F.x", text, "$file\n$text")
        assertThat(bare(listOf(maker("fun a() = clientBuilderProvider.provide().spiralClientSettings()")))).isEmpty()
        // Another name for the provider
        assertThat(bare(listOf(maker("fun a() = builders.provide().serverName(x)")))).containsExactly("F.x")
        assertThat(bare(listOf(maker("fun a() = builders.provide().spiralClientSettings()")))).isEmpty()
        assertThat(bare(listOf(maker("val make = builders::provide")))).containsExactly("F.x")
        // A property's initialiser
        assertThat(bare(listOf(maker("private val builder = ClientBuilder().homeserverUrl(url)")))).containsExactly("F.x")
        assertThat(bare(listOf(maker("private val builder = ClientBuilder().spiralClientSettings()")))).isEmpty()
        // Two builders, one call
        val two = "fun a() { val x = ClientBuilder().spiralClientSettings(); val y = builders.provide().serverName(s) }"
        assertThat(bare(listOf(maker(two)))).containsExactly("F.x")
        // Something else's provide() is not a builder
        assertThat(bare(listOf(maker("fun a() = otherProvider.provide()")))).isEmpty()
    }
}
