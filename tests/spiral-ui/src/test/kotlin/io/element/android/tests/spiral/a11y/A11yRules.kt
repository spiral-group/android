/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.tests.spiral.a11y

import android.content.res.Configuration
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import sergio.sastre.composable.preview.scanner.android.AndroidComposablePreviewScanner
import sergio.sastre.composable.preview.scanner.android.AndroidPreviewInfo
import sergio.sastre.composable.preview.scanner.core.preview.ComposablePreview
import java.io.File

/**
 * One breach of a rule: [label] is the actionable node's merged label, [text] the cut text for A5 (its first [TEXT_KEY_LENGTH]
 * characters) and empty for the other rules. [detail] says more and takes no part in matching a known failure.
 */
data class Finding(val rule: String, val label: String, val text: String, val detail: String) {
    val key get() = Triple(rule, label, text)
}

const val TEXT_KEY_LENGTH = 60

/**
 * The rules A1–A6 of A9 § 3.6 over what the test shows now, [cutsText] says whether A5 applies (a font scale over 1) and [isScreen]
 * whether A6 does (the content fills the window, [fillsWindow]):
 * - A1 an actionable node (click, long click, toggle) has a label: text, content description or state description;
 * - A2 its touch bounds are at least 48 × 48 dp;
 * - A3 no two actionable siblings share the same label;
 * - A4 a label is never a bare Matrix id (user, room, alias, event);
 * - A5 no text of the drawn tree is cut off, an ellipsis included: a title, a notice's body, a button's label alike;
 * - A6 a screen has a heading a screen reader can jump to, its title: a node of the merged tree with `heading()` semantics, shown,
 *   under no hidden ancestor, and with a label to say (a silent heading names nothing);
 * - A7 a node a screen reader stops on says nothing twice: no two of the parts merged into it say the same words (an icon described
 *   with the words of the text beside it, «Settings, Settings»). A part says its description, or its text when it has none, as
 *   TalkBack reads each part;
 * - A8 an editable field has no content description: it would be read instead of the typed words, and a screen reader could neither
 *   step through them nor select one (ATF's EditableContentDescCheck). A field says its name with a label or a placeholder, as text.
 *
 * Labels come from the merged tree, which is what a screen reader hears; A5 reads the drawn tree, where a cleared child still shows.
 * An A5 finding's label is that of the nearest actionable node around the text, empty when there is none, so each cut text is one
 * finding. A node a SubcomposeLayout only measures, never places, is left out: nobody meets it.
 */
