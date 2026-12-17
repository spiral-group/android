/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.konsist

import com.google.common.truth.Truth.assertWithMessage
import com.lemonappdev.konsist.api.Konsist
import org.junit.Test

/**
 * The call core (`features/spiralcall/core`, K1–K3 § 4.1) holds no mutable state: every property and constructor
 * parameter is a `val` of a read-only type. Kotlin erases `MutableMap` and `Map` to the same JVM type, so the core's own
 * bytecode test can't tell them apart; the sources can. Locals inside a function may be mutable.
 */
class KonsistSpiralCallCoreTest {
    private val scope = Konsist.scopeFromDirectory("features/spiralcall/core/src/main")

    @Test
    fun `the call core's values are read-only`() {
        val properties = scope.properties(includeNested = true)
            .filter { it.isVar || it.type?.text?.let(::isMutableType) == true || it.value?.let(::buildsMutable) == true }
            .map { "${it.name} ${it.location}" }
        val parameters = scope.classes(includeNested = true).flatMap { it.constructors }.flatMap { it.parameters }
            .filter { it.isVar || it.isVal && isMutableType(it.type.text) }
            .map { "${it.name} ${it.location}" }
        assertWithMessage("properties").that(scope.properties(includeNested = true)).isNotEmpty()
        assertWithMessage("mutable state in the call core").that((properties + parameters).distinct()).isEmpty()
    }

    private fun isMutableType(text: String): Boolean =
        Regex("""^(Mutable\w*|ArrayList|HashMap|HashSet|LinkedHash\w+|ArrayDeque|StringBuilder|Array|\w+Array)\b""").containsMatchIn(text.trim())

    private fun buildsMutable(text: String): Boolean =
        Regex("""\b(mutable\w*Of|arrayListOf|hashMapOf|hashSetOf|linkedMapOf|linkedSetOf|arrayOf|\w+ArrayOf|toMutable\w+|StringBuilder|ArrayDeque)\b""")
            .containsMatchIn(text)
}
