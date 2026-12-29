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

        assertWithMessage("scale(if (isRtl) -1f else 1f, 1f)")
            .that(flippedIcons("Icon(CompoundIcons.ChevronRight(), null, Modifier.scale(if (isRtl) -1f else 1f, 1f))", mirrored))
            .isNotEmpty()
        // The flip made once, in a modifier of its own, then given to the icon
        val flipInVariable = """
            val flip = Modifier.scale(scaleX = if (isRtl) -1f else 1f, scaleY = 1f)
            Icon(CompoundIcons.ChevronRight(), null, modifier = flip.size(16.dp))
        """.trimIndent()
        assertWithMessage("a flip in a modifier variable").that(flippedIcons(flipInVariable, mirrored)).isNotEmpty()
        val flipInBlock = """
            val mirror = Modifier.graphicsLayer {
                scaleX = if (isRtl) -1f else 1f
            }
            Image(CompoundIcons.ChevronRight(), null, mirror)
        """.trimIndent()
        assertWithMessage("a flip in a modifier variable over lines").that(flippedIcons(flipInBlock, mirrored)).isNotEmpty()

        val chained = """
            val flip = Modifier
                .size(16.dp)
                .scale(-1f, 1f)
            Icon(CompoundIcons.ChevronRight(), null, modifier = flip)
        """.trimIndent()
        assertWithMessage("a flip at the end of a chained modifier variable").that(flippedIcons(chained, mirrored)).isNotEmpty()
        val breakAfterEquals = """
            val flip =
                Modifier.scale(scaleX = if (isRtl) -1f else 1f, scaleY = 1f)
            Icon(CompoundIcons.ChevronRight(), null, modifier = flip)
        """.trimIndent()
        assertWithMessage("a modifier variable whose value starts on the next line").that(flippedIcons(breakAfterEquals, mirrored)).isNotEmpty()
        assertWithMessage("scale(-1.0f, 1f)").that(flippedIcons("Icon(CompoundIcons.ChevronRight(), null, Modifier.scale(-1.0f, 1f))", mirrored))
            .isNotEmpty()
        // The flip kept as a number, given to the icon's scale
        val signVariable = """
            val sx = if (isRtl) -1f else 1f
            Icon(CompoundIcons.ChevronRight(), null, Modifier.scale(sx, 1f))
        """.trimIndent()
        assertWithMessage("a flip kept as a number").that(flippedIcons(signVariable, mirrored)).isNotEmpty()
        val signInLayer = """
            val sx: Float = if (isRtl) -1.0f else 1.0f
            Icon(CompoundIcons.ChevronRight(), null, Modifier.graphicsLayer { scaleX = sx })
        """.trimIndent()
        assertWithMessage("a flip kept as a number, in a graphics layer").that(flippedIcons(signInLayer, mirrored)).isNotEmpty()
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
        // A chained modifier that doesn't flip, before a statement of its own that does something else
        val chainedPlain = """
            val size = Modifier
                .size(16.dp)
            val sx = if (isRtl) -1f else 1f
            Icon(CompoundIcons.ChevronRight(), null, modifier = size)
            Box(Modifier.scale(sx, 1f))
        """.trimIndent()
        assertWithMessage("a plain chained modifier, and a number flip given to another view").that(flippedIcons(chainedPlain, mirrored)).isEmpty()
        assertWithMessage("a vertical flip").that(flippedIcons("Icon(CompoundIcons.ChevronRight(), null, Modifier.scale(1f, -1f))", mirrored))
            .isEmpty()
        // A modifier variable that flips, given to something else than the icon
        val flipElsewhere = """
            val flip = Modifier.scale(scaleX = -1f, scaleY = 1f)
            Image(bitmap = frame, contentDescription = null, modifier = flip)
            Icon(CompoundIcons.ChevronRight(), null, modifier = flipped)
        """.trimIndent()
        assertWithMessage("a flip given to another view, and a name that only starts the same").that(flippedIcons(flipElsewhere, mirrored)).isEmpty()
    }

    private companion object {
        val ICON_CALL = Regex("""(?<![\w.])(Icon|Image)\s*\(""")
        val COMPOUND_ICON = Regex("""CompoundIcons\.(\w+)\s*\(""")

        // A sign that turns: `-1f`, `-1.0f`
        const val SIGN = """-\s*1(?:\.0+)?f"""

        // scale's first argument, scaleX, by position (named too), up to [value]: `-1f`, or a choice that may be it (`if (isRtl) -1f else 1f`)
        fun scaleXOf(value: String) = Regex("""\.scale\(\s*(?!scaleY\b)(?:[^,()]|\([^()]*\))*?$value""")

        val FLIPS = listOf(
            Regex("""scaleX\s*=\s*[^,\n}]*$SIGN"""),
            scaleXOf(SIGN),
            Regex("""rotationY\s*=\s*[^,\n}]*180f"""),
        )
        val VARIABLE = Regex("""\bva[lr]\s+(\w+)\s*(?::\s*[\w.<>?]+\s*)?=""")

        /**
         * The calls of [text] to `Icon` or `Image` that show one of [mirrored] (Compound's autoMirrored icons) and flip it, in their own
         * arguments, through a variable of [text] that holds a flip (`val flip = Modifier.scale(…)`), or through one that holds a sign
         * given to their scale (`val sx = if (isRtl) -1f else 1f` … `.scale(sx, 1f)`).
         */
        fun flippedIcons(text: String, mirrored: Set<String>): List<String> {
            val flips = variables(text) { FLIPS.any { flip -> flip.containsMatchIn(it) } }.map { Regex("""(?<![\w.])${Regex.escape(it)}(?!\w)""") } +
                variables(text) { Regex(SIGN).containsMatchIn(it) }.flatMap { name ->
                    val word = """(?<![\w.])${Regex.escape(name)}(?!\w)"""
                    listOf(Regex("""scaleX\s*=\s*[^,\n}]*$word"""), scaleXOf(word))
                } +
                FLIPS
            return ICON_CALL.findAll(text)
                .mapNotNull { call -> arguments(text, call.range.last) }
                .filter { arguments -> COMPOUND_ICON.findAll(arguments).any { it.groupValues[1] in mirrored } }
                .filter { arguments -> flips.any { it.containsMatchIn(arguments) } }
                .toList()
        }

        /** The names of [text]'s variables whose value, what follows their `=` to the end of its statement, is [what]. */
        fun variables(text: String, what: (String) -> Boolean): List<String> = VARIABLE.findAll(text)
            .filter { declaration -> what(statement(text, declaration.range.last + 1)) }
            .map { it.groupValues[1] }
            .toList()

        /**
         * From [start] to the end of its statement: a line's end outside any bracket, unless the statement goes on (nothing yet, or the
         * line ends with `=`), or the next line with something on it carries a call chain on (starts with `.`).
         */
        fun statement(text: String, start: Int): String {
            var depth = 0
            for (i in start until text.length) {
                when (text[i]) {
                    '(', '{', '[' -> depth++
                    ')', '}', ']' -> if (--depth < 0) return text.substring(start, i)
                    '\n' -> if (depth == 0 && !goesOn(text, start, i)) return text.substring(start, i)
                }
            }
            return text.substring(start)
        }

        private fun goesOn(text: String, start: Int, lineEnd: Int): Boolean {
            val sofar = text.substring(start, lineEnd).trimEnd()
            if (sofar.isBlank() || sofar.endsWith('=')) return true
            return text.substring(lineEnd + 1).trimStart().startsWith('.')
        }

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
