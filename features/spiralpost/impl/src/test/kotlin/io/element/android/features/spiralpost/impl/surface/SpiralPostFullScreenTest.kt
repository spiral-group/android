/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.TextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.impl.registry.SpiralPostLiveState
import io.element.android.features.spiralpost.impl.registry.SpiralPostLiveState.Phase
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Rule
import org.junit.Test

/** W9 § 4.8: the viewer's words and ways out, and the disc that opens it, shown only while the app shows in its row. */
class SpiralPostFullScreenTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var closes = 0

    private fun showViewer() = rule.setContent {
        SpiralPostFullScreen(sender = viewerSender("@alice:server.org", "Alice", null), onClose = { closes++ }) { modifier ->
            Box(modifier.testTag("post"))
        }
    }

    @Test
    fun `the header names the sender as a heading, never the post, and the shield line stays under the post`() = with(rule) {
        showViewer()
        val name = onNode(hasText("Alice")).fetchSemanticsNode()
        assertThat(name.config.contains(SemanticsProperties.Heading)).isTrue()
        onNode(hasText(activity.getString(SpiralStrings.spiral_app_viewer_subtitle))).assertExists()
        onNode(hasText(activity.getString(SpiralStrings.spiral_app_viewer_banner))).assertExists()
        // The post takes what is left between them
        val post = onNodeWithTag("post").fetchSemanticsNode().boundsInRoot
        val banner = onNode(hasText(activity.getString(SpiralStrings.spiral_app_viewer_banner))).fetchSemanticsNode().boundsInRoot
        assertThat(post.bottom).isAtMost(banner.top)
        assertThat(post.top).isAtLeast(name.boundsInRoot.bottom)
        Unit
    }

    // I7 § 1.4: a catalogue template tried before it is sent is our own code that nobody sent (iOS `SpiralAppViewerChrome`, no author)
    @Test
    fun `a template tried from the catalogue is named by its title, with the try line and no sender or shield line`() = with(rule) {
        setContent {
            SpiralPostFullScreen(sender = viewerSender("@me:server.org", "Me", null), onClose = { closes++ }, rehearsalTitle = "Wheel of fortune") {
                Box(it.testTag("post"))
            }
        }

        val title = onNode(hasText("Wheel of fortune")).fetchSemanticsNode()
        assertThat(title.config.contains(SemanticsProperties.Heading)).isTrue()
        onNode(hasText("Me")).assertDoesNotExist()
        onNode(hasText(activity.getString(SpiralStrings.spiral_app_viewer_subtitle))).assertDoesNotExist()
        onNode(hasText(activity.getString(SpiralStrings.spiral_app_viewer_banner))).assertDoesNotExist()
        val banner = onNode(hasText(activity.getString(SpiralStrings.screen_interactive_catalog_preview_try)), useUnmergedTree = true).fetchSemanticsNode()
        assertThat(onNodeWithTag("post").fetchSemanticsNode().boundsInRoot.bottom).isAtMost(banner.boundsInRoot.top)
        onNode(hasContentDescription(activity.getString(CommonStrings.action_close)) and hasClickAction()).performClick()
        assertThat(closes).isEqualTo(1)
    }

    @Test
    fun `the close button closes the viewer, Back being the timeline's (SpiralPostViewerBackTest)`() = with(rule) {
        showViewer()
        onNode(hasContentDescription(activity.getString(CommonStrings.action_close)) and hasClickAction()).performClick()
        assertThat(closes).isEqualTo(1)
    }

    @Test
    fun `opening takes the keyboard's focus from the screen under it and names itself to a screen reader`() = with(rule) {
        var isOpen by mutableStateOf(false)
        setContent {
            Box {
                TextField(value = "", onValueChange = {}, modifier = Modifier.testTag("composer"))
                if (isOpen) {
                    SpiralPostFullScreen(sender = viewerSender("@alice:server.org", "Alice", null), onClose = {}) { modifier -> Box(modifier) }
                }
            }
        }
        onNodeWithTag("composer").performClick().assertIsFocused()
        isOpen = true
        waitForIdle()
        onNodeWithTag("composer").assertIsNotFocused()
        val subtitle = activity.getString(SpiralStrings.spiral_app_viewer_subtitle)
        onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, subtitle)).assertExists()
        Unit
    }

    @Test
    fun `typing after it opens reaches no View under it, as the room's composer is one`() = with(rule) {
        var isOpen by mutableStateOf(false)
        lateinit var composer: EditText
        setContent {
            Box {
                AndroidView(factory = { EditText(it).also { field -> composer = field } })
                if (isOpen) {
                    SpiralPostFullScreen(sender = viewerSender("@alice:server.org", "Alice", null), onClose = {}) { modifier -> Box(modifier) }
                }
            }
        }
        runOnIdle {
            composer.requestFocus()
            composer.setText("Before")
            assertThat(composer.hasFocus()).isTrue()
        }
        isOpen = true
        waitForIdle()
        runOnIdle {
            for (code in intArrayOf(KeyEvent.KEYCODE_H, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_I)) typeAsTheWindow(code)
        }
        runOnIdle {
            assertThat(composer.hasFocus()).isFalse()
            assertThat(composer.text.toString()).isEqualTo("Before")
            // Room code asking for the composer's focus while the viewer is open doesn't get it
            composer.requestFocus()
        }
        runOnIdle {
            assertThat(composer.hasFocus()).isFalse()
        }
    }

    @Test
    fun `system keys go to the window, Escape closes, text keys stay in the viewer`() = with(rule) {
        showViewer()
        waitForIdle()
        runOnIdle {
            // Asked of the screen's content, before the window's own handling (which takes volume keys itself)
            val content = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            fun consumed(code: Int) = content.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)).also {
                content.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            }
            assertThat(consumed(KeyEvent.KEYCODE_VOLUME_DOWN)).isFalse()
            assertThat(consumed(KeyEvent.KEYCODE_VOLUME_MUTE)).isFalse()
            assertThat(consumed(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)).isFalse()
            assertThat(consumed(KeyEvent.KEYCODE_A)).isTrue()
            assertThat(closes).isEqualTo(0)
            consumed(KeyEvent.KEYCODE_ESCAPE)
            assertThat(closes).isEqualTo(1)
        }
    }

    @Test
    fun `a keyboard reaches close with Tab and closes with Enter`() = with(rule) {
        showViewer()
        waitForIdle()
        runOnIdle { typeAsTheWindow(KeyEvent.KEYCODE_TAB) }
        onNode(hasContentDescription(activity.getString(CommonStrings.action_close)) and hasClickAction()).assertIsFocused()
        runOnIdle { typeAsTheWindow(KeyEvent.KEYCODE_ENTER) }
        runOnIdle { assertThat(closes).isEqualTo(1) }
    }

    @Test
    fun `Tab goes from the viewer into the room's line over it and on, Shift+Tab back, and Enter there is the line's`() = with(rule) {
        var reviews = 0
        setContent {
            SpiralPostFullScreen(
                sender = viewerSender("@alice:server.org", "Alice", null),
                onClose = { closes++ },
                over = {
                    // The room's line about refused moves, as it sits over the viewer: «Review» and its close
                    Box(Modifier.fillMaxSize()) {
                        Row(Modifier.align(Alignment.BottomCenter)) {
                            Box(Modifier.size(48.dp).testTag("review").clickable { reviews++ })
                            Box(Modifier.size(48.dp).testTag("line close").clickable {})
                        }
                    }
                },
            ) { modifier -> Box(modifier.testTag("post")) }
        }
        waitForIdle()
        val close = onNode(hasContentDescription(activity.getString(CommonStrings.action_close)) and hasClickAction())
        runOnIdle { typeAsTheWindow(KeyEvent.KEYCODE_TAB) }
        close.assertIsFocused()
        runOnIdle { typeAsTheWindow(KeyEvent.KEYCODE_TAB) }
        onNodeWithTag("review").assertIsFocused()
        runOnIdle { typeAsTheWindow(KeyEvent.KEYCODE_TAB) }
        onNodeWithTag("line close").assertIsFocused()
        runOnIdle { typeAsTheWindow(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON) }
        onNodeWithTag("review").assertIsFocused()
        runOnIdle { typeAsTheWindow(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON) }
        close.assertIsFocused()
        runOnIdle { typeAsTheWindow(KeyEvent.KEYCODE_TAB) }
        runOnIdle { typeAsTheWindow(KeyEvent.KEYCODE_ENTER) }
        runOnIdle {
            assertThat(reviews).isEqualTo(1)
            assertThat(closes).isEqualTo(0)
        }
    }

    @Test
    fun `the line closed from the keyboard leaves the keyboard in the viewer, whose Tab and Escape still work`() = with(rule) {
        var isLineShown by mutableStateOf(true)
        setContent {
            val focusManager = LocalFocusManager.current
            SpiralPostFullScreen(
                sender = viewerSender("@alice:server.org", "Alice", null),
                onClose = { closes++ },
                over = {
                    if (isLineShown) {
                        Box(Modifier.fillMaxSize()) {
                            Box(
                                Modifier
                                    .size(48.dp)
                                    .align(Alignment.BottomCenter)
                                    .testTag("line close")
                                    .clickable {
                                        // As on the emulator: the focused close goes, and the focus with it, so the window holds none. Robolectric's
                                        // window, out of touch mode, would hand it straight to its first focusable View, which the phone didn't do
                                        isLineShown = false
                                        setTouchMode(true)
                                        focusManager.clearFocus(force = true)
                                    }
                            )
                        }
                    }
                },
            ) { modifier -> Box(modifier.testTag("post")) }
        }
        waitForIdle()
        val close = hasContentDescription(activity.getString(CommonStrings.action_close)) and hasClickAction()
        repeat(2) { runOnIdle { typeAsTheWindow(KeyEvent.KEYCODE_TAB) } }
        onNodeWithTag("line close").assertIsFocused()
        runOnIdle { typeAsTheWindow(KeyEvent.KEYCODE_ENTER) }
        waitForIdle()
        onNodeWithTag("line close").assertDoesNotExist()
        runOnIdle { typeAsTheWindow(KeyEvent.KEYCODE_ESCAPE) }
        runOnIdle { assertThat(closes).isEqualTo(1) }
        // A key leaves touch mode, as the window's own dispatch does
        runOnIdle { setTouchMode(false) }
        runOnIdle { typeAsTheWindow(KeyEvent.KEYCODE_TAB) }
        onNode(close).assertIsFocused()
        Unit
    }

    /** The window's touch mode, which Robolectric's fake window manager doesn't take from [android.app.Instrumentation.setInTouchMode]. */
    private fun setTouchMode(isOn: Boolean) {
        val root = View::class.java.getMethod("getViewRootImpl").invoke(rule.activity.window.decorView)!!
        root.javaClass.getDeclaredMethod("ensureTouchModeLocally", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(root, isOn)
    }

    @Test
    fun `what is drawn over the viewer stays itself as a post opens and closes, so a line up then isn't put up again`() = with(rule) {
        var isOpen by mutableStateOf(false)
        var made = 0
        setContent {
            SpiralPostViewerLayer(
                isOpen = isOpen,
                over = {
                    val line = remember { ++made }
                    Box(Modifier.testTag("line $line"))
                },
            ) { over ->
                SpiralPostFullScreen(sender = viewerSender("@alice:server.org", "Alice", null), onClose = {}, over = over) { modifier -> Box(modifier) }
            }
        }
        onNodeWithTag("line 1").assertExists()
        isOpen = true
        waitForIdle()
        onNode(hasText("Alice")).assertExists()
        isOpen = false
        waitForIdle()
        onNode(hasText("Alice")).assertDoesNotExist()
        onNodeWithTag("line 1").assertExists()
        assertThat(made).isEqualTo(1)
    }

    /**
     * A key as the window delivers it (ViewRootImpl): to the views first, and a Tab nobody took moves the focus to the next focusable View
     * (the one before with Shift), which is how a keyboard's Tab reached the room's composer under the viewer on the emulator.
     */
    private fun typeAsTheWindow(code: Int, meta: Int = 0) {
        val window = rule.activity.window.decorView
        val handled = window.dispatchKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, code, 0, meta))
        window.dispatchKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_UP, code, 0, meta))
        if (!handled && code == KeyEvent.KEYCODE_TAB) {
            val direction = if (meta and KeyEvent.META_SHIFT_ON != 0) View.FOCUS_BACKWARD else View.FOCUS_FORWARD
            val focused = window.findFocus()
            if (focused != null) focused.focusSearch(direction)?.requestFocus(direction) else window.restoreDefaultFocus()
        }
    }

    @Test
    fun `a touch on the viewer never reaches the screen under it`() = with(rule) {
        var under = 0
        setContent {
            Box {
                Box(Modifier.fillMaxSize().clickable { under++ })
                SpiralPostFullScreen(sender = viewerSender("@alice:server.org", "Alice", null), onClose = {}) { modifier -> Box(modifier.testTag("post")) }
            }
        }
        onNodeWithTag("post").performClick()
        onNode(hasText(activity.getString(SpiralStrings.spiral_app_viewer_banner))).performClick()
        assertThat(under).isEqualTo(0)
    }

    @Test
    fun `the disc says what it does, is 48 dp to touch and opens the viewer`() = with(rule) {
        var opens = 0
        setContent { SpiralPostExpandDisc(onClick = { opens++ }) }
        val disc = onNode(hasContentDescription(activity.getString(SpiralStrings.spiral_app_open_full_screen)) and hasClickAction())
        disc.assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
        // Said once: the disc's own label, not again as its click's
        val click = disc.fetchSemanticsNode().config[SemanticsActions.OnClick]
        assertThat(click.label).isNull()
        disc.performClick()
        assertThat(opens).isEqualTo(1)
    }

    @Test
    fun `the disc shows only while the app shows in its row, and the viewer lifts its cover only once the app drew there`() {
        val ready = SpiralPostLiveState.Initial.copy(phase = Phase.Ready)
        assertThat(ready.showsInRow).isTrue()
        assertThat(ready.copy(isExpanded = true).showsInRow).isFalse()
        assertThat(ready.copy(phase = Phase.Away).showsInRow).isFalse()
        assertThat(ready.copy(phase = Phase.Loading).showsInRow).isFalse()
        assertThat(ready.copy(isExpanded = true).showsInViewer).isTrue()
        assertThat(ready.copy(isExpanded = true, phase = Phase.Away).showsInViewer).isFalse()
        assertThat(ready.showsInViewer).isFalse()
    }
}