fun ComposeUiTest.a11yFindings(cutsText: Boolean, isScreen: Boolean): List<Finding> {
    val minPx = with(density) { 48.dp.toPx() } - 0.5f
    val actionable = onAllNodes(ACTIONABLE).fetchSemanticsNodes(atLeastOneRootRequired = false).filter { it.isShown() }
    val labels = actionable.associate { it.id to it.fullLabel() }
    return buildList {
        actionable.forEach { node ->
            val label = node.fullLabel()
            if (label.isBlank()) add(Finding("A1", "", "", "no label: ${node.describe()}"))
            val bounds = node.touchBoundsInRoot
            if (bounds.width < minPx || bounds.height < minPx) {
                val size = "${(bounds.width / density.density).toInt()}×${(bounds.height / density.density).toInt()} dp"
                add(Finding("A2", label, "", "small target $size"))
            }
            if (RAW_ID.matches(label)) add(Finding("A4", label, "", "a bare Matrix id"))
        }
        if (cutsText) {
            onAllNodes(HAS_TEXT_LAYOUT, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
                .filter { it.layoutInfo.isPlaced }
                .forEach { node ->
                    val label = node.selfAndAncestors().firstNotNullOfOrNull { labels[it.id] }.orEmpty()
                    node.overflowingTexts().forEach { (text, how) -> add(Finding("A5", label, text, how)) }
                }
        }
        // The merged tree, as a screen reader meets it: a heading under a parent that clears its semantics is gone there
        val headings = onAllNodes(IS_HEADING).fetchSemanticsNodes(atLeastOneRootRequired = false)
        if (isScreen && headings.none { it.isShownWithAncestors() && it.fullLabel().isNotBlank() }) {
            add(Finding("A6", "", "", "a screen with no heading: its title has no heading() semantics, or no label to say"))
        }
        val unmerged = onAllNodes(ANY, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).associateBy { it.id }
        onAllNodes(ANY).fetchSemanticsNodes(atLeastOneRootRequired = false)
            .filter { it.config.isMergingSemanticsOfDescendants && it.isShownWithAncestors() }
            .forEach { node ->
                val said = unmerged[node.id]?.spokenParts().orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
                said.groupBy { it.lowercase() }.values.firstOrNull { it.size > 1 }
                    ?.let { add(Finding("A7", node.fullLabel(), "", "says «${it.first()}» twice, from two of its parts")) }
            }
        onAllNodes(EDITABLE).fetchSemanticsNodes(atLeastOneRootRequired = false)
            .filter { it.isShown() && !it.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty() }
            .forEach { add(Finding("A8", it.fullLabel(), "", "an editable field with a content description: ${it.describe()}")) }
        actionable.filter { it.fullLabel().isNotBlank() }
            .groupBy { it.parent?.id to it.fullLabel() }
            .filterValues { it.size > 1 }
            .forEach { (k, nodes) -> add(Finding("A3", k.second, "", "the same label on ${nodes.joinToString { it.describe() }}")) }
    }.distinctBy { it.key to it.detail }
}

// A link inside a text (LinkAnnotation) is no node of its own for a screen reader: Compose gives it to accessibility services as a span
// of the text, which the text's links menu opens, so its label is the text's and an inline link has no target size of its own
private val ACTIONABLE = hasClickAction()
    .or(SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState))
    .or(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
    .and(SemanticsMatcher.keyNotDefined(SemanticsProperties.LinkTestMarker))

// A whole label that is a user id, room id, alias or event id
private val RAW_ID = Regex("""[@!#$][^\s:]+:\S+|\$[A-Za-z0-9_-]{43}""")

private fun SemanticsNode.isShown() = layoutInfo.isPlaced &&
    !config.contains(SemanticsProperties.HideFromAccessibility) &&
    !config.contains(SemanticsProperties.InvisibleToUser) &&
    boundsInRoot.width > 0f && boundsInRoot.height > 0f

/** Shown, and no ancestor hides it from a screen reader. */
private fun SemanticsNode.isShownWithAncestors() = isShown() && selfAndAncestors().none {
    it.config.contains(SemanticsProperties.HideFromAccessibility) || it.config.contains(SemanticsProperties.InvisibleToUser)
}

private val IS_HEADING = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

private val ANY = SemanticsMatcher("any node") { true }

private val EDITABLE = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)

/**
 * What each part merged into this node says, in the unmerged tree: its description, or else its text; hidden or unplaced parts say
 * nothing, and the descendants of a part that clears their semantics neither.
 */
private fun SemanticsNode.spokenParts(): List<String> {
    // A copy a SubcomposeLayout only measures is never placed, and nobody hears it
    if (!layoutInfo.isPlaced) return emptyList()
    if (config.contains(SemanticsProperties.HideFromAccessibility) || config.contains(SemanticsProperties.InvisibleToUser)) return emptyList()
    val own = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(", ")
        ?: config.getOrNull(SemanticsProperties.Text)?.joinToString(", ") { it.text }
    // A part that clears its descendants' semantics says only what it sets
    if (config.isClearingSemantics) return listOfNotNull(own)
    return listOfNotNull(own) + children.filter { !it.config.isMergingSemanticsOfDescendants }.flatMap { it.spokenParts() }
}

/**
 * Whether what the test shows fills the window's height, as a screen does. The activity's content wraps what is set into it, so a
 * component's sample (a row, a button, a sheet's body) is as tall as itself, and a screen (a Scaffold, a page) is as tall as the window.
 * The activity's own view is measured, so a dialog in a window of its own (a second root) changes nothing.
 */
fun AndroidComposeUiTest<ComponentActivity>.fillsWindow(): Boolean {
    val content = activity?.findViewById<ViewGroup>(android.R.id.content) ?: return false
    val shown = content.getChildAt(0) ?: return false
    return content.height > 0 && shown.height >= content.height
}

private val HAS_TEXT_LAYOUT = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)

private fun SemanticsNode.selfAndAncestors(): Sequence<SemanticsNode> = generateSequence(this) { it.parent }

