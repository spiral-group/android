/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import io.element.android.features.spiralpost.host.ipc.SpiralPostField
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay
import timber.log.Timber

/**
 * The root of a slot's window in `:posts` (AD68 (1), I1b § 5–6). Its window sits below the app's and gets no input of its own: every touch
 * here is one the main process forwarded, dispatched by the service.
 *
 * - When the page asks its parents not to intercept (a drag it keeps, a selection), [onClaim] tells the main process, once per gesture,
 *   naming the gesture by its down time, so the main process holds its list still for that gesture only.
 * - After a tap (or a screen reader's double-tap on a field, [readerField]), the page's editor asks for the keyboard and the system refuses
 *   an embedded window's request; this asks for it instead (I1b § 6, measured), and says whether the page holds the keyboard ([onEditing]).
 *   It says so again when the page lets it go: its window lost the focus to another window, Back dropped it ([dropKeyboard]), or the slot
 *   stopped showing its post ([leave]).
 * - Whenever the page lets go of the focus, a plain view of its own takes it ([letGoOfFocus]): a page left with no focus at all gets it back
 *   as soon as a hardware key leaves touch mode, and shows its caret or focus ring again beside the app's (plan :550). What the page held
 *   when its window lost the focus is its own again when the window gets it back ([dispatchWindowFocusChanged]), so a game played with
 *   hardware keys hears them after the shade or a sheet came and went.
 * - What a screen reader hears of the page goes through [onRequestSendAccessibilityEvent]: nothing while the post isn't shown
 *   ([isExposed]), its announcements limited, and no focus taken unless the reader reached this post just now (a hover, an action of
 *   theirs, a touch).
 */
