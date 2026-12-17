/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.designsystem.theme.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.talkBackStops
import org.junit.Test

/**
 * TalkBack reads a page's top bar before its content, whatever the content's shape (the TalkBack walk of 2026-12-04: Spiral's
 * pages, whose content starts under the bar, read Back, the title and the actions last).
 */
class ScaffoldTalkBackOrderTest : RobolectricTest() {
    @Test
    fun `content that scrolls under the bar is read after the bar`() = assertStops(listOf("Back", "Title", "Edit", "Activity", "Chats")) {
        Page { padding ->
            Column(modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                Button(text = "Activity", onClick = {})
                Button(text = "Chats", onClick = {})
            }
        }
    }

    @Test
    fun `a list under the bar is read after the bar`() = assertStops(listOf("Back", "Title", "Edit", "Row 1", "Row 2")) {
        Page { padding ->
            LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
                listOf("Row 1", "Row 2").forEach { row -> item { Button(text = row, onClick = {}) } }
            }
        }
    }

    @Test
    fun `content that doesn't scroll is read after the bar`() = assertStops(listOf("Back", "Title", "Edit", "Hello", "Start")) {
        Page { padding ->
            Column(modifier = Modifier.padding(padding)) {
                Text(text = "Hello")
                Button(text = "Start", onClick = {})
            }
        }
    }

    @Test
    fun `content that scrolls behind the bar, as Element's preference pages, is still read after the bar`() =
        assertStops(listOf("Back", "Title", "Edit", "Activity")) {
            Page { padding ->
                Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(padding)) {
                    Button(text = "Activity", onClick = {})
                }
            }
        }

    @Test
    fun `a list scrolled so that a row is cut by the bar's edge is read after the bar`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            ElementPreview {
                // Scrolled by a part of a row: the first row still shown is partly hidden under the bar's edge
                val scroll = with(LocalDensity.current) { ScrollState(initial = 100.dp.roundToPx()) }
                Page { padding ->
                    Column(modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(scroll)) {
                        List(30) { "Row $it" }.forEach { Button(text = it, onClick = {}, modifier = Modifier.testTag(it)) }
                    }
                }
            }
        }
        val stops = talkBackStops()
        assertThat(stops.take(3)).containsExactly("Back", "Title", "Edit").inOrder()
        val firstRow = onNodeWithTag(stops[3]).fetchSemanticsNode().boundsInRoot
        val nextRow = onNodeWithTag(stops[4]).fetchSemanticsNode().boundsInRoot
        assertThat(firstRow.top).isEqualTo(with(density) { 64.dp.toPx() })
        assertThat(firstRow.height).isLessThan(nextRow.height)
        // The row cut at the bottom edge whose words are out of view says nothing, as the emulator's walk of room details showed
        assertThat(stops.drop(3).filterNot { it.startsWith("Row ") || it.isEmpty() }).isEmpty()
    }

    @Test
    fun `the bottom bar, the snackbar and the floating button are read after the content`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            ElementPreview {
                Scaffold(
                    topBar = { TopAppBar(titleStr = "Title", navigationIcon = { BackButton(onClick = {}) }) },
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(selected = true, onClick = {}, icon = {}, label = { Text("Chats") })
                            NavigationBarItem(selected = false, onClick = {}, icon = {}, label = { Text("Feed") })
                        }
                    },
                    snackbarHost = { Snackbar(message = "Saved") },
                    floatingActionButton = {
                        FloatingActionButton(onClick = {}) { Icon(imageVector = CompoundIcons.Plus(), contentDescription = "Start chat") }
                    },
                ) { padding ->
                    Column(modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                        Button(text = "Activity", onClick = {})
                        Button(text = "Chats list", onClick = {})
                    }
                }
            }
        }
        val stops = talkBackStops()
        assertThat(stops.take(4)).containsExactly("Back", "Title", "Activity", "Chats list").inOrder()
        assertThat(stops.drop(4)).containsExactly("Chats", "Feed", "Saved", "Start chat")
    }

    @Test
    fun `content narrower than the page stays at the left edge in either direction, where Material puts it`() {
        for (direction in LayoutDirection.entries) {
            runAndroidComposeUiTest<ComponentActivity> {
                setContent {
                    CompositionLocalProvider(LocalLayoutDirection provides direction) {
                        ElementPreview {
                            Page { Text(text = "Narrow", modifier = Modifier.width(100.dp).testTag("narrow")) }
                        }
                    }
                }
                val root = onRoot().fetchSemanticsNode().boundsInRoot
                val narrow = onNodeWithTag("narrow").fetchSemanticsNode().boundsInRoot
                assertThat(narrow.left).isEqualTo(root.left)
            }
        }
    }

    private fun assertStops(expected: List<String>, content: @Composable () -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ElementPreview { content() } }
        assertThat(talkBackStops()).containsExactlyElementsIn(expected).inOrder()
    }
}

@Composable
private fun Page(content: @Composable (PaddingValues) -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                titleStr = "Title",
                navigationIcon = { BackButton(onClick = {}) },
                actions = { IconButton(onClick = {}) { Icon(imageVector = CompoundIcons.Edit(), contentDescription = "Edit") } },
            )
        },
        content = content,
    )
}