/** The node's merged label: its own and its merged descendants' descriptions, texts and state. */
private fun SemanticsNode.fullLabel(): String = listOfNotNull(
    config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(", "),
    config.getOrNull(SemanticsProperties.Text)?.joinToString(", "),
    config.getOrNull(SemanticsProperties.EditableText)?.text,
    config.getOrNull(SemanticsProperties.StateDescription),
).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")

/**
 * This node's texts that are cut, each with how: «ellipsized» (lines dropped behind an ellipsis), «lines dropped» (lines
 * past the box or past its maxLines, without one) or «cut sideways» (a drawn line wider than the box). A box only a line's leading
 * overflows (the single letter of an avatar) cuts no glyph, so it isn't counted.
 *
 * Sideways is measured on the lines, not with [TextLayoutResult.didOverflowWidth]: a text Compose lays out on its simple path (a
 * String with no onTextLayout, as material3's Text) reports a semantic layout as wide as its box while it draws narrower, which
 * that flag takes for a cut.
 */
private fun SemanticsNode.overflowingTexts(): List<Pair<String, String>> {
    val results = mutableListOf<TextLayoutResult>()
    config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
    return results.mapNotNull { r ->
        val text = r.layoutInput.text.text.take(TEXT_KEY_LENGTH)
        val last = r.lineCount - 1
        when {
            !r.hasVisualOverflow || last < 0 -> null
            r.isLineEllipsized(last) -> text to "ellipsized"
            r.multiParagraph.didExceedMaxLines || (0..last).any { r.getLineBaseline(it) > r.size.height } -> text to "lines dropped"
            (0..last).maxOf { r.getLineRight(it) - r.getLineLeft(it) } > r.size.width + 0.5f -> text to "cut sideways"
            else -> null
        }
    }
}

private fun SemanticsNode.describe(): String {
    val actions = config.filter { it.key.name.startsWith("On") || it.key.name == "Role" }.joinToString { it.key.name }
    return "${config.getOrNull(SemanticsProperties.TestTag) ?: "node $id"} ($actions; parent ${parent?.id}) at $boundsInRoot"
}

/**
 * Every day preview of `:tests:spiral-ui`, Element's too, by a key that names each one: function, its name, its index among
 * parameters. A preview is Spiral's ([isSpirals]) when its function is named `Spiral*`, when the snapshot list names it
 * (`recorded.txt`), or when the file that declares it is Spiral's own ([SpiralSources]): a finding there is fixed, or listed in
 * `a11y-exceptions.txt` with its reason. A finding on Element's own screens is listed in `a11y-exceptions-element.txt`: upstream's
 * screens stay as upstream has them (AGENTS.md, «Keep Spiral beside Element»), and the list shows what a sync changes.
 */
object SpiralPreviews {
    val byKey: Map<String, ComposablePreview<AndroidPreviewInfo>> by lazy {
        candidates.filter { (key, p) -> SkippedPreviews.all.none { it.matches(key, p) } }
    }

    /** Every day preview the scanner finds. */
    val scanned: List<ComposablePreview<AndroidPreviewInfo>> by lazy {
        AndroidComposablePreviewScanner()
            .scanPackageTrees("io.element.android")
            .getPreviews()
            .filter { !it.methodName.endsWith("A11yPreview") }
            .filter { it.previewInfo.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES }
    }

