/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.konsist

import com.google.common.truth.Truth.assertWithMessage
import com.lemonappdev.konsist.api.Konsist
import org.junit.Test
import java.io.File

/**
 * Compound's direction icons (chevrons, arrows) are `autoMirrored`: they turn by themselves in a right-to-left language. A flip of ours
 * on top turns them back, so in Arabic a forward chevron pointed right (the 1.0.0 accessibility pass, `crop-rtl-agents.png`). JVM previews
 * didn't show it, so the rule is checked here: no `Icon` or `Image` that shows an autoMirrored Compound icon is flipped by its modifier.
 * A flip anywhere else (a swipe's direction, a camera's mirror) is not this rule's business.
 */
class KonsistSpiralMirroringTest {
    @Test
    fun `no autoMirrored Compound icon is flipped by hand`() {
        val mirrored = autoMirroredIcons()
        assertWithMessage("Compound's drawables are found").that(mirrored).contains("ChevronRight")
        val flipped = Konsist.scopeFromProduction().files.flatMap { file ->
            file.functions(includeNested = true, includeLocal = true)
                .filter { function -> flippedIcons(function.text, mirrored).isNotEmpty() }
                .map { function -> "${file.path.substringAfterLast('/')}: ${function.name}" }
        }
        assertWithMessage("Compound's direction icons mirror themselves (autoMirrored); drop the flip on their modifier").that(flipped).isEmpty()
    }

    @Test
    fun `the rule sees the flips it forbids and nothing else`() {
        val mirrored = setOf("ChevronRight")
        // main's three sites before the fix
        val agentCardRow = """
            val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            Icon(
                imageVector = CompoundIcons.ChevronRight(),
                contentDescription = null,
                modifier = modifier.scale(scaleX = if (isRtl) -1f else 1f, scaleY = 1f),
            )
        """.trimIndent()
        val catalogChevron = """
            Icon(imageVector = CompoundIcons.ChevronRight(), contentDescription = null, tint = tint,
                modifier = modifier.size(size).graphicsLayer { scaleX = if (isRtl) -1f else 1f })
        """.trimIndent()
        val yoursRow = "Icon(CompoundIcons.ChevronRight(), null, modifier = Modifier.size(16.dp).scale(scaleX = if (isRtl) -1f else 1f, scaleY = 1f))"
        assertWithMessage("scale(scaleX = …)").that(flippedIcons(agentCardRow, mirrored)).isNotEmpty()
        assertWithMessage("graphicsLayer scaleX").that(flippedIcons(catalogChevron, mirrored)).isNotEmpty()
        assertWithMessage("a row's chevron").that(flippedIcons(yoursRow, mirrored)).isNotEmpty()
        assertWithMessage("scale(-1f, 1f)").that(flippedIcons("Image(CompoundIcons.ChevronRight(), null, Modifier.scale(-1f, 1f))", mirrored))
            .isNotEmpty()
        assertWithMessage("rotationY").that(flippedIcons("Icon(CompoundIcons.ChevronRight(), null, Modifier.graphicsLayer { rotationY = 180f })", mirrored))
            .isNotEmpty()

        // A swipe's direction in the same function as the plain chevron
        val swipe = """
            val dx = delta * if (isRtl) -1f else 1f
            val scaleX = if (isRtl) -1f else 1f
            Icon(CompoundIcons.ChevronRight(), null, modifier = Modifier.offset { IntOffset((dx * scaleX).roundToInt(), 0) })
        """.trimIndent()
        assertWithMessage("a float multiplier").that(flippedIcons(swipe, mirrored)).isEmpty()
        // A front camera's mirror beside the chevron
        val camera = """
            Image(bitmap = frame, contentDescription = null, modifier = Modifier.graphicsLayer { scaleX = -1f })
            Icon(CompoundIcons.ChevronRight(), null)
        """.trimIndent()
        assertWithMessage("a camera mirror").that(flippedIcons(camera, mirrored)).isEmpty()
        assertWithMessage("an icon that doesn't mirror itself").that(flippedIcons("Icon(CompoundIcons.Admin(), null, Modifier.scale(-1f, 1f))", mirrored))
            .isEmpty()
        assertWithMessage("a size").that(flippedIcons("Icon(CompoundIcons.ChevronRight(), null, Modifier.scale(1.2f))", mirrored)).isEmpty()
    }

    private companion object {
        val ICON_CALL = Regex("""(?<![\w.])(Icon|Image)\s*\(""")
        val COMPOUND_ICON = Regex("""CompoundIcons\.(\w+)\s*\(""")
        val FLIPS = listOf(
            Regex("""scaleX\s*=\s*[^,\n}]*-\s*1f"""),
            Regex("""\.scale\(\s*-\s*1f"""),
            Regex("""rotationY\s*=\s*[^,\n}]*180f"""),
        )

        /** The calls of [text] to `Icon` or `Image` that show one of [mirrored] (Compound's autoMirrored icons) and flip it. */
        fun flippedIcons(text: String, mirrored: Set<String>): List<String> = ICON_CALL.findAll(text)
            .mapNotNull { call -> arguments(text, call.range.last) }
            .filter { arguments -> COMPOUND_ICON.findAll(arguments).any { it.groupValues[1] in mirrored } }
            .filter { arguments -> FLIPS.any { it.containsMatchIn(arguments) } }
            .toList()

        /** What stands between the parenthesis at [open] and the one that closes it. */
        fun arguments(text: String, open: Int): String? {
            var depth = 0
            for (i in open until text.length) {
                when (text[i]) {
                    '(' -> depth++
                    ')' -> if (--depth == 0) return text.substring(open + 1, i)
                }
            }
            return null
        }

        /** `CompoundIcons` names whose drawable turns by itself in a right-to-left language (`ic_compound_chevron_right` → `ChevronRight`). */
        fun autoMirroredIcons(): Set<String> {
            val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
            return File(root, "libraries/compound/src/main/res/drawable").listFiles().orEmpty()
                .filter { it.name.startsWith("ic_compound_") && it.readText().contains("""android:autoMirrored="true"""") }
                .map { file ->
                    file.nameWithoutExtension.removePrefix("ic_compound_").split('_').joinToString("") { part -> part.replaceFirstChar(Char::uppercase) }
                }
                .toSet()
        }
    }
}
