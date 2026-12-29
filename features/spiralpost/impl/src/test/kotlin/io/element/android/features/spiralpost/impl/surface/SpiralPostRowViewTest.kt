/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import android.app.Activity
import android.app.Dialog
import android.graphics.Rect
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.MutableSpiralPostListPlace
import io.element.android.features.spiralpost.host.ipc.SpiralPostField
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowViewRootImpl
import java.time.Duration
import kotlin.math.roundToInt

/** A post's row forwards the touches on it (AD68 (1)): to nothing while no post is attached, and the post's window takes the focus only after a tap it had. */
class SpiralPostRowViewTest : RobolectricTest() {
    private val controller = Robolectric.buildActivity(Activity::class.java).setup()
    private val activity = controller.get()
    private val row = SpiralPostRowView(activity)
    private val sent = mutableListOf<Int>()

    // What the registry says of each touch: whether it went
    private var goes: (Int) -> Boolean = { true }

    @Before
    fun attach() {
        // Its own keyboard memory: what another test's keyboard left says nothing here
        row.keyboardMemory = SpiralPostKeyboardMemory()
        activity.setContentView(row)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun sink() = SpiralPostTouchSink { touch ->
        goes(touch.actionMasked).also { if (it) sent += touch.actionMasked }
    }

    private fun touch(action: Int, downTime: Long = 1, x: Float = 10f): Boolean {
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, 10f, 0)
        return row.dispatchTouchEvent(event).also { event.recycle() }
    }

