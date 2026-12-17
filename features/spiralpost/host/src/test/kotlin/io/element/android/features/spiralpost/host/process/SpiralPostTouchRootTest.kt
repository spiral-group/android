/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.host.ipc.SpiralPostField
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * The root of a slot's window in `:posts` (AD68 (1)): what the page hears of its window's focus while the main process forwards a gesture,
 * which claims and keyboard reports reach the main process, and what is left once the slot stops showing its post.
 */
class SpiralPostTouchRootTest : RobolectricTest() {
    private val focusSeen = mutableListOf<Boolean>()
    private val touchesSeen = mutableListOf<Int>()
    private val claims = mutableListOf<Long>()
    private val editing = mutableListOf<Boolean>()
    private val fields = mutableListOf<SpiralPostField>()
    private var keyActivations = 0

    // The main process places the row at once, unless a test holds its answer
    private var answersField = true
    private val keyboard = FakeSpiralPostTouchRootKeyboard()
    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private var now = 10_000L
    private val root: SpiralPostTouchRoot = SpiralPostTouchRoot(
        activity,
        onClaim = { claims += it },
        onEditing = { editing += it },
        onField = {
            fields += it
            if (answersField) root.showKeyboard()
        },
        keyboard = keyboard,
        nowMillis = { now },
        onKeyActivation = { keyActivations++ },
    )

    // How often the page was told to let go of the focus
    private var blurs = 0