    private val approved by lazy { File("recorded.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") } }

    fun isSpirals(p: ComposablePreview<AndroidPreviewInfo>) =
        p.methodName.startsWith("Spiral") || approved.any { p.methodName.startsWith(it) } || p.declaringClass in SpiralSources.fileClasses

    /**
     * Every preview, Element's and Spiral's, the skipped ones ([SkippedPreviews]) too, by its key. Upstream reuses names
     * (`ContentPreview`, `RootViewPreview`), so a key that more than one preview would have carries its file's class
     * (`RoomDetailsViewKt.ContentPreview_Day`), and the whole class when that is still shared.
     */
    val candidates: Map<String, ComposablePreview<AndroidPreviewInfo>> by lazy {
        val base = scanned.groupBy { p -> listOfNotNull(p.methodName, p.previewInfo.name.ifEmpty { null }, p.previewIndex?.toString()).joinToString("_") }
        val keyed = base.flatMap { (key, previews) ->
            if (previews.size == 1) return@flatMap listOf(key to previews.single())
            val short = previews.groupBy { "${it.declaringClass.substringAfterLast('.')}.$key" }
            short.flatMap { (k, ps) -> if (ps.size == 1) listOf(k to ps.single()) else ps.map { "${it.declaringClass}.$key" to it } }
        }
        val twice = keyed.groupBy({ it.first }, { it.second }).filterValues { it.size > 1 }.keys
        check(twice.isEmpty()) { "previews that no key tells apart: $twice" }
        keyed.toMap()
    }

    /** The font scales a preview is checked at: its own when it sets one, else 1.0 and 2.0. */
    fun fontScales(preview: ComposablePreview<AndroidPreviewInfo>): List<Float> =
        preview.previewInfo.fontScale.takeIf { it != 1f }?.let { listOf(it) } ?: listOf(1f, 2f)

    /**
     * Whether [preview] is declared in one of [namespaces], the modules' namespaces (`io.element.android.features.home.impl`), which
     * are their packages too. Where a class was loaded from doesn't say: the test's classpath has transformed jars of Gradle's cache.
     */
    fun declaredIn(preview: ComposablePreview<AndroidPreviewInfo>, namespaces: List<String>) =
        namespaces.any { preview.declaringClass.startsWith("$it.") }
}

/**
 * The Kotlin files of Spiral's, as the classes their top-level functions compile into (`io.element.android.features.agents.impl.tab.
 * AgentsTabViewKt`): every `src/main/kotlin` file under `features/` and `libraries/` that carries Spiral's copyright line, that
 * sits in a `spiral` package (a file made from Element's, «Modified 2026 by the Spiral authors»), or that is Element's changed in
 * place: it carries an `AGENT-PLATFORM` line or differs from the upstream tag ([changedFromUpstream]). The test runs in `tests/spiral-ui`,
 * so the checkout is two folders up.
 */
object SpiralSources {
    private const val HEADER = "Copyright 2026 the Spiral authors."
    private val PACKAGE = Regex("""^package\s+([\w.]+)""", RegexOption.MULTILINE)

    /** Each file's class, with its text. */
    val files: Map<String, String> by lazy {
        listOf("features", "libraries").map { File("../..", it) }.filter { it.isDirectory }.flatMap { top ->
            top.walkTopDown()
                .onEnter { it.name != "build" && !it.name.startsWith(".") }
                .filter { it.isFile && it.extension == "kt" && it.invariantSeparatorsPath.contains("/src/main/kotlin/") }
                .mapNotNull { file ->
                    val text = file.readText()
                    val pkg = PACKAGE.find(text)?.groupValues?.get(1) ?: return@mapNotNull null
                    val path = file.relativeTo(File("../..")).invariantSeparatorsPath
                    // Spiral's own file, one made from Element's, or Element's changed in place (its AGENT-PLATFORM lines, or a
                    // difference from the upstream tag): a finding there may be Spiral's, so it is fixed or listed with Spiral's
                    val isSpirals = HEADER in text.take(HEADER_WINDOW) || "spiral" in pkg.split(".") ||
                        "AGENT-PLATFORM" in text || path in changedFromUpstream
                    if (isSpirals) "$pkg.${file.nameWithoutExtension}Kt" to text else null
                }
                .toList()
        }.toMap()
    }

    val fileClasses: Set<String> get() = files.keys

    /**
     * Element's tag this tree is on. The tree check, `check_tree.py`, refuses a tree where its own UPSTREAM differs, so an upstream sync
     * moves both; the published tree has this file and not that one.
     */
    const val UPSTREAM = "v26.11.1"

    /**
     * The files under `features/` and `libraries/` that differ from [UPSTREAM], as paths from the checkout's root. A git that fails
     * fails the test: an empty answer would file Spiral's changes as Element's.
     */
    val changedFromUpstream: Set<String> by lazy {
        val process = ProcessBuilder("git", "diff", "--name-only", "--no-renames", UPSTREAM, "--", "features", "libraries")
            .directory(File("../.."))
            .start()
        val out = process.inputStream.bufferedReader().readText()
        val err = process.errorStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "git diff $UPSTREAM failed: $err" }
        out.lines().filter { it.isNotBlank() }.toSet()
    }

    private const val HEADER_WINDOW = 200
}