    private fun pass(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    // The message's long press, as the row's hold calls it
    private var holds = 0

    private fun holdable() {
        row.touchSink = sink()
        row.onHold = { holds++ }
    }

    /** A row in a list that records what it is asked to show. */
    private fun inList(): MutableList<Rect> {
        val asked = mutableListOf<Rect>()
        val holder = object : FrameLayout(activity) {
            override fun requestChildRectangleOnScreen(child: View, rectangle: Rect, immediate: Boolean): Boolean {
                asked += Rect(rectangle)
                return true
            }
        }
        (row.parent as ViewGroup).removeView(row)
        holder.addView(row, FrameLayout.LayoutParams(200, 100))
        activity.setContentView(holder)
        shadowOf(Looper.getMainLooper()).idle()
        return asked
    }

    @Test
    fun `with no post attached a touch is the list's`() {
        assertThat(touch(MotionEvent.ACTION_DOWN)).isFalse()
        assertThat(touch(MotionEvent.ACTION_UP)).isFalse()
        assertThat(row.postSurface.hasFocus()).isFalse()
    }

    @Test
    fun `a tap the post had gives its window the focus, and nothing else does`() {
        row.touchSink = sink()
        // Never a stop for a key or a screen reader of its own
        assertThat(row.postSurface.isFocusable).isFalse()
        // A drag the list took: the post heard its cancel, and takes no focus
        assertThat(touch(MotionEvent.ACTION_DOWN)).isTrue()
        assertThat(touch(MotionEvent.ACTION_CANCEL)).isTrue()
        assertThat(row.postSurface.hasFocus()).isFalse()
        // A tap whose end the post never had (it stopped showing): its page hears a cancel instead, and nothing takes the focus
        goes = { it != MotionEvent.ACTION_UP }
        assertThat(touch(MotionEvent.ACTION_DOWN, downTime = 2)).isTrue()
        assertThat(touch(MotionEvent.ACTION_UP, downTime = 2)).isTrue()
        assertThat(sent.takeLast(2)).containsExactly(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL).inOrder()
        assertThat(row.postSurface.hasFocus()).isFalse()
        // A tap it had
        goes = { true }
        touch(MotionEvent.ACTION_DOWN, downTime = 3)
        touch(MotionEvent.ACTION_UP, downTime = 3)
        assertThat(row.postSurface.hasFocus()).isTrue()
    }

    @Test
    fun `a screen reader's double-tap into the post's field gives its window the focus, as a tap would`() {
        row.touchSink = sink()
        row.takeInput()
        assertThat(row.postSurface.hasFocus()).isTrue()
        // Again while it has it: it lets go and takes it back, so its window is given the input anew
        row.takeInput()
        assertThat(row.postSurface.hasFocus()).isTrue()
    }

    private val hovers = mutableListOf<Int>()

    private fun hover(action: Int = MotionEvent.ACTION_HOVER_MOVE): Boolean {
        val event = MotionEvent.obtain(1, SystemClock.uptimeMillis(), action, 10f, 10f, 0).also { it.source = InputDevice.SOURCE_TOUCHSCREEN }
        // As the window hands a hover on: a pointer's generic motion
        return row.dispatchGenericMotionEvent(event).also { event.recycle() }
    }

    private fun exploring(on: Boolean) {
        shadowOf(activity.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(on)
    }

    @Test
    fun `a screen reader's exploring finger goes to the post only while it shows ready and TalkBack explores by touch`() {
        row.hoverSink = SpiralPostHoverSink {
            hovers += it.action
            true
        }
        exploring(true)
        assertThat(activity.isReaderExploring()).isTrue()
        // Under its cover, or while the timeline selects messages: no stop, and the finger isn't the post's
        row.isExplorable = false
        assertThat(hover(MotionEvent.ACTION_HOVER_ENTER)).isFalse()
        assertThat(row.postSurface.importantForAccessibility).isEqualTo(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
        row.isExplorable = true
        assertThat(row.postSurface.importantForAccessibility).isEqualTo(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO)
        assertThat(hover(MotionEvent.ACTION_HOVER_ENTER)).isTrue()
        assertThat(hover()).isTrue()
        // A mouse's hover with TalkBack off is no reader's finger
        exploring(false)
        assertThat(activity.isReaderExploring()).isFalse()
        assertThat(hover()).isFalse()
        // No post attached
        exploring(true)
        row.hoverSink = null
        assertThat(hover()).isFalse()
        assertThat(hovers).containsExactly(MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE).inOrder()
    }

    @Test
    fun `the composer tapped while the post's window had the input gets its keyboard once the app's window has it back`() {
        val composer = EditText(activity)
        val holder = LinearLayout(activity)
        (row.parent as ViewGroup).removeView(row)
        holder.addView(row, LinearLayout.LayoutParams(200, 100))
        holder.addView(composer, LinearLayout.LayoutParams(200, 50))
        activity.setContentView(holder)
        shadowOf(Looper.getMainLooper()).idle()
        row.touchSink = sink()
        touch(MotionEvent.ACTION_DOWN)
        touch(MotionEvent.ACTION_UP)
        assertThat(row.postSurface.hasFocus()).isTrue()
        // The post's window has the input; the composer takes the focus, and its own ask for the keyboard is refused
        controller.windowFocusChanged(false)
        composer.requestFocus()
        shadowOf(Looper.getMainLooper()).idle()
        val keyboard = shadowOf(activity.getSystemService(InputMethodManager::class.java))
        assertThat(keyboard.isSoftInputVisible).isFalse()
        // The input comes back to the app's window
        controller.windowFocusChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(keyboard.isSoftInputVisible).isTrue()
    }

    /** The row beside a composer in the activity, the post's window holding the input after a tap on it. */
    private fun besideComposer(): Pair<LinearLayout, EditText> {
        val composer = EditText(activity)
        val holder = LinearLayout(activity)
        (row.parent as ViewGroup).removeView(row)
        holder.addView(row, LinearLayout.LayoutParams(200, 100))
        holder.addView(composer, LinearLayout.LayoutParams(200, 50))
        activity.setContentView(holder)
        shadowOf(Looper.getMainLooper()).idle()
        row.touchSink = sink()
        touch(MotionEvent.ACTION_DOWN)
        touch(MotionEvent.ACTION_UP)
        controller.windowFocusChanged(false)
        return holder to composer
    }

    private val keyboard get() = shadowOf(activity.getSystemService(InputMethodManager::class.java))

    @Test
    fun `the composer's keyboard isn't asked for when the focus moved on before the app's window had the input`() {
        val (holder, composer) = besideComposer()
        composer.requestFocus()
        shadowOf(Looper.getMainLooper()).idle()
        // The reader went on to something that takes no text
        val button = Button(activity).also { it.isFocusableInTouchMode = true }
        holder.addView(button, LinearLayout.LayoutParams(200, 50))
        button.requestFocus()
        controller.windowFocusChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(keyboard.isSoftInputVisible).isFalse()
    }

    @Test
    fun `a focus moved by code while the shade or another app has the input opens no keyboard when the window gets it back late`() {
        val (_, composer) = besideComposer()
        // Room code moves the focus to the composer while another window holds the input; nothing of the person's touched the app's window
        composer.requestFocus()
        shadowOf(Looper.getMainLooper()).idle()
        // The sheet closes a while later: the app's window has the input back, and nobody asked for a keyboard
        pass(REASK_WITHIN_MILLIS + 100)
        controller.windowFocusChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(keyboard.isSoftInputVisible).isFalse()
    }

    @Test
    fun `a composer tapped while the post's window had the input gets its keyboard however late the window has the input back`() {
        val (_, composer) = besideComposer()
        composer.requestFocus()
        shadowOf(Looper.getMainLooper()).idle()
        // A busy phone gives the input back to the app's window more than a second after the tap
        pass(1_500)
        controller.windowFocusChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(keyboard.isSoftInputVisible).isTrue()
    }

    @Test
    fun `a focus moved by code while a sheet of the app's has the input opens no keyboard, however soon the window gets it back`() {
        val (_, composer) = besideComposer()
        // The message's actions sheet, a window of the app's, has the input
        val sheet = Dialog(activity).apply { setContentView(View(activity)) }
        sheet.show()
        Shadow.extract<ShadowViewRootImpl>(sheet.window!!.decorView.parent).callWindowFocusChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(sheet.window!!.decorView.hasWindowFocus()).isTrue()
        composer.requestFocus()
        shadowOf(Looper.getMainLooper()).idle()
        sheet.dismiss()
        controller.windowFocusChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(keyboard.isSoftInputVisible).isFalse()
    }

    @Test
    fun `a row out of its window asks for no keyboard, what it was about to ask goes with it`() {
        val (holder, composer) = besideComposer()
        composer.requestFocus()
        // The list moves the row elsewhere before its ask ran
        holder.removeView(row)
        holder.addView(row, 0, LinearLayout.LayoutParams(200, 100))
        controller.windowFocusChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(keyboard.isSoftInputVisible).isFalse()
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.VANILLA_ICE_CREAM])
    fun `a post taken out with no touch asks no keyboard for whatever takes the focus after it`() {
        val (_, composer) = besideComposer()
        // Below Android 16 the focused surface itself leaves the row; nothing the reader chose has the focus next
        row.clear()
        shadowOf(Looper.getMainLooper()).idle()
        composer.requestFocus()
        controller.windowFocusChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(keyboard.isSoftInputVisible).isFalse()
    }

    @Test
    fun `a row taken out while its post's surface holds the focus leaves the window looking for no other focus until its next turn`() {
        // What Compose's view does when asked for the focus from the window's root: a search that may lay out its list's items
        val asked = mutableListOf<Int>()
        val list = object : View(activity) {
            override fun requestFocus(direction: Int, previouslyFocusedRect: Rect?): Boolean {
                asked += direction
                return super.requestFocus(direction, previouslyFocusedRect)
            }
        }
        val item = FrameLayout(activity)
        val content = LinearLayout(activity)
        (row.parent as ViewGroup).removeView(row)
        item.addView(row, FrameLayout.LayoutParams(200, 100))
        content.addView(list, LinearLayout.LayoutParams(200, 50))
        content.addView(item, LinearLayout.LayoutParams(200, 100))
        activity.setContentView(content)
        shadowOf(Looper.getMainLooper()).idle()
        row.touchSink = sink()
        touch(MotionEvent.ACTION_DOWN)
        touch(MotionEvent.ACTION_UP)
        assertThat(row.postSurface.hasFocus()).isTrue()
        val root = row.rootView as ViewGroup
        val focusability = root.descendantFocusability
        // The list takes the row's item out (a post deleted); nothing is asked to take the focus in its place
        content.removeView(item)
        assertThat(asked).isEmpty()
        assertThat(root.findFocus()).isNull()
        // From the window's next turn on, the focus goes where the reader takes it, and asks no keyboard
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(root.descendantFocusability).isEqualTo(focusability)
        assertThat(asked).isEmpty()
        assertThat(keyboard.isSoftInputVisible).isFalse()
    }

    @Test
    fun `a slot taken from a row whose post's surface holds the focus lets the post's window go and looks for no other focus`() {
        val (_, composer) = besideComposer()
        row.clear()
        assertThat(row.postSurface.hasFocus()).isFalse()
        assertThat(composer.hasFocus()).isFalse()
        shadowOf(Looper.getMainLooper()).idle()
        controller.windowFocusChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(composer.hasFocus()).isFalse()
        assertThat(keyboard.isSoftInputVisible).isFalse()
    }

    @Test
    fun `the row says when the keyboard shows over its post's input, and when it closes or the input goes`() {
        val told = mutableListOf<Boolean>()
        var keyboard = 0
        row.keyboardHeight = { keyboard }
        val (_, composer) = besideComposer()
        row.onKeyboardOver = { told += it }
        // The keyboard over the post, then closed by itself
        keyboard = 800
        row.viewTreeObserver.dispatchOnPreDraw()
        assertThat(told).containsExactly(true)
        keyboard = 0
        row.viewTreeObserver.dispatchOnPreDraw()
        assertThat(told).containsExactly(true, false).inOrder()
        // Over the composer that took the focus from the post, the keyboard isn't the post's
        keyboard = 800
        row.viewTreeObserver.dispatchOnPreDraw()
        composer.requestFocus()
        row.viewTreeObserver.dispatchOnPreDraw()
        assertThat(told).containsExactly(true, false, true, false).inOrder()
    }

    @Test
    fun `a view that takes the focus from the post's surface while the app's window has the input, or takes no text, gets no keyboard from it`() {
        val composer = EditText(activity)
        val button = Button(activity)
        val holder = LinearLayout(activity)
        (row.parent as ViewGroup).removeView(row)
        holder.addView(row, LinearLayout.LayoutParams(200, 100))
        holder.addView(button, LinearLayout.LayoutParams(200, 50).also { button.isFocusableInTouchMode = true })
        holder.addView(composer, LinearLayout.LayoutParams(200, 50).also { composer.showSoftInputOnFocus = false })
        activity.setContentView(holder)
        shadowOf(Looper.getMainLooper()).idle()
        row.touchSink = sink()
        val keyboard = shadowOf(activity.getSystemService(InputMethodManager::class.java))
        // The app's window has the input: the composer's own ask counts, nothing is asked again
        touch(MotionEvent.ACTION_DOWN)
        touch(MotionEvent.ACTION_UP)
        composer.showSoftInputOnFocus = true
        composer.requestFocus()
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(keyboard.isSoftInputVisible).isFalse()
        // A button, and a field that opens no keyboard on focus: nothing either
        for (next in listOf(button, composer.also { it.showSoftInputOnFocus = false })) {
            touch(MotionEvent.ACTION_DOWN, downTime = 2)
            touch(MotionEvent.ACTION_UP, downTime = 2)
            controller.windowFocusChanged(false)
            next.requestFocus()
            controller.windowFocusChanged(true)
            shadowOf(Looper.getMainLooper()).idle()
            assertThat(keyboard.isSoftInputVisible).isFalse()
        }
    }

    @Test
    fun `a row kept in sight asks for its placed field as the keyboard's height changes, and stops when let go or detached`() {
        val asked = inList()
        val holder = row.parent as ViewGroup
        var keyboard = 0
        row.keyboardHeight = { keyboard }

        fun frame() = holder.viewTreeObserver.dispatchOnPreDraw()

        frame()
        assertThat(asked).isEmpty()
        // Kept before the keyboard opens: nothing changed yet, nothing asked
        row.keepInSight(true)
        frame()
        assertThat(asked).isEmpty()
        // It opens: the whole row, no field placed
        keyboard = 500
        frame()
        assertThat(asked).containsExactly(Rect(0, 0, 200, 100))
        // Unchanged: a reader's own scroll is left alone
        frame()
        assertThat(asked).hasSize(1)
        row.keepInSight(false)
        keyboard = 0
        frame()
        assertThat(asked).hasSize(1)
        // A field placed: the field is what stays in sight, not the whole row (a tall post's field at its foot)
        row.placeFor(SpiralPostField(10, 70, 50, 90)) {}
        asked.clear()
        row.keepInSight(true)
        keyboard = 500
        frame()
        assertThat(asked).containsExactly(Rect(10, 70, 50, 90))
        // Detached, it leaves nothing on the window
        keyboard = 300
        holder.removeView(row)
        frame()
        assertThat(asked).hasSize(1)
    }

    @Test
    fun `a tap on a card is left to what is under the row`() {
        goes = { false }
        row.touchSink = sink()
        assertThat(touch(MotionEvent.ACTION_DOWN)).isFalse()
        assertThat(touch(MotionEvent.ACTION_UP)).isFalse()
        assertThat(sent).isEmpty()
        assertThat(row.postSurface.hasFocus()).isFalse()
    }

    @Test
    fun `placed for a field, the row asks to show it with the keyboard's room above it, and says so once it stands still`() {
        val asked = inList()
        var placed = 0
        row.placeFor(SpiralPostField(10, 20, 50, 40)) { placed++ }
        // No keyboard seen yet: two fifths of the window, but never less than a phone keyboard takes (240 dp)
        val room = maxOf(row.rootView.height * 2 / 5, (240 * row.resources.displayMetrics.density).roundToInt())
        assertThat(room).isGreaterThan(0)
        assertThat(asked).containsExactly(Rect(10, 20 - room, 50, 40))
        assertThat(placed).isEqualTo(0)
        pass(600)
        assertThat(placed).isEqualTo(1)
    }

    @Test
    fun `a field fits above the keyboard only where the list keeps room for it, measured, and always in a viewer or outside a list`() {
        val field = SpiralPostField(0, 20, 100, 146)
        // Outside a room's timeline no list place is known: placed as it always was
        row.isPortraitDisplay = { false }
        assertThat(row.fitsAboveKeyboard(field)).isTrue()
        row.keyboardMemory.seen(height = 686, windowHeight = row.rootView.height)
        row.navigationBarHeight = { 63 }
        row.keyboardHeight = { 0 }
        // A room in landscape, measured: 525 pixels of list lose 623 to the keyboard to come
        row.listPlace = MutableSpiralPostListPlace().apply {
            top = 231
            bottom = 756
        }
        assertThat(row.fitsAboveKeyboard(field)).isFalse()
        // A keyboard already up: the list is what is left (the layout shrank it), and a field shown in it stays
        row.keyboardHeight = { 686 }
        assertThat(row.fitsAboveKeyboard(field)).isTrue()
        // The same room tall: room to spare
        row.keyboardHeight = { 0 }
        row.listPlace = MutableSpiralPostListPlace().apply {
            top = 231
            bottom = 2_076
        }
        assertThat(row.fitsAboveKeyboard(field)).isTrue()
        // A viewer, which the keyboard only shortens, keeps any field
        row.listPlace = MutableSpiralPostListPlace().apply {
            top = 231
            bottom = 300
        }
        assertThat(row.fitsAboveKeyboard(field)).isFalse()
        val viewer = SpiralPostRowView(activity).apply {
            isViewer = true
            listPlace = row.listPlace
        }
        assertThat(viewer.fitsAboveKeyboard(field)).isTrue()
    }

    @Test
    fun `on a display held upright a row keeps every field, as before, however little the list keeps`() {
        val field = SpiralPostField(0, 20, 100, 1_200)
        row.keyboardMemory.seen(height = 900, windowHeight = row.rootView.height)
        row.navigationBarHeight = { 63 }
        row.keyboardHeight = { 0 }
        row.listPlace = MutableSpiralPostListPlace().apply {
            top = 231
            bottom = 1_100
        }
        // A text area taller than the list keeps above the keyboard, or the app in split screen: in landscape, full screen
        row.isPortraitDisplay = { false }
        assertThat(row.fitsAboveKeyboard(field)).isFalse()
        // Upright, the row is placed as it always was
        row.isPortraitDisplay = { true }
        assertThat(row.fitsAboveKeyboard(field)).isTrue()
    }

    @Test
    fun `a row the list hasn't moved yet isn't placed by its first still frames, and is once it moved and stood still`() {
        inList()
        // One frame per step of the clock: unpaused, Robolectric runs every frame posted at once
        ShadowChoreographer.setPaused(true)
        val frames = { count: Int -> repeat(count) { pass(16) } }
        try {
            var placed = 0
            row.placeFor(SpiralPostField(10, 20, 50, 40)) { placed++ }
            // Five frames standing where it stood when asked: the list's scroll hasn't started
            frames(5)
            assertThat(placed).isEqualTo(0)
            // The list moves it, then it stands still for three frames
            row.translationY = 30f
            frames(1)
            assertThat(placed).isEqualTo(0)
            frames(2)
            assertThat(placed).isEqualTo(0)
            frames(1)
            assertThat(placed).isEqualTo(1)
        } finally {
            ShadowChoreographer.setPaused(false)
        }
    }

    @Test
    fun `a row is placed once it moved and stood still, not by three still frames before the list's scroll started`() {
        // The list's scroll may start a few frames after the ask
        assertThat(isPlaced(stillFrames = 3, hasMoved = false, awaitsMove = true, waited = 50)).isFalse()
        assertThat(isPlaced(stillFrames = 2, hasMoved = true, awaitsMove = true, waited = 100)).isFalse()
        assertThat(isPlaced(stillFrames = 3, hasMoved = true, awaitsMove = true, waited = 100)).isTrue()
        // Nothing had to move, a viewer, or the cap
        assertThat(isPlaced(stillFrames = 9, hasMoved = false, awaitsMove = true, waited = 150)).isTrue()
        assertThat(isPlaced(stillFrames = 3, hasMoved = false, awaitsMove = false, waited = 50)).isTrue()
        assertThat(isPlaced(stillFrames = 0, hasMoved = true, awaitsMove = true, waited = PLACE_MAX_MILLIS)).isTrue()
    }

    @Test
    fun `the viewer, which no list moves, asks to show nothing and says it is placed`() {
        val asked = inList()
        row.isViewer = true
        var placed = 0
        row.placeFor(SpiralPostField(10, 20, 50, 40)) { placed++ }
        pass(600)
        assertThat(asked).isEmpty()
        assertThat(placed).isEqualTo(1)
    }

    @Test
    fun `a finger held still for half a second opens the message's actions once, and the post hears one cancel, then nothing`() {
        holdable()
        touch(MotionEvent.ACTION_DOWN)
        pass(HOLD_MILLIS - 10)
        // A little tremor is still a hold, and reaches the post until the hold fires
        touch(MotionEvent.ACTION_MOVE, x = 10f + HOLD_SLOP_DP * activity.resources.displayMetrics.density / 2)
        assertThat(holds).isEqualTo(0)
        pass(20)
        assertThat(holds).isEqualTo(1)
        assertThat(sent).containsExactly(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_CANCEL).inOrder()
        // The rest of the held gesture is the chat's: kept by the row, never forwarded, no focus for the post
        assertThat(touch(MotionEvent.ACTION_MOVE, x = 40f)).isTrue()
        assertThat(touch(MotionEvent.ACTION_UP, x = 40f)).isTrue()
        pass(HOLD_MILLIS)
        assertThat(holds).isEqualTo(1)
        assertThat(sent).containsExactly(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_CANCEL).inOrder()
        assertThat(row.postSurface.hasFocus()).isFalse()
        // The next tap is a tap again
        touch(MotionEvent.ACTION_DOWN, downTime = 2)
        touch(MotionEvent.ACTION_UP, downTime = 2)
        assertThat(row.postSurface.hasFocus()).isTrue()
    }

    @Test
    fun `a finger that moved further than 10 dp, or lifted early, opens nothing`() {
        holdable()
        touch(MotionEvent.ACTION_DOWN)
        touch(MotionEvent.ACTION_MOVE, x = 10f + HOLD_SLOP_DP * activity.resources.displayMetrics.density + 1)
        // Back where it went down: it moved, so it is a drag
        touch(MotionEvent.ACTION_MOVE)
        pass(HOLD_MILLIS * 2)
        touch(MotionEvent.ACTION_UP)
        assertThat(holds).isEqualTo(0)
        touch(MotionEvent.ACTION_DOWN, downTime = 2)
        pass(HOLD_MILLIS - 100)
        touch(MotionEvent.ACTION_UP, downTime = 2)
        pass(HOLD_MILLIS)
        assertThat(holds).isEqualTo(0)
        // Every touch reached the post all the same
        assertThat(sent).containsExactly(
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_UP,
        ).inOrder()
    }

    @Test
    fun `the viewer has no actions, and a post that didn't take the touch opens none`() {
        row.isViewer = true
        holdable()
        touch(MotionEvent.ACTION_DOWN)
        pass(HOLD_MILLIS * 2)
        touch(MotionEvent.ACTION_UP)
        assertThat(holds).isEqualTo(0)
        row.isViewer = false
        goes = { false }
        touch(MotionEvent.ACTION_DOWN, downTime = 2)
        pass(HOLD_MILLIS * 2)
        assertThat(holds).isEqualTo(0)
    }
}