    // What the page was told of the reader's exploring finger, in its own pixels, and of its scrolls held during a swipe
    private val explored = mutableListOf<String>()
    private var scrollsHeld = 0
    private val page = object : View(activity), SpiralExploredPage {
        override fun explored(x: Float, y: Float, isEnter: Boolean) {
            explored += "${x.toInt()},${y.toInt()}${if (isEnter) " enter" else ""}"
        }

        override fun scrolledWhileHeld() {
            scrollsHeld++
        }

        override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
            super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
            if (gainFocus) return
            blurs++
            keyboard.isFieldFocused = false
        }

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            focusSeen += hasWindowFocus
            // As WebView: told its window lost the focus, it says it takes no text (measured)
            if (!hasWindowFocus) keyboard.isFieldFocused = false
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            touchesSeen += event.actionMasked
            return true
        }
    }.also {
        root.addView(it)
        root.page = it
    }

    // Attached, as in its window: what it posts runs
    @Before
    fun attach() {
        activity.setContentView(root)
        settle()
        focusSeen.clear()
    }

    private fun touch(action: Int, downTime: Long = 1) {
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, 10f, 10f, 0)
        root.dispatchTouchEvent(event)
        event.recycle()
    }

    private fun key(code: Int, action: Int = KeyEvent.ACTION_DOWN, repeat: Int = 0) {
        root.dispatchKeyEvent(KeyEvent(0, 0, action, code, repeat))
    }

    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))

    private fun tap(downTime: Long = 1) {
        touch(MotionEvent.ACTION_DOWN, downTime)
        touch(MotionEvent.ACTION_UP, downTime)
    }

    private class FakeSpiralPostTouchRootKeyboard : SpiralPostTouchRoot.Keyboard {
        var isFieldFocused = false

        // Whether the input method serves the page's window yet
        var isServed = true
        var shown = 0
        var hidden = 0

        override fun isEditing(page: View) = isFieldFocused && isServed

        override fun holdsField(page: View) = isFieldFocused

        override fun show(page: View) {
            shown++
        }

        override fun hide(page: View) {
            hidden++
        }
    }

    @Test
    fun `a claim names the gesture going on, once, and never comes between gestures`() {
        // No gesture: the page's ask is no claim
        root.requestDisallowInterceptTouchEvent(true)
        assertThat(claims).isEmpty()
        touch(MotionEvent.ACTION_DOWN, downTime = 7)
        root.requestDisallowInterceptTouchEvent(true)
        root.requestDisallowInterceptTouchEvent(true)
        assertThat(claims).containsExactly(7L)
        touch(MotionEvent.ACTION_UP, downTime = 7)
        root.requestDisallowInterceptTouchEvent(true)
        assertThat(claims).containsExactly(7L)
        touch(MotionEvent.ACTION_DOWN, downTime = 8)
        root.requestDisallowInterceptTouchEvent(true)
        assertThat(claims).containsExactly(7L, 8L).inOrder()
    }

    @Test
    fun `after a tap the keyboard is asked for a field and said to be held, and Back drops it`() {
        keyboard.isFieldFocused = true
        tap()
        // Not before WebView's own ask failed
        assertThat(editing).isEmpty()
        settle()
        assertThat(editing).containsExactly(true)
        assertThat(keyboard.shown).isEqualTo(1)
        root.dropKeyboard()
        assertThat(editing).containsExactly(true, false).inOrder()
        assertThat(keyboard.hidden).isEqualTo(1)
        // A tap on no field: said, and nothing shows
        keyboard.isFieldFocused = false
        tap(downTime = 2)
        settle()
        assertThat(editing).containsExactly(true, false, false).inOrder()
        assertThat(keyboard.shown).isEqualTo(1)
    }

    @Test
    fun `a field the input method serves late after a tap is asked for once more, and only once`() {
        keyboard.isFieldFocused = true
        keyboard.isServed = false
        tap()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertThat(editing).isEmpty()
        keyboard.isServed = true
        settle()
        settle()
        assertThat(editing).containsExactly(true)
        assertThat(keyboard.shown).isEqualTo(1)
        root.dropKeyboard()
        // Never served: one more ask, then said to hold none
        keyboard.isFieldFocused = true
        keyboard.isServed = false
        editing.clear()
        tap(downTime = 2)
        repeat(5) { settle() }
        assertThat(editing).containsExactly(false)
        assertThat(keyboard.shown).isEqualTo(1)
        // A tap on no field isn't asked again
        keyboard.isFieldFocused = false
        editing.clear()
        tap(downTime = 3)
        settle()
        assertThat(editing).containsExactly(false)
    }

    @Test
    fun `a second tap while the first one's keyboard is still asked for asks once, for the second`() {
        keyboard.isFieldFocused = true
        keyboard.isServed = false
        tap()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        tap(downTime = 2)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        keyboard.isServed = true
        repeat(4) { settle() }
        assertThat(editing).containsExactly(true)
        assertThat(keyboard.shown).isEqualTo(1)
    }

    @Test
    fun `the keyboard opens only once the main process placed the row for the field the page asked to show`() {
        answersField = false
        keyboard.isFieldFocused = true
        tap()
        // WebView asks for the field as it takes the focus, then for its caret: the field is what holds both
        page.requestRectangleOnScreen(Rect(5, 20, 100, 60))
        page.requestRectangleOnScreen(Rect(30, 25, 32, 55))
        settle()
        assertThat(fields).containsExactly(SpiralPostField(5, 20, 100, 60))
        assertThat(keyboard.shown).isEqualTo(0)
        assertThat(editing).isEmpty()
        root.showKeyboard()
        assertThat(keyboard.shown).isEqualTo(1)
        assertThat(editing).containsExactly(true)
        // One answer per ask: a second one opens nothing
        root.showKeyboard()
        assertThat(keyboard.shown).isEqualTo(1)
        assertThat(editing).containsExactly(true)
    }

    @Test
    fun `a screen reader's double-tap on a field asks for the keyboard as a tap into it does, where the field shows`() {
        answersField = false
        keyboard.isFieldFocused = true
        root.readerField(Rect(20, 40, 220, 90))
        // Not before WebView took it into the field
        assertThat(fields).isEmpty()
        settle()
        assertThat(fields).containsExactly(SpiralPostField(20, 40, 220, 90))
        assertThat(keyboard.shown).isEqualTo(0)
        root.showKeyboard()
        assertThat(keyboard.shown).isEqualTo(1)
        assertThat(editing).containsExactly(true)
    }

    @Test
    fun `a double-tap the page didn't take into a field asks for nothing`() {
        root.readerField(Rect(20, 40, 220, 90))
        settle()
        assertThat(fields).isEmpty()
        assertThat(keyboard.shown).isEqualTo(0)
        assertThat(editing).containsExactly(false)
    }

    @Test
    fun `a field the page asked nothing for is where the tap ended, and an answer after the slot left opens nothing`() {
        answersField = false
        keyboard.isFieldFocused = true
        tap()
        settle()
        assertThat(fields).containsExactly(SpiralPostField(10, 10, 11, 11))
        root.leave()
        root.showKeyboard()
        assertThat(keyboard.shown).isEqualTo(0)
        // The main process took Back as it answered: told the page holds nothing
        assertThat(editing).containsExactly(false)
    }

    @Test
    fun `a focus loss while the row is being placed cancels the keyboard, and the late answer says the page holds nothing`() {
        answersField = false
        keyboard.isFieldFocused = true
        tap()
        focusPage()
        settle()
        assertThat(fields).hasSize(1)
        // The reader tapped the room's composer before the row was placed: the page's field lets go too
        root.dispatchWindowFocusChanged(false)
        assertThat(blurs).isEqualTo(1)
        root.showKeyboard()
        assertThat(keyboard.shown).isEqualTo(0)
        // The main process took Back for it as it answered: told it holds nothing
        assertThat(editing).containsExactly(false)
    }

    @Test
    fun `a page that held the keyboard lets it go as its window loses the focus to another`() {
        keyboard.isFieldFocused = true
        tap()
        settle()
        assertThat(editing).containsExactly(true)
        // The reader tapped the room's composer: another window has the input
        root.dispatchWindowFocusChanged(false)
        assertThat(editing).containsExactly(true, false).inOrder()
        assertThat(keyboard.hidden).isEqualTo(1)
        // Said once: a page that holds nothing says nothing
        root.dispatchWindowFocusChanged(true)
        root.dispatchWindowFocusChanged(false)
        assertThat(editing).containsExactly(true, false).inOrder()
    }

    /** The page's view takes the focus, as WebView does for a field or a button the reader tapped. */
    private fun focusPage() {
        page.isFocusableInTouchMode = true
        assertThat(page.requestFocus()).isTrue()
    }

    @Test
    fun `a field the page holds lets go of the focus as its window loses it, also before the keyboard was asked for`() {
        keyboard.isFieldFocused = true
        tap()
        focusPage()
        // The reader tapped the room's composer before the page's field asked for the keyboard: no caret is left beside the composer's
        root.dispatchWindowFocusChanged(false)
        assertThat(page.hasFocus()).isFalse()
        settle()
        assertThat(fields).isEmpty()
        assertThat(keyboard.shown).isEqualTo(0)
    }

    @Test
    fun `whatever the page holds lets go of the focus as its window loses it, and a hardware key can't hand it back`() {
        // A button's focus ring, no field: plan :550 saw it stay beside the composer's caret after hardware keys
        tap()
        focusPage()
        root.dispatchWindowFocusChanged(false)
        assertThat(page.hasFocus()).isFalse()
        // A plain view of the root's holds it: leaving touch mode keeps a focused view that isn't a group, so the page isn't refocused
        val holder = root.findFocus()
        assertThat(holder).isNotNull()
        assertThat(holder).isNotInstanceOf(android.view.ViewGroup::class.java)
        assertThat(holder!!.importantForAccessibility).isEqualTo(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        // The reader's next touch on the post: the page may take the focus again
        touch(MotionEvent.ACTION_DOWN, downTime = 2)
        assertThat(holder.isFocused).isFalse()
        assertThat(holder.isFocusable).isFalse()
        focusPage()
        touch(MotionEvent.ACTION_UP, downTime = 2)
        assertThat(page.hasFocus()).isTrue()
    }

    @Test
    fun `a page that let go of the focus as its window lost it holds it again when the window gets it back`() {
        // A game played with hardware keys: its board has the focus, no field (plan «two narrow focus rules», (1))
        tap()
        focusPage()
        // The shade comes and goes: no ring or caret is left meanwhile, and the board hears the keys again after
        root.dispatchWindowFocusChanged(false)
        assertThat(page.hasFocus()).isFalse()
        root.dispatchWindowFocusChanged(true)
        assertThat(page.hasFocus()).isTrue()
        assertThat(focusSeen).containsExactly(false, true).inOrder()
        // A field likewise, its keyboard still let go: only a tap asks for it again
        keyboard.isFieldFocused = true
        root.dispatchWindowFocusChanged(false)
        root.dispatchWindowFocusChanged(true)
        assertThat(page.hasFocus()).isTrue()
        settle()
        assertThat(keyboard.shown).isEqualTo(0)
    }

    @Test
    fun `a focus let go by Back, a slot that stopped showing its post or a page that held none isn't taken back with the window`() {
        tap()
        focusPage()
        root.dropKeyboard()
        root.dispatchWindowFocusChanged(false)
        root.dispatchWindowFocusChanged(true)
        assertThat(page.hasFocus()).isFalse()
        tap(downTime = 2)
        focusPage()
        root.leave()
        root.dispatchWindowFocusChanged(false)
        root.dispatchWindowFocusChanged(true)
        assertThat(page.hasFocus()).isFalse()
        // A loss told while the page held nothing: the window's return gives it nothing
        page.isFocusable = false
        tap(downTime = 3)
        assertThat(page.hasFocus()).isFalse()
        root.dispatchWindowFocusChanged(false)
        root.dispatchWindowFocusChanged(true)
        assertThat(page.hasFocus()).isFalse()
    }

    @Test
    fun `Back and a slot that stops showing its post leave the page holding no focus`() {
        keyboard.isFieldFocused = true
        tap()
        settle()
        focusPage()
        root.dropKeyboard()
        assertThat(page.hasFocus()).isFalse()
        tap(downTime = 2)
        focusPage()
        root.leave()
        assertThat(page.hasFocus()).isFalse()
    }

    private fun anEvent(type: Int, text: String = "") = AccessibilityEvent(type).also { if (text.isNotEmpty()) it.text.add(text) }

    private fun sends(event: AccessibilityEvent) = root.onRequestSendAccessibilityEvent(page, event)

    @Test
    fun `a page says nothing to a screen reader while its post isn't shown, and its tree is hidden`() {
        assertThat(root.importantForAccessibility).isEqualTo(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_ANNOUNCEMENT, "Message sent"))).isFalse()
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED))).isFalse()
        root.isExposed = true
        assertThat(root.importantForAccessibility).isEqualTo(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO)
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED))).isTrue()
        root.isExposed = false
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED))).isFalse()
    }

    @Test
    fun `a page's announcements are one every two seconds, cut short`() {
        root.isExposed = true
        val long = anEvent(AccessibilityEvent.TYPE_ANNOUNCEMENT, "x".repeat(1_000))
        assertThat(sends(long)).isTrue()
        assertThat(long.text.joinToString("")).hasLength(SpiralPostTouchRoot.Limits.MAX_ANNOUNCEMENT)
        // A flood: dropped until the time has passed
        now += SpiralPostTouchRoot.Limits.ANNOUNCE_EVERY_MILLIS - 1
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_ANNOUNCEMENT, "Call ended"))).isFalse()
        now += 1
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_ANNOUNCEMENT, "Your turn"))).isTrue()
    }

    @Test
    fun `a page moves the reader's focus only just after the reader reached it`() {
        root.isExposed = true
        // A focus() on a timer while the reader is elsewhere
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED))).isFalse()
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED))).isFalse()
        // The reader's exploring finger reached it
        val hover = MotionEvent.obtain(0, 0, MotionEvent.ACTION_HOVER_MOVE, 10f, 10f, 0)
        root.hover(hover)
        hover.recycle()
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED))).isTrue()
        now += SpiralPostTouchRoot.Limits.REACHED_MILLIS + 1
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED))).isFalse()
        // A screen reader's action on one of its nodes, and a touch, count as reaching it too
        root.reached()
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED))).isTrue()
        now += SpiralPostTouchRoot.Limits.REACHED_MILLIS + 1
        touch(MotionEvent.ACTION_DOWN, downTime = 9)
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED))).isTrue()
    }

    @Test
    fun `a place kept for the reader lets one focus move of the page's through, past the moment, once until the reader acts again`() {
        root.isExposed = true
        // Never before the reader reached the post
        assertThat(root.keep()).isFalse()
        root.reached()
        now += SpiralPostTouchRoot.Limits.REACHED_MILLIS + 1
        // Long after the reach, the page's focus moves reach nobody, but the one a place kept makes
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED))).isFalse()
        assertThat(root.keep()).isTrue()
        // Not an input focus move, which the reader's place is not
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED))).isFalse()
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED))).isTrue()
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED))).isFalse()
        // A page that keeps remaking the node: no other place kept until the reader acts, and then not within the second
        now += SpiralPostTouchRoot.Limits.KEEP_EVERY_MILLIS + 1
        assertThat(root.keep()).isFalse()
        root.reached()
        now += SpiralPostTouchRoot.Limits.REACHED_MILLIS + 1
        assertThat(root.keep()).isTrue()
        root.reached()
        now += SpiralPostTouchRoot.Limits.KEEP_EVERY_MILLIS - 1
        assertThat(root.keep()).isFalse()
        now += 1
        assertThat(root.keep()).isTrue()
    }

    @Test
    fun `a place kept lets a focus move through only at once, and never while the post isn't shown`() {
        root.isExposed = true
        root.reached()
        now += SpiralPostTouchRoot.Limits.REACHED_MILLIS + 1
        assertThat(root.keep()).isTrue()
        now += SpiralPostTouchRoot.Limits.KEEP_PASS_MILLIS + 1
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED))).isFalse()
        root.reached()
        now += SpiralPostTouchRoot.Limits.KEEP_EVERY_MILLIS
        root.isExposed = false
        assertThat(root.keep()).isFalse()
    }

    @Test
    fun `a swipe out of the post keeps no place after it, whatever the page removes`() {
        root.isExposed = true
        // The reader swiped on from the post's last node: refused, TalkBack goes on out of the post
        root.readerReached(AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT)
        root.withdrawReach()
        now += SpiralPostTouchRoot.Limits.KEEP_EVERY_MILLIS + 1
        // A page remaking its nodes on a timer pulls the reader back in on no swipe out (the review of this lane, 1)
        assertThat(root.canKeep()).isFalse()
        assertThat(root.keep()).isFalse()
        // Back in the post, their place is kept again
        root.reached()
        assertThat(root.keep()).isTrue()
    }

    @Test
    fun `a place kept lets no focus move through once the slot holds another page`() {
        root.isExposed = true
        root.reached()
        now += SpiralPostTouchRoot.Limits.REACHED_MILLIS + 1
        assertThat(root.keep()).isTrue()
        root.page = null
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED))).isFalse()
    }

    @Test
    fun `while a swipe goes past nodes the reader can't see, only where it lands is said`() {
        // The root under a parent that records what reaches the screen reader
        val said = mutableListOf<CharSequence>()
        val window = object : android.widget.FrameLayout(activity) {
            override fun requestSendAccessibilityEvent(child: View, event: AccessibilityEvent): Boolean {
                said += event.text.joinToString()
                return true
            }
        }
        (root.parent as android.view.ViewGroup).removeView(root)
        window.addView(root)
        activity.setContentView(window)
        root.isExposed = true
        root.reached()
        root.begin()
        assertThat(root.requestSendAccessibilityEvent(page, anEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED, "Far above"))).isFalse()
        assertThat(root.requestSendAccessibilityEvent(page, anEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED, "Far field"))).isFalse()
        assertThat(root.requestSendAccessibilityEvent(page, anEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED, "Inside"))).isFalse()
        // Other events of the page go as ever
        assertThat(root.requestSendAccessibilityEvent(page, anEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, "Changed"))).isTrue()
        root.end(landed = true)
        assertThat(said).containsExactly("Changed", "Inside").inOrder()
        // A swipe that landed nowhere says nothing
        root.begin()
        root.requestSendAccessibilityEvent(page, anEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED, "Far below"))
        root.end(landed = false)
        assertThat(said).containsExactly("Changed", "Inside").inOrder()
    }

    @Test
    fun `a swipe past nodes the reader can't see says nothing of passing them, neither their focus cleared nor the page scrolled to them`() {
        val said = mutableListOf<String>()
        val window = object : android.widget.FrameLayout(activity) {
            override fun requestSendAccessibilityEvent(child: View, event: AccessibilityEvent): Boolean {
                said += "${AccessibilityEvent.eventTypeToString(event.eventType)} ${event.text.joinToString()}"
                return true
            }
        }
        (root.parent as android.view.ViewGroup).removeView(root)
        window.addView(root)
        activity.setContentView(window)
        root.isExposed = true
        root.reached()
        // As WebView sends a swipe from One past Far to Two (plan «Hardening (hardening 12's lane…)», (3))
        fun pass() {
            root.begin()
            listOf(
                anEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED, "One"),
                anEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED, "Far"),
                anEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED, "Far"),
                anEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED, "Far"),
                anEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED, "Two"),
            ).forEach { assertThat(root.requestSendAccessibilityEvent(page, it)).isFalse() }
            // Nor does a hidden node's ask to be shown place a field
            assertThat(root.requestChildRectangleOnScreen(page, Rect(0, 3_000, 100, 3_040), true)).isFalse()
        }
        pass()
        root.end(landed = true)
        assertThat(said).containsExactly("TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED One", "TYPE_VIEW_ACCESSIBILITY_FOCUSED Two").inOrder()
        // Refused: nothing at all, the reader stays on One
        said.clear()
        pass()
        root.end(landed = false)
        assertThat(said).isEmpty()
        // WebView's scrolls to the nodes it passed, and back, come a frame or two after the refusal: kept from the reader a moment
        now += 100
        assertThat(root.requestSendAccessibilityEvent(page, anEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED, "Far"))).isFalse()
        // Between swipes, the page's clears and scrolls go as ever
        now += SpiralPostTouchRoot.Limits.QUIET_SCROLLS_MILLIS
        assertThat(root.requestSendAccessibilityEvent(page, anEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED, "Page"))).isTrue()
        // The page told of its scrolls during a swipe, a swipe waiting for one, and of none between
        assertThat(scrollsHeld).isEqualTo(2)
    }

    @Test
    fun `the reader's exploring finger is told to the page first, where it touches the page, so a node touched twice is told twice`() {
        root.isExposed = true
        page.offsetLeftAndRight(40)
        page.offsetTopAndBottom(30)
        listOf(MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE).forEach { action ->
            val hover = MotionEvent.obtain(0, 0, action, 50f, 70f, 0)
            root.hover(hover)
            hover.recycle()
        }
        assertThat(explored).containsExactly("10,40 enter", "10,40").inOrder()
    }

    @Test
    fun `the service's wiring of a reader's action, where a reach opens the moment, an activation is told before its field is asked for`() {
        root.isExposed = true
        keyboard.isFieldFocused = true
        val told = mutableListOf<String>()
        // A swipe onto the page: reached, nothing told
        root.readerActed(AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT, null, ReaderAction(reaches = true, activates = false)) { told += "activated" }
        assertThat(told).isEmpty()
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED))).isTrue()
        // A double-tap on a field of a post not shown (it doesn't count): reached only, the field never asked for
        root.readerActed(AccessibilityNodeInfo.ACTION_CLICK, Rect(0, 0, 10, 10), ReaderAction(reaches = true, activates = false)) {
            told += "activated"
        }
        settle()
        assertThat(told).isEmpty()
        assertThat(fields).isEmpty()
        // One on a field that counts: the main process told first, with the field, before the page's field is asked for
        root.readerActed(AccessibilityNodeInfo.ACTION_CLICK, Rect(0, 0, 10, 10), ReaderAction(reaches = true, activates = true)) { isField ->
            told += "activated field=$isField fields asked ${fields.size}"
        }
        assertThat(told).containsExactly("activated field=true fields asked 0")
        settle()
        assertThat(fields).hasSize(1)
        // A button's double-tap: told, no field
        root.readerActed(AccessibilityNodeInfo.ACTION_CLICK, null, ReaderAction(reaches = true, activates = true)) { told += "button $it" }
        assertThat(told.last()).isEqualTo("button false")
    }

    @Test
    fun `the service's wiring of a slot's states, where its page is heard only while bound, drawn, shown and answering`() {
        var bound = 0L
        val exposure = SpiralPostExposure(root) { bound }
        exposure.refresh()
        assertThat(root.isExposed).isFalse()
        bound = 3
        exposure.refresh()
        assertThat(root.isExposed).isFalse()
        // Its first paint exposes it, with no other call
        exposure.drawn = 3
        assertThat(root.isExposed).isTrue()
        exposure.isVisible = false
        assertThat(root.isExposed).isFalse()
        exposure.isVisible = true
        assertThat(root.isExposed).isTrue()
        exposure.isHung = true
        assertThat(root.isExposed).isFalse()
        exposure.isHung = false
        assertThat(root.isExposed).isTrue()
        // A new mount bound hides it until that one draws
        bound = 4
        exposure.refresh()
        assertThat(root.isExposed).isFalse()
        exposure.drawn = 4
        assertThat(root.isExposed).isTrue()
    }

    @Test
    fun `a screen reader following the page's own focus moves doesn't keep the page's moment open`() {
        root.isExposed = true
        // The reader double-tapped one of the page's buttons
        root.readerReached(AccessibilityNodeInfo.ACTION_CLICK)
        // The page's focus() every 4 s, and TalkBack's focus put on each node it moved to, 13 ms later (measured)
        repeat(3) {
            now += 4_000
            val passes = sends(anEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED))
            now += 13
            // TalkBack follows only a move it heard of
            if (passes) root.readerReached(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
            // Only the first move falls within the moment the double-tap opened
            assertThat(passes).isEqualTo(it == 0)
        }
        // The reader's own focus put on a node, or a swipe, still reaches the post
        now += SpiralPostTouchRoot.Limits.FOLLOW_MILLIS + 1
        root.readerReached(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED))).isTrue()
        now += 13
        root.readerReached(AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT)
        now += SpiralPostTouchRoot.Limits.REACHED_MILLIS - 13
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED))).isTrue()
    }

    @Test
    fun `a move that came to nothing after a focus that only followed the page takes back none of the reader's own reach`() {
        root.isExposed = true
        root.readerReached(AccessibilityNodeInfo.ACTION_CLICK)
        now += 4_000
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED))).isTrue()
        now += 13
        // TalkBack's focus following the page, refused by the page: it reached nothing, so nothing is taken back
        root.readerReached(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        root.withdrawReach()
        now += 500
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED))).isTrue()
    }

    @Test
    fun `a reach taken back leaves the post as it was before it`() {
        root.isExposed = true
        root.reached()
        root.withdrawReach()
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED))).isFalse()
        // An earlier reach stands
        val hover = MotionEvent.obtain(0, 0, MotionEvent.ACTION_HOVER_MOVE, 10f, 10f, 0)
        root.hover(hover)
        hover.recycle()
        now += 1
        root.reached()
        root.withdrawReach()
        assertThat(sends(anEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED))).isTrue()
    }

    @Test
    fun `a page whose loss was held through a gesture lets the keyboard go once the gesture ends`() {
        keyboard.isFieldFocused = true
        tap()
        settle()
        // A drag on the post that the list took: the loss is held, then told
        touch(MotionEvent.ACTION_DOWN, downTime = 2)
        root.dispatchWindowFocusChanged(false)
        assertThat(editing).containsExactly(true)
        touch(MotionEvent.ACTION_CANCEL, downTime = 2)
        settle()
        assertThat(editing).containsExactly(true, false).inOrder()
    }

    @Test
    fun `a slot that stops showing its post cancels the gesture under way, asks for nothing and lets the keyboard go`() {
        keyboard.isFieldFocused = true
        tap()
        settle()
        touchesSeen.clear()
        touch(MotionEvent.ACTION_DOWN, downTime = 2)
        root.leave()
        assertThat(touchesSeen).containsExactly(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL).inOrder()
        assertThat(editing).containsExactly(true, false).inOrder()
        // The gesture is over: a late claim of it is none
        root.requestDisallowInterceptTouchEvent(true)
        assertThat(claims).isEmpty()

        // A tap just before it: its ask for the keyboard never comes
        editing.clear()
        tap(downTime = 3)
        root.leave()
        settle()
        assertThat(editing).isEmpty()
        // And nothing to cancel between gestures
        touchesSeen.clear()
        root.leave()
        assertThat(touchesSeen).isEmpty()
    }

    @Test
    fun `a focus loss mid-gesture reaches the page only once the gesture ends, and not at all if the focus came back`() {
        touch(MotionEvent.ACTION_DOWN)
        root.dispatchWindowFocusChanged(false)
        touch(MotionEvent.ACTION_MOVE)
        // WebView would cancel the drag here
        assertThat(focusSeen).isEmpty()
        touch(MotionEvent.ACTION_UP)
        settle()
        // The window didn't get it back (nothing gave it): the page hears it now
        assertThat(focusSeen).containsExactly(false)

        focusSeen.clear()
        touch(MotionEvent.ACTION_DOWN, downTime = 2)
        root.dispatchWindowFocusChanged(false)
        touch(MotionEvent.ACTION_UP, downTime = 2)
        // The row gave it back after the tap
        root.dispatchWindowFocusChanged(true)
        settle()
        assertThat(focusSeen).containsExactly(true)
    }

    @Test
    fun `between gestures the page hears its focus as it goes`() {
        root.dispatchWindowFocusChanged(true)
        root.dispatchWindowFocusChanged(false)
        assertThat(focusSeen).containsExactly(true, false).inOrder()
    }

    @Test
    fun `a hardware key's Enter, Space or the D-pad's centre is one activation each, the page hearing the key`() {
        val keysSeen = mutableListOf<Int>()
        page.setOnKeyListener { _, code, event ->
            if (event.action == KeyEvent.ACTION_DOWN) keysSeen += code
            false
        }
        page.isFocusable = true
        page.requestFocus()
        for (code in listOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_DPAD_CENTER)) {
            key(code)
            key(code, KeyEvent.ACTION_UP)
        }
        assertThat(keyActivations).isEqualTo(4)
        assertThat(keysSeen).containsExactly(
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_DPAD_CENTER,
        ).inOrder()
    }

    @Test
    fun `a held key's repeats are no new activation`() {
        key(KeyEvent.KEYCODE_ENTER)
        key(KeyEvent.KEYCODE_ENTER, repeat = 1)
        key(KeyEvent.KEYCODE_ENTER, repeat = 2)
        key(KeyEvent.KEYCODE_ENTER, KeyEvent.ACTION_UP)
        assertThat(keyActivations).isEqualTo(1)
    }

    @Test
    fun `a key that only moves the focus is no activation`() {
        val moves = listOf(
            KeyEvent.KEYCODE_TAB,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_ESCAPE,
        )
        for (code in moves) {
            key(code)
            key(code, KeyEvent.ACTION_UP)
        }
        assertThat(keyActivations).isEqualTo(0)
    }
}