@RequiresApi(SpiralPostPlay.MIN_SDK)
@SuppressLint("ViewConstructor")
internal class SpiralPostTouchRoot(
    context: Context,
    private val onClaim: (downTime: Long) -> Unit,
    private val onEditing: (Boolean) -> Unit,
    private val onField: (SpiralPostField) -> Unit,
    // Required, no default: a root built without it would let a key's activation count for nothing, silently
    private val onKeyActivation: () -> Unit,
    private val keyboard: Keyboard = SystemKeyboard(context),
    private val nowMillis: () -> Long = SystemClock::uptimeMillis,
) : FrameLayout(context), SpiralReaderMoveHold, SpiralReaderPlaceKeep {
    private var gesture = NO_GESTURE
    private var isFocusLossHeld = false

    // The page let go of the focus only because its window lost it: it takes the focus again when the window gets it back
    private var isParkedForWindow = false
    private var claimed = false
    private var isEditing = false

    // Since the gesture's down: what the page asked to show, and where it ended; the field a tap reached, for the main process to place
    private val fieldAsked = Rect()
    private var upX = 0
    private var upY = 0

    // The page asked for the keyboard; the main process places the row, then says so ([showKeyboard])
    private var awaitsPlace = false
    private val askForKeyboard = Runnable { askForKeyboard() }

    // This tap's field is asked for once more when the input method hadn't served the page yet
    private var mayAskAgain = false
    private val tellHeldFocusLoss = Runnable { tellHeldFocusLoss() }

    /** The page's view, which the keyboard is asked for; none while the slot is between WebViews. */
    var page: View? = null
        set(value) {
            (field as? SpiralPostWebView)?.let {
                it.readerMoves = SpiralReaderMoveHold.None
                it.readerPlace = SpiralReaderPlaceKeep.None
            }
            field = value
            (value as? SpiralPostWebView)?.let {
                it.readerMoves = this
                it.readerPlace = this
            }
            keepPassUntil = Long.MIN_VALUE
            heldMove = null
            heldClear = null
            isHoldingMove = false
        }

    // A screen reader's swipe through the page is under way: the page's focus events wait, the last one kept for where it lands, and the
    // first focus cleared (the reader's node it left) for the same
    private var isHoldingMove = false
    private var heldMove: AccessibilityEvent? = null
    private var heldClear: AccessibilityEvent? = null

    // Until when the page's scrolls of a refused swipe are kept from the reader: WebView scrolls to the nodes it passed, then back, a frame
    // or two after the swipe ended (measured)
    private var quietScrollsUntil = Long.MIN_VALUE

    override fun begin() {
        isHoldingMove = true
        heldMove = null
        heldClear = null
    }

    /**
     * The swipe ended. Landed, the reader hears its node left and the one it landed on; refused, nothing: the reader is where they were.
     * Nothing of the nodes passed on the way (their focus taken and cleared again, the page scrolled to them) is heard either way (plan
     * «Hardening (hardening 12's lane…)», (3)).
     */
    override fun end(landed: Boolean) {
        isHoldingMove = false
        val focus = heldMove
        val clear = heldClear
        heldMove = null
        heldClear = null
        if (!landed) quietScrollsUntil = nowMillis() + Limits.QUIET_SCROLLS_MILLIS
        if (!landed || focus == null) return
        page?.let { page -> listOfNotNull(clear, focus).forEach { requestSendAccessibilityEvent(page, it) } }
    }

    /**
     * Where the page's focus goes when it lets go of it: a plain view (a view group could hand it on to the page as touch mode ends), of
     * no size, never a stop for a screen reader. Focusable only while it holds the focus.
     */
    private val focusPark = View(context).also {
        it.isFocusable = false
        it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        it.setOnFocusChangeListener { view, hasFocus ->
            if (!hasFocus) {
                view.isFocusableInTouchMode = false
                view.isFocusable = false
            }
        }
        addView(it, LayoutParams(1, 1))
    }

    /**
     * Whether a screen reader may see the page: only while the slot shows a bound post that answers. Hidden, its nodes are no stops and say
     * nothing ([onRequestSendAccessibilityEvent]).
     */
    var isExposed = false
        set(value) {
            field = value
            importantForAccessibility = if (value) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }

    // When the reader last reached this post themselves (a hover, a screen reader's action, a touch), and when the page last announced
    private var reachedAt = Long.MIN_VALUE
    private var reachedBefore = Long.MIN_VALUE
    private var announcedAt = Long.MIN_VALUE

    // When the page last moved the input focus with the reader's leave (a `focus()` within the moment after a reach), which a screen
    // reader then follows on its own
    private var pageMovedAt = Long.MIN_VALUE

    // Whether the reader's last action reached the post, so a move of it that came to nothing has a reach to take back
    private var isReachGranted = false

    // A place kept for the reader ([keep]): when the last one was, whether another may be (only once the reader acted since), and until when
    // the page's focus move it makes reaches the reader
    private var keptAt = Long.MIN_VALUE
    private var mayKeep = false
    private var keepPassUntil = Long.MIN_VALUE

    init {
        isExposed = false
    }

    /** The reader reached this post just now: a screen reader's action on one of its nodes, or their exploring finger. */
    fun reached() {
        reachedBefore = reachedAt
        reachedAt = nowMillis()
        isReachGranted = true
        mayKeep = true
    }

    /**
     * The page removed the node the reader's focus was on, and puts it on its node nearest that one ([SpiralPostNodeProvider.lost]): that
     * focus move reaches the reader now, however long ago they reached the post, so they don't lose their place. Once a
     * [Limits.KEEP_EVERY_MILLIS] at most, and only once until the reader acts again: a page that keeps remaking its nodes can't hold the
     * reader's focus with it. Never while the post isn't shown.
     */
    override fun canKeep(): Boolean {
        val isEarly = keptAt != Long.MIN_VALUE && nowMillis() - keptAt in 0 until Limits.KEEP_EVERY_MILLIS
        return isExposed && mayKeep && !isEarly
    }

    override fun keep(): Boolean {
        if (!canKeep()) return false
        val now = nowMillis()
        mayKeep = false
        keptAt = now
        keepPassUntil = now + Limits.KEEP_PASS_MILLIS
        return true
    }

    /**
     * A screen reader's [action] on one of the page's nodes, which reaches this post ([isReaderReach]): as [reached], except the reader's
     * focus put on the node the page itself just moved the input to. TalkBack follows a page's focus move that way within milliseconds,
     * and counting it as the reader's would let a `focus()` every few seconds hold the moment open for good (plan «a hostile post under
     * TalkBack», (2), seen on the emulator).
     */
    fun readerReached(action: Int) {
        val now = nowMillis()
        val isFollowingPage = pageMovedAt != Long.MIN_VALUE && now - pageMovedAt in 0..Limits.FOLLOW_MILLIS
        if (action == AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS && isFollowingPage) {
            isReachGranted = false
            return
        }
        reached()
    }

    /**
     * The screen reader's move [reached] was told of came to nothing (the swipe on from the page's last node): the post is as reached as before
     * it. Only ever narrows the moment.
     */
    fun withdrawReach() {
        // The reader left the post: a page remaking its nodes on a timer mustn't pull them back in, on every swipe out ([keep])
        mayKeep = false
        // A focus that followed the page granted nothing: the reader's own reach before it stays
        if (!isReachGranted) return
        isReachGranted = false
        reachedAt = reachedBefore
    }

    /**
     * A screen reader's double-tap or text landed on one of the page's fields, at [field] in the page's view (TalkBack inside a live post):
     * what a tap into it is for a finger. The main process, told of the activation just before, gave the post's window the input as after
     * a tap; the page, given the focus here, is asked [KEYBOARD_AFTER_TAP_MILLIS] later whether it holds the field, and the row is placed
     * for it before the keyboard opens ([askForKeyboard]).
     */
    fun readerField(field: Rect) {
        val view = page ?: return
        if (focusPark.isFocused) focusPark.isFocusable = false
        removeCallbacks(askForKeyboard)
        fieldAsked.set(field)
        fieldAsked.offset(view.left, view.top)
        upX = fieldAsked.centerX()
        upY = fieldAsked.centerY()
        view.requestFocus()
        mayAskAgain = true
        postDelayed(askForKeyboard, KEYBOARD_AFTER_TAP_MILLIS)
    }

    /** A screen reader's exploring finger, forwarded by the main process: the page finds the node under it. Never a touch. */
    fun hover(event: MotionEvent) {
        reached()
        // Told first: the page's node under the finger may hold the reader's focus already, and say nothing of the touch then
        page?.let { view ->
            (view as? SpiralExploredPage)?.explored(event.x - view.left, event.y - view.top, event.actionMasked == MotionEvent.ACTION_HOVER_ENTER)
        }
        dispatchGenericMotionEvent(event)
    }

    /**
     * What the page tells a screen reader (a post is hostile input, and its words reach the reader as if they were the app's): nothing while
     * the post isn't shown; an announcement at most every [Limits.ANNOUNCE_EVERY_MILLIS], cut to [Limits.MAX_ANNOUNCEMENT] characters; and the page's own
     * move of the input or the reader's focus only within [Limits.REACHED_MILLIS] of the reader reaching this post, so a `focus()` on a timer
     * takes nothing from another message.
     */
    override fun onRequestSendAccessibilityEvent(child: View, event: AccessibilityEvent): Boolean {
        if (!isExposed) return false
        if (isHoldingMove && event.eventType in HELD_WHILE_MOVING) {
            // Only where the swipe lands is said: its focus moves past nodes the reader can't see first
            when (event.eventType) {
                AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED -> heldMove = AccessibilityEvent(event)
                AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED -> if (heldClear == null) heldClear = AccessibilityEvent(event)
                // A swipe waiting for WebView to scroll to where it landed needn't wait longer
                AccessibilityEvent.TYPE_VIEW_SCROLLED -> (page as? SpiralExploredPage)?.scrolledWhileHeld()
            }
            return false
        }
        val now = nowMillis()
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED && quietScrollsUntil != Long.MIN_VALUE && now < quietScrollsUntil) return false
        return when (event.eventType) {
            AccessibilityEvent.TYPE_ANNOUNCEMENT -> {
                if (announcedAt != Long.MIN_VALUE && now - announcedAt in 0 until Limits.ANNOUNCE_EVERY_MILLIS) return false
                announcedAt = now
                val words = event.text.joinToString(" ")
                event.text.clear()
                event.text.add(words.take(Limits.MAX_ANNOUNCEMENT))
                super.onRequestSendAccessibilityEvent(child, event)
            }
            AccessibilityEvent.TYPE_VIEW_FOCUSED, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED -> {
                val isReached = reachedAt != Long.MIN_VALUE && now - reachedAt in 0..Limits.REACHED_MILLIS
                // The reader's place kept ([keep]): this one focus move
                val isKept = event.eventType == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED && keepPassUntil != Long.MIN_VALUE && now <= keepPassUntil
                if (isKept) keepPassUntil = Long.MIN_VALUE
                val passes = (isReached || isKept) && super.onRequestSendAccessibilityEvent(child, event)
                // The input focus moved by the page, not by the reader's own action, which moves the reader's focus
                if (passes && event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED) pageMovedAt = now
                passes
            }
            else -> super.onRequestSendAccessibilityEvent(child, event)
        }
    }

    /**
     * The page lets go of the focus: [focusPark] takes it, so its field shows no caret and its button no ring, and a hardware key that ends
     * touch mode hands it nothing (a view group would pass the focus on to the page then; a plain view keeps it).
     */
    private fun letGoOfFocus() {
        isParkedForWindow = false
        if (page?.hasFocus() != true) return
        focusPark.isFocusable = true
        focusPark.isFocusableInTouchMode = true
        focusPark.requestFocus()
    }

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
        if (disallowIntercept && gesture != NO_GESTURE && !claimed) {
            claimed = true
            onClaim(gesture)
        }
    }

    /**
     * The page's view asks to show a part of itself: as a field takes the focus, WebView asks for the field, then its caret (measured, API
     * 37). Kept since the gesture's down as the place of the field the tap reached.
     */
    override fun requestChildRectangleOnScreen(child: View, rectangle: Rect, immediate: Boolean): Boolean {
        // A swipe's passing over nodes the reader can't see asks to show each: none of them is a field a tap reached, nor shown
        if (isHoldingMove) return false
        if (child === page) {
            val asked = Rect(rectangle).apply { offset(child.left - child.scrollX, child.top - child.scrollY) }
            if (fieldAsked.isEmpty) fieldAsked.set(asked) else fieldAsked.union(asked)
        }
        return super.requestChildRectangleOnScreen(child, rectangle, immediate)
    }

    /**
     * A hardware key while the post's window has the keys: an activation (Enter, Space, the D-pad's centre, [isActivationKey]) is the
     * reader's touch, told to the main process ([onKeyActivation]), which decides whether it counts; the page hears every key as before.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isActivationKey(event)) onKeyActivation()
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gesture = event.downTime
                claimed = false
                fieldAsked.setEmpty()
                reached()
                // The page takes the focus again as it would in a window nothing was focused in
                isParkedForWindow = false
                if (focusPark.isFocused) focusPark.isFocusable = false
            }
            MotionEvent.ACTION_UP -> {
                gesture = NO_GESTURE
                upX = event.x.toInt()
                upY = event.y.toInt()
                mayAskAgain = true
                // A tap's ask replaces a pending one, its once-more included
                removeCallbacks(askForKeyboard)
                postDelayed(askForKeyboard, KEYBOARD_AFTER_TAP_MILLIS)
                postDelayed(tellHeldFocusLoss, KEYBOARD_AFTER_TAP_MILLIS)
            }
            MotionEvent.ACTION_CANCEL -> {
                gesture = NO_GESTURE
                postDelayed(tellHeldFocusLoss, KEYBOARD_AFTER_TAP_MILLIS)
            }
        }
        return super.dispatchTouchEvent(event)
    }

    /**
     * Every touch on a post is one on the app's window, so the system moves the input focus there at each down, and the row gives it back
     * after a tap. WebView cancels the gesture under way when its window loses the focus (measured: a drag after a tap died after two
     * moves), so a loss during a gesture is told to the page only once it ends, if the focus didn't come back meanwhile (a gain clears it).
     * A loss told is the keyboard's end: another window (the room's composer, the list) has the input now.
     */
    override fun dispatchWindowFocusChanged(hasFocus: Boolean) {
        if (!hasFocus && gesture != NO_GESTURE) {
            isFocusLossHeld = true
            return
        }
        isFocusLossHeld = false
        if (hasFocus) {
            takeFocusBack()
            super.dispatchWindowFocusChanged(true)
        } else {
            loseFocus("its window lost the focus")
        }
    }

    /**
     * The window has the input again (the shade, a sheet or another window had it, and the person came back): the page holds again what it
     * let go of as the window lost it (plan «two narrow focus rules», (1)). A field shows its caret, with no keyboard until a tap asks for it;
     * a game played with hardware keys hears them again. Not after Back or a slot that stopped showing its post, whose let-go stands.
     */
    private fun takeFocusBack() {
        if (!isParkedForWindow) return
        isParkedForWindow = false
        val view = page ?: return
        // The park lets go of it as the page takes it, and is no stop again (its focus listener)
        if (focusPark.isFocused) view.requestFocus()
    }

    private fun tellHeldFocusLoss() {
        if (!isFocusLossHeld || gesture != NO_GESTURE) return
        isFocusLossHeld = false
        loseFocus("its window lost the focus during the gesture")
    }

    /**
     * Another window has the input (the room's composer, another post): whatever the page holds (a field, a button) lets go of the focus
     * with it, so it shows no caret or ring beside the other's, and the keyboard it held or waited for goes.
     */
    private fun loseFocus(why: String) {
        // Before the page hears of its window's loss: after it, WebView takes no text any more, and keeps its field's ring (measured)
        val held = page?.hasFocus() == true
        letGoOfFocus()
        isParkedForWindow = held
        super.dispatchWindowFocusChanged(false)
        letKeyboardGo(why)
    }

    /**
     * A page that took the tap into one of its fields is the keyboard's target. The keyboard doesn't open yet: opening, it moves the list
     * up at once, and a row near the top would leave the screen and its window the focus (measured: the keyboard closed again ~20 ms
     * after the app's window took its inset). The main process places the row for the field first ([onField]), then lets it open
     * ([showKeyboard]). The field is what the page asked to show since the tap went down, or where the tap ended when it asked nothing.
     */
    private fun askForKeyboard() {
        val view = page ?: return
        if (!keyboard.isEditing(view)) {
            // The page holds its field, but the input method serves the post's window only some time after the tap gave it the input (a
            // busy phone): asked once more, rather than a tap into a field that opens nothing (plan «field taps», D)
            if (mayAskAgain && keyboard.holdsField(view)) {
                mayAskAgain = false
                Timber.d("A post's page holds a field the input method doesn't serve yet: the keyboard is asked for once more")
                postDelayed(askForKeyboard, KEYBOARD_AGAIN_MILLIS)
                return
            }
            isEditing = false
            onEditing(false)
            return
        }
        awaitsPlace = true
        mayAskAgain = false
        val field = if (fieldAsked.isEmpty) Rect(upX, upY, upX + 1, upY + 1) else Rect(fieldAsked)
        Timber.d("A post's page took a tap into a field: its row is placed before the keyboard opens")
        onField(SpiralPostField(field.left, field.top, field.right, field.bottom))
    }

    /**
     * The main process placed the row for the field ([onField]) and took Back for it: the keyboard opens, if the page still holds a field,
     * and the page says whether it does. One the page stopped waiting for (its window lost the focus meanwhile) only says it holds none.
     */
    fun showKeyboard() {
        if (!awaitsPlace) {
            Timber.d("A post's keyboard stays shut: its page stopped waiting for it")
            if (!isEditing) onEditing(false)
            return
        }
        awaitsPlace = false
        val view = page ?: return
        isEditing = keyboard.isEditing(view)
        if (isEditing) keyboard.show(view) else Timber.d("A post's keyboard stays shut: its page holds no field any more")
        onEditing(isEditing)
    }

    /** BACK while the page held the keyboard: it goes, and the page's field lets go of focus. */
    fun dropKeyboard() {
        val view = page ?: return
        if (isEditing || awaitsPlace) Timber.d("A post's page lets the keyboard go: Back, or the main process said so")
        keyboard.hide(view)
        letGoOfFocus()
        isEditing = false
        awaitsPlace = false
        onEditing(false)
    }

    /**
     * The slot stops showing its post (hidden, unbound, closed): a gesture under way is cancelled in the page, nothing waits for the end
     * of one, and a keyboard the page held goes, said while the mount is still the bound one.
     */
    fun leave() {
        removeCallbacks(askForKeyboard)
        removeCallbacks(tellHeldFocusLoss)
        isFocusLossHeld = false
        awaitsPlace = false
        if (gesture != NO_GESTURE) {
            val cancel = MotionEvent.obtain(gesture, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            gesture = NO_GESTURE
            try {
                super.dispatchTouchEvent(cancel)
            } finally {
                cancel.recycle()
            }
        }
        letKeyboardGo("its slot stopped showing it")
        letGoOfFocus()
    }

    private fun letKeyboardGo(why: String) {
        // A keyboard still waiting for its row's place never opens either
        awaitsPlace = false
        if (!isEditing) return
        Timber.d("A post's page let the keyboard go: $why")
        isEditing = false
        page?.let(keyboard::hide)
        onEditing(false)
    }

    /** What the root asks of the phone's keyboard; a test's own, so the reports are checked without an input method. */
    interface Keyboard {
        /** Whether [page] holds a field that takes text, with the input method's connection. */
        fun isEditing(page: View): Boolean

        /** Whether a field in [page] has the focus, whether or not the input method serves it. */
        fun holdsField(page: View): Boolean

        fun show(page: View)

        fun hide(page: View)
    }

    private class SystemKeyboard(private val context: Context) : Keyboard {
        private val manager get() = context.getSystemService(InputMethodManager::class.java)

        // The WebView is the active view whenever it has the focus; it is a text editor only while a field in the page has it
        override fun isEditing(page: View) = holdsField(page) && manager?.isActive(page) == true

        override fun holdsField(page: View) = page.hasFocus() && page.onCheckIsTextEditor()

        override fun show(page: View) {
            manager?.showSoftInput(page, 0)
        }

        override fun hide(page: View) {
            manager?.hideSoftInputFromWindow(page.windowToken, 0)
        }
    }

    private companion object {
        const val NO_GESTURE = Long.MIN_VALUE

        // The page's focus events, which a swipe through it sends for every node it passes, and its scrolls to them
        val HELD_WHILE_MOVING = setOf(
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED,
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
        )

        // After WebView's own failed request (I1b § 6: 150 ms, measured)
        const val KEYBOARD_AFTER_TAP_MILLIS = 150L

        // The once-more, when the input method hadn't served the page by then
        const val KEYBOARD_AGAIN_MILLIS = 400L
    }

    internal object Limits {
        /** At most one announcement of a post's every this long; the kit's own notices come far less often. */
        const val ANNOUNCE_EVERY_MILLIS = 2_000L

        /** An announcement's words, cut: the kit's notices fit. */
        const val MAX_ANNOUNCEMENT = 150

        /** How long after the reader reached a post its page may move their focus. */
        const val REACHED_MILLIS = 5_000L

        /** How long after a refused swipe the page's scrolls to the nodes it passed, and back, are kept from the reader. */
        const val QUIET_SCROLLS_MILLIS = 500L

        /** How soon after the page moved the input focus a screen reader's focus put there is taken as following it, not as the reader's. */
        const val FOLLOW_MILLIS = 1_000L

        /** At most one place kept for the reader ([keep]) every this long. */
        const val KEEP_EVERY_MILLIS = 1_000L

        /** How long a place kept lets the page's focus move it makes through: it makes it at once. */
        const val KEEP_PASS_MILLIS = 500L
    }
}