/**
 * A preview that the check can't lay out, `File.kt|function|reason` in `src/test/resources/a11y-skipped.txt`, where the function
 * may be one case's key (`MessagesViewPreview_Day_12`): a Spiral preview's state is checked by another preview (the reason names
 * it). A line that names no preview fails SpiralA11yKnownFailuresTest.
 */
object SkippedPreviews {
    data class Skip(val file: String, val function: String, val reason: String) {
        fun matches(key: String, preview: ComposablePreview<AndroidPreviewInfo>) =
            (preview.methodName == function || key == function || key.endsWith(".$function")) &&
                preview.declaringClass.substringAfterLast('.').removeSuffix("Kt") + ".kt" == file
    }

    val all: List<Skip> by lazy {
        val text = SkippedPreviews::class.java.getResource("/a11y-skipped.txt")?.readText().orEmpty()
        text.lines().filter { it.isNotBlank() && !it.trimStart().startsWith("#") }.map { line ->
            val parts = line.split("|", limit = 3).map { it.trim() }
            Skip(parts[0], parts.getOrElse(1) { "" }, parts.getOrElse(2) { "" })
        }
    }
}

/**
 * A sample that stacks a component's cases in one column, `function|reason` in `src/test/resources/a11y-stacked-samples.txt`: the
 * app shows them in a scrolling list, so [SpiralA11yTest] lays it out in a window tall enough for all of them, [STACKED_HEIGHT_DP],
 * instead of cutting the last cases off at a phone's height. A screen is never one: one cut at a phone's height is cut on a phone.
 */
object StackedSamples {
    const val STACKED_HEIGHT_DP = 4000

    /** The lines, each a function name and its reason. */
    val all: List<Pair<String, String>> by lazy {
        val text = StackedSamples::class.java.getResource("/a11y-stacked-samples.txt")?.readText().orEmpty()
        text.lines().filter { it.isNotBlank() && !it.trimStart().startsWith("#") }.map { line ->
            line.substringBefore("|").trim() to line.substringAfter("|", missingDelimiterValue = "").trim()
        }
    }

    fun isStacked(preview: ComposablePreview<AndroidPreviewInfo>) = all.any { it.first == preview.methodName }
}

/**
 * A known failure, `preview|fontScale|rule|label|text|reason`, of a Spiral preview or, [isElements], of Element's: one finding,
 * every field but the reason compared whole (`\n` stands for a line break); a finding the case has twice is listed twice. The
 * text is A5's cut text, its first [TEXT_KEY_LENGTH] characters, and empty for the other rules.
 */
class KnownFailure(val line: String, val isElements: Boolean = false) {
    private val parts = line.split("|")
    val preview = parts[0].trim()
    val fontScale = parts.getOrNull(1)?.trim()?.toFloatOrNull()
    val rule = parts.getOrNull(2)?.trim().orEmpty()
    private val label = parts.getOrNull(3)?.replace("\\n", "\n").orEmpty()
    private val text = parts.getOrNull(4)?.replace("\\n", "\n").orEmpty()

    /** What is wrong with the line itself, or null. */
    val problem: String? = when {
        parts.size != 6 -> "needs preview|fontScale|rule|label|text|reason"
        fontScale == null -> "the font scale is a number, never *"
        rule !in listOf("A1", "A2", "A3", "A4", "A5", "A6", "A7", "A8") -> "no rule $rule"
        "*" in listOf(label, text) -> "a label or a text is written whole, never *"
        isCut(rule) != text.isNotEmpty() -> "A5, and only A5, names the cut text"
        parts[5].isBlank() -> "needs its reason"
        else -> null
    }

    val key get() = Triple(rule, label, text)

    fun matches(f: Finding) = f.key == key

    private fun isCut(rule: String) = rule == "A5"

    companion object {
        /** Spiral's known failures (`a11y-exceptions.txt`), then Element's (`a11y-exceptions-element.txt`). */
        val all: List<KnownFailure> by lazy { read("/a11y-exceptions.txt", isElements = false) + read("/a11y-exceptions-element.txt", isElements = true) }

        private fun read(name: String, isElements: Boolean): List<KnownFailure> {
            val text = KnownFailure::class.java.getResource(name)?.readText().orEmpty()
            return text.lines().filter { it.isNotBlank() && !it.trimStart().startsWith("#") }.map { KnownFailure(it, isElements) }
        }
    }
}
