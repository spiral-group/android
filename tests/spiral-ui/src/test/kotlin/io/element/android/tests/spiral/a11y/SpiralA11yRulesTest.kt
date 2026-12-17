/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.tests.spiral.a11y

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/** Fixtures that break one rule each, so that a check which stopped working can't pass the previews silently. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpiralA11yRulesTest : RobolectricTest() {
    @Test
    fun `A1 finds a button with no label`() = assertRules(setOf("A1")) {
        Box(Modifier.size(56.dp).clickable {})
    }

    @Test
    fun `A2 finds a target under 48 dp`() = assertRules(setOf("A2")) {
        // No minimum touch target, as a button laid out by hand inside something that has to stay small
        CompositionLocalProvider(LocalViewConfiguration provides NoMinimumTouchTarget(LocalViewConfiguration.current)) {
            Box(Modifier.size(24.dp).semantics { contentDescription = "Close" }.clickable {})
        }
    }

    @Test
    fun `A3 finds two siblings with one label`() = assertRules(setOf("A3")) {
        Row {
            Box(Modifier.size(56.dp).semantics { contentDescription = "Delete" }.clickable {})
            Box(Modifier.size(56.dp).semantics { contentDescription = "Delete" }.clickable {})
        }
    }

    @Test
    fun `A4 finds a label that is a bare Matrix id`() = assertRules(setOf("A4")) {
        Box(Modifier.size(56.dp).semantics { contentDescription = "@alice:example.org" }.clickable {})
    }

    @Test
    fun `A5 finds a cut text, at a font scale over 1 only`() {
        val button: @Composable () -> Unit = {
            Box(Modifier.width(100.dp).height(48.dp).clickable {}) {
                BasicText("Notifications and sounds", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        assertRules(setOf("A5"), fontScale = 2f, content = button)
        assertRules(emptySet(), fontScale = 1f, content = button)
    }

    @Test
    fun `A5 finds a cut text outside any actionable node, a title or a notice's body`() {
        val title: @Composable () -> Unit = {
            Box(Modifier.width(100.dp)) {
                BasicText("Notifications and sounds", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        assertRules(setOf("A5"), fontScale = 2f, content = title)
        assertRules(emptySet(), fontScale = 1f, content = title)
    }

    @Test
    fun `A5 doesn't take a short text in a wide box for cut, whichever way Compose lays it out`() {
        // material3's Text of a String with no onTextLayout lays out on Compose's simple path, whose semantic layout spans the box
        // while the text draws narrower: a width overflow on paper, nothing cut on screen
        assertRules(emptySet(), fontScale = 2f) {
            Box(Modifier.width(300.dp)) { androidx.compose.material3.Text("Name") }
        }
        assertRules(emptySet(), fontScale = 2f) {
            Box(Modifier.width(300.dp)) { BasicText("Name", onTextLayout = {}) }
        }
    }

    @Test
    fun `A5 finds a single line wider than its box, clipped`() {
        assertRules(setOf("A5"), fontScale = 2f) {
            Box(Modifier.width(100.dp)) { BasicText("Notifications and sounds", softWrap = false, maxLines = 1) }
        }
        assertRules(setOf("A5"), fontScale = 2f) {
            Box(Modifier.width(100.dp)) { BasicText("Notifications and sounds", softWrap = false, maxLines = 1, onTextLayout = {}) }
        }
        assertRules(setOf("A5"), fontScale = 2f) {
            Box(Modifier.width(100.dp)) { androidx.compose.material3.Text("Notifications and sounds", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }

    @Test
    fun `A5 names a cut text once, with the label of the nearest actionable node around it`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Column(Modifier.semantics { contentDescription = "Poll" }.clickable {}) {
                    Box(Modifier.width(100.dp).height(48.dp).semantics { contentDescription = "Option" }.clickable {}) {
                        BasicText("Notifications and sounds", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    BasicText("Total votes: 10 and many more", Modifier.width(100.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        waitForIdle()
        val cuts = a11yFindings(cutsText = true, isScreen = fillsWindow()).filter { it.rule == "A5" }.map { it.label to it.text }
        assertThat(cuts).containsExactly(
            "Option, Notifications and sounds" to "Notifications and sounds",
            "Poll, Total votes: 10 and many more" to "Total votes: 10 and many more",
        )
    }

    @Test
    fun `A6 finds a screen with no heading`() = assertRules(setOf("A6")) {
        Column(Modifier.fillMaxSize()) {
            BasicText("Notifications")
        }
    }

    @Test
    fun `A6 takes a screen whose title is a heading`() = assertRules(emptySet()) {
        Column(Modifier.fillMaxSize()) {
            BasicText("Notifications", Modifier.semantics { heading() })
        }
    }

    @Test
    fun `A6 doesn't take a heading with nothing to say`() = assertRules(setOf("A6")) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.size(48.dp).semantics { heading() })
            BasicText("Notifications")
        }
    }

    @Test
    fun `A6 takes an invisible heading that says its label`() = assertRules(emptySet()) {
        Column(Modifier.fillMaxSize()) {
            Box(
                Modifier.size(48.dp).semantics(mergeDescendants = true) {
                    heading()
                    contentDescription = "Alice"
                }
            )
        }
    }

    @Test
    fun `A6 doesn't take a heading under a parent that clears its semantics, as a screen reader never meets it`() = assertRules(setOf("A6")) {
        Column(Modifier.fillMaxSize().clearAndSetSemantics { contentDescription = "Loading" }) {
            BasicText("Notifications", Modifier.semantics { heading() })
        }
    }

    @Test
    fun `A6 doesn't take a heading under a hidden ancestor`() = assertRules(setOf("A6")) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.semantics { hideFromAccessibility() }) {
                BasicText("Notifications", Modifier.semantics { heading() })
            }
        }
    }

    @Test
    fun `A6 asks no heading of a component's sample, which doesn't fill the window`() = assertRules(emptySet()) {
        Column {
            BasicText("Notifications")
        }
    }

    @Test
    fun `A7 finds a description that repeats the text beside it`() = assertRules(setOf("A7")) {
        Row(Modifier.semantics(mergeDescendants = true) {}) {
            Box(Modifier.size(24.dp).semantics { contentDescription = "Settings" })
            BasicText("Settings")
        }
    }

    @Test
    fun `A7 takes a text whose own description replaces it`() = assertRules(emptySet()) {
        Row(Modifier.semantics(mergeDescendants = true) {}) {
            BasicText("Olena", Modifier.semantics { contentDescription = "Olena" })
            BasicText("online")
        }
    }

    @Test
    fun `A7 takes a description that says something the text doesn't`() = assertRules(emptySet()) {
        Row(Modifier.semantics(mergeDescendants = true) {}) {
            Box(Modifier.size(24.dp).semantics { contentDescription = "Agent" })
            BasicText("Settings")
        }
    }

    @Test
    fun `A7 takes a hidden part that says the same words`() = assertRules(emptySet()) {
        Row(Modifier.semantics(mergeDescendants = true) {}) {
            Box(Modifier.size(24.dp).semantics { contentDescription = "Settings" }.semantics { hideFromAccessibility() })
            BasicText("Settings")
        }
    }

    @Test
    fun `A7 takes the words under a part that clears them`() = assertRules(emptySet()) {
        Row(Modifier.semantics(mergeDescendants = true) {}) {
            Box(Modifier.clearAndSetSemantics { contentDescription = "Settings" }) {
                BasicText("Settings")
            }
        }
    }

    @Test
    fun `A7 doesn't count a nested node that merges on its own, as a screen reader stops on it apart`() = assertRules(emptySet()) {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            BasicText("Settings")
            Box(Modifier.size(48.dp).clickable {}) {
                BasicText("Settings, more")
                Box(Modifier.size(24.dp).semantics { contentDescription = "Settings" })
            }
        }
    }

    @Test
    fun `A8 finds an editable field with a content description`() = assertRules(setOf("A8")) {
        BasicTextField(value = "My words", onValueChange = {}, modifier = Modifier.width(200.dp).semantics { contentDescription = "Greeting" })
    }

    @Test
    fun `an empty field named by its placeholder breaks no rule, and its typed words stay its text`() {
        val field: @Composable (String) -> Unit = { value ->
            BasicTextField(
                value = value,
                onValueChange = {},
                modifier = Modifier.width(200.dp).height(56.dp),
                decorationBox = { inner ->
                    Box {
                        if (value.isEmpty()) BasicText("Greeting")
                        inner()
                    }
                },
            )
        }
        assertRules(emptySet()) { field("") }
        assertRules(emptySet()) { field("My words") }
    }

    @Test
    fun `a link inside a text breaks no rule, as a screen reader reads it from the text`() = assertRules(emptySet()) {
        val text = buildAnnotatedString {
            append("Read the ")
            withLink(LinkAnnotation.Url("https://example.org")) { append("privacy policy") }
        }
        BasicText(text)
    }

    @Test
    fun `a labelled button of 48 dp breaks no rule`() = assertRules(emptySet()) {
        Column {
            Box(Modifier.size(48.dp).semantics { contentDescription = "Close" }.clickable {})
            Box(Modifier.size(48.dp).semantics { contentDescription = "Share" }.clickable {})
        }
    }

    private fun assertRules(rules: Set<String>, fontScale: Float = 1f, content: @Composable () -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) { content() }
        }
        waitForIdle()
        assertThat(a11yFindings(cutsText = fontScale > 1f, isScreen = fillsWindow()).map { it.rule }.toSet()).isEqualTo(rules)
    }

    private class NoMinimumTouchTarget(base: ViewConfiguration) : ViewConfiguration by base {
        override val minimumTouchTargetSize = DpSize.Zero
    }
}
