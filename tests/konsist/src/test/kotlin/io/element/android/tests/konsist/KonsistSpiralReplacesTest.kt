/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.konsist

import com.google.common.truth.Truth.assertThat
import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.declaration.KoClassDeclaration
import org.junit.Test

/**
 * A class of ours in the place of one of Element's (`replaces = [X::class]`) is `@SingleIn` when X is. That is part of what it promises:
 * a lock or a cache inside it is one for the app only while the class is. Without it each class that asks gets its own (2026-12-28: two
 * push registrations at once, each past a lock of its own, and a phone whose pushes were all dropped).
 */
class KonsistSpiralReplacesTest {
    private val classes = Konsist.scopeFromProduction().classes()

    @Test
    fun `a class that replaces a single one is single too`() {
        val single = classes.filter { it.hasSingleIn() }.map { it.name }.toSet()
        val replacing = classes.mapNotNull { declaration ->
            val replaced = declaration.annotations
                .flatMap { REPLACES.findAll(it.text) }
                .flatMap { CLASS.findAll(it.groupValues[1]) }
                .map { it.groupValues[1] }
            if (replaced.isEmpty()) null else declaration to replaced
        }
        // The rule reads something: Spiral replaces a score of Element's classes
        assertThat(replacing.size).isAtLeast(10)
        assertThat(
            replacing
                .filter { (ours, replaced) -> !ours.hasSingleIn() && replaced.any { it in single } }
                .map { (ours, _) -> ours.name }
        ).isEmpty()
    }

    private fun KoClassDeclaration.hasSingleIn() = annotations.any { it.name == "SingleIn" }

    private companion object {
        val REPLACES = Regex("""replaces\s*=\s*\[([^\]]*)]""")
        val CLASS = Regex("""(\w+)::class""")
    }
}
