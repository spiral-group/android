/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.InputMethodManager
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import io.element.android.features.spiralpost.api.SpiralPostListPlace
import io.element.android.features.spiralpost.host.ipc.SpiralPostField
import io.element.android.features.spiralpost.host.ipc.SpiralPostHover
import io.element.android.features.spiralpost.host.ipc.SpiralPostSurface
import io.element.android.features.spiralpost.host.ipc.SpiralPostTouch
import io.element.android.features.spiralpost.impl.registry.SpiralPostRow
import io.element.android.features.spiralpost.impl.registry.SpiralPostWindow
import io.element.android.libraries.matrix.api.spiral.posts.SpiralHapticStrength
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay
import timber.log.Timber
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * A post's row in the list (W9 § 8.9, I1b § 3): a `SurfaceView` below its window, into which the registry puts a slot's surface package
 * from `:posts`. The window punches a hole where it is, so what Compose draws above (the cover, the list's bars) stays above, and the
 * row's clip rounds the hole. Nothing here decides anything: the registry presents and clears.
 *
 * Touches (AD68 (1), I1b § 5): the surface below its window gets none of its own, so the row owns every touch on the post and forwards a copy
 * to its app through [touchSink], which says whether it went (only while the app shows here, ready). The list takes a vertical drag the
 * normal Compose way, and the app gets `ACTION_CANCEL`; a sideways drag is the post's (W9 § 8.9), so the row holds its parents still for
 * it, before the row's swipe to reply can take it ([SpiralPostGesture]). The app's [claim] of a gesture that began on this row holds them
 * too, for that gesture. A gesture whose down didn't go is left to what is under the row.
 *
 * The full-screen viewer (W9 § 4.8) shows the same app in one of these too, in the same window, so `:posts` only moves the slot.
 *
 * A screen reader (TalkBack inside a live post): the post's window joins the app's accessibility tree under the surface, but only while the
 * app shows here ([isExplorable]); a finger exploring the post reaches its window the way a touch does, through [hoverSink], and is never a
 * touch.
 */
@RequiresApi(SpiralPostPlay.MIN_SDK)
class SpiralPostRowView(context: Context) : FrameLayout(context), SpiralPostRow {
    /** The row's theme: `:posts` makes the slot's WebView in it, so the post's `prefers-color-scheme` follows. */
    var isDark = false

    /** What the row shows behind the post (ARGB), the cover's ground: `:posts` paints it under the page, which draws no background. */
    var ground = Color.TRANSPARENT

    /**
     * It shows the post full screen: what is inside may hold its parents still, and its surface sits above the rows' (still below the
     * window), so no row's surface shows through it where the viewer's page doesn't reach. Set before it is attached.
     */
    var isViewer = false
        set(value) {
            field = value
            surfaceView.setZOrderMediaOverlay(value)
        }

    /** Where the row's touches go (AD68 (1)); none while no post is attached, and then a touch is the list's. */
    var touchSink: SpiralPostTouchSink? = null

    /** Where a screen reader's exploring finger goes (TalkBack inside a live post); none while no post is attached. */
    var hoverSink: SpiralPostHoverSink? = null

    /**
     * Whether a screen reader finds the post's own nodes here: only while its app shows here, ready. Under the cover, the post's tree is
     * no stops, and the cover alone is read.
     */
    var isExplorable = false
        set(value) {
            field = value
            surfaceView.importantForAccessibility = explorability()
        }

    private fun explorability() = if (isExplorable) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS

    /**
     * The message's long press (its actions: reply, react, report), as on any other message: a finger held still on the post in its row
     * for [HOLD_MILLIS] (iOS `SpiralAppSurface`), a field of the post's included. Until then the post has every touch; as it fires the post
     * hears a cancel, as if nothing happened (the shell's POST_DESIGN, «A held finger is the chat's»), and nothing more of that gesture,
     * so a still press's release never picks anything behind the menu. Never in the viewer, which has no actions.
     */
    var onHold: (() -> Unit)? = null

    /**
     * Whether the phone's keyboard shows while the post's window has the input (the post's surface holds the focus), told as it changes:
     * Back is the keyboard's then, however it opened ([io.element.android.features.spiralpost.impl.registry.SpiralPostRegistry.keyboardOver]).
     */
    var onKeyboardOver: ((Boolean) -> Unit)? = null
    private var isKeyboardOver = false

    // Read at each frame: the keyboard's insets reach the window as it lays out and draws for them
    private val watchKeyboard = ViewTreeObserver.OnPreDrawListener {
        tellKeyboardOver()
        // Every keyboard over the room teaches what the next will be, the composer's too: a post's field asks before its own opens
        keyboardMemory.seen(keyboardHeight(), rootView.height)
        true
    }

    private fun tellKeyboardOver(over: Boolean = surfaceView.hasFocus() && keyboardHeight() > 0) {
        if (over == isKeyboardOver) return
        isKeyboardOver = over
        onKeyboardOver?.invoke(over)
    }

    // Focusable only for a moment, in focusPost; never a stop for a screen reader or a key
    private val focusPark = View(context).also {
        it.isFocusable = false
        it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        // A view of no size can't take the focus: one pixel, drawing nothing, under the surface
        addView(it, LayoutParams(1, 1))
    }

    private val gesture = SpiralPostGesture(slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat())

    // A finger held still: where it went down, and how far it may move and still be held (iOS: 10 pt)
    private val holdSlop = HOLD_SLOP_DP * resources.displayMetrics.density
    private var holdX = 0f
    private var holdY = 0f

    // The gesture's last touch forwarded, for the cancel a hold sends; and the held gesture, by its down time, which the row keeps from then
    private var lastForwarded: SpiralPostTouch? = null
    private var heldGesture: Long? = null
    private val hold = Runnable {
        val action = onHold ?: return@Runnable
        val last = lastForwarded ?: return@Runnable
        heldGesture = last.downTime
        Timber.d("A finger held still on a post: the post hears a cancel and the message's actions open")
        touchSink?.onTouch(last.cancelled(at = SystemClock.uptimeMillis()))
        gesture.end()
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        action()
    }
    private var surfaceView = newSurfaceView()

    override val window: SpiralPostWindow?
        get() {
            if (!isAttachedToWindow || width <= 0 || height <= 0) return null
            // `getHostToken` is what SurfaceControlViewHost takes from Android 11; the input-transfer token replaces it only from 15
            @Suppress("DEPRECATION")
            val token = surfaceView.hostToken ?: return null
            val displayId = display?.displayId ?: return null
            return SpiralPostWindow(displayId = displayId, width = width, height = height, isDark = isDark, ground = ground, hostToken = token)
        }

    override fun present(surface: Any) {
        val post = surface as? SpiralPostSurface ?: return
        surfaceView.setChildSurfacePackage(post.surfacePackage)
    }

    /**
     * Takes the slot's surface out. Below Android 16 a `SurfaceView` can't let go of its package, so it is replaced: the old one releases
     * the package as it leaves its window, and can never take the slot's layer back from the row that shows it now.
     */
    override fun clear() {
        // A surface taken out with no touch hands the input to nothing the reader chose: no keyboard is asked for whatever gets the focus
        isClearing = true
        try {
            // The post's window lets the input go with its surface, and the window looks for no other focus (holdWindowFocus)
            if (surfaceView.hasFocus()) {
                holdWindowFocus()
                surfaceView.clearFocus()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                surfaceView.clearChildSurfacePackage()
            } else {
                removeView(surfaceView)
                surfaceView = newSurfaceView()
            }
        } finally {
            isClearing = false
        }
    }

    private var isClearing = false

    // A vertical swipe belongs to the list: nothing inside the row holds its parents still (W9 § 8.9); only a sideways drag or the app's claim does
    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) = Unit

    override fun claim(downTime: Long) {
        if (!gesture.claim(downTime)) return
        // That it happened, never where: no coordinate of a post is logged
        Timber.d("A post kept its gesture: the list holds still until it ends")
        parent?.requestDisallowInterceptTouchEvent(true)
    }

    private fun holdSideways() {
        Timber.d("A sideways drag on a post: the list and the row hold still until it ends")
        parent?.requestDisallowInterceptTouchEvent(true)
    }

    override fun haptic(strength: SpiralHapticStrength) {
        performHapticFeedback(strength.feedbackConstant())
    }

    /** The phone's keyboard's height over the window now, in pixels; a test's own. */
    @VisibleForTesting
    internal var keyboardHeight: () -> Int = { rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0 }

    /** What keyboards were seen at which window height; the process's own, a test's own. */
    @VisibleForTesting
    internal var keyboardMemory: SpiralPostKeyboardMemory = SpiralPostKeyboardMemory.shared

    // The field the row was last placed for, in its pixels: what stays in sight while the page holds the keyboard
    private var placedField: Rect? = null

    // While the post's page holds the keyboard: the keyboard's height last seen, so the row asks to stay in sight only as it changes
    private var keptAtKeyboard = NOT_KEPT
    private val stayInSight = ViewTreeObserver.OnPreDrawListener {
        val keyboard = keyboardHeight()
        keyboardMemory.seen(keyboard, rootView.height)
        if (keptAtKeyboard != NOT_KEPT && keyboard != keptAtKeyboard) {
            keptAtKeyboard = keyboard
            // As the keyboard opens, closes or changes, the list (Compose's) scrolls the field the row was placed for (the whole row when
            // none) back into what the keyboard leaves; between changes a reader's own scroll is left alone
            requestRectangleOnScreen(placedField ?: Rect(0, 0, width, height), true)
        }
        true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(watchKeyboard)
    }

    // Out of the window the row keeps nothing in sight (its listener isn't left on the window's observer), waits for no place and no hold
    override fun onDetachedFromWindow() {
        keepInSight(false)
        placing = null
        removeCallbacks(watchPlace)
        removeCallbacks(hold)
        removeCallbacks(askKeyboardForFocused)
        stopAskingKeyboard()
        viewTreeObserver.removeOnPreDrawListener(watchKeyboard)
        tellKeyboardOver(over = false)
        if (isTakenOutWithFocus()) holdWindowFocus()
        super.onDetachedFromWindow()
    }

    // Mid-removal: a parent still counts its child as the way to the focus, which the child (the row's, the surface's) gave up a moment
    // ago. Out of its window the row is past that
    private fun isTakenOutWithFocus() = generateSequence<View>(this) { it.parent as? View }
        .zipWithNext()
        .any { (child, parent) -> (parent as? ViewGroup)?.focusedChild === child && !child.hasFocus() }

    /**
     * Until the main thread's next turn, the window looks for no new focus. A focused view taken out of a window makes Android look for
     * another at once, from the window's root down; in a Compose list that search lays out items beyond the list's bounds, and when the
     * removal is Compose's own (a post deleted while its surface held the focus), it does so while Compose applies its changes and
     * crashes («pending composition has not been applied»). The focus goes nowhere then, as nothing the reader chose takes it.
     */
    private fun holdWindowFocus() {
        val root = rootView as? ViewGroup ?: return
        val was = root.descendantFocusability
        if (was == FOCUS_BLOCK_DESCENDANTS) return
        Timber.d("A post's focused surface leaves its window: the window looks for no other focus until its next turn")
        root.descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        root.post { root.descendantFocusability = was }
    }

    // Waiting for the row to stand still after placeFor: what to say then, since when, where it stood at the last frame, for how many
    // frames it stood still, and whether it moved at all (the list's scroll may start a few frames after the ask)
    private var placing: (() -> Unit)? = null
    private var placingSince = 0L
    private var placingTop = 0
    private var stillFrames = 0
    private var hasMoved = false
    private var awaitsMove = false
    private val watchPlace: Runnable = Runnable {
        val placed = placing ?: return@Runnable
        val top = topInWindow()
        if (top == placingTop) stillFrames++ else stillFrames = 0
        if (top != placingTop) hasMoved = true
        placingTop = top
        val waited = SystemClock.uptimeMillis() - placingSince
        if (!isPlaced(stillFrames, hasMoved, awaitsMove, waited)) {
            postOnAnimation(watchPlace)
            return@Runnable
        }
        placing = null
        placed()
    }

    private fun topInWindow(): Int = IntArray(2).also(::getLocationInWindow)[1]

    /**
     * Asks the list to show the field with room above it for the keyboard: opening, the keyboard moves the list up by its height at once,
     * and a field nearer the top than that would leave the screen. The keyboard's height is the last one seen, else two fifths of the
     * window of this height (not after a rotation); with the keyboard already open nothing moves, and the field is only brought into
     * sight. Once the row has moved and stood still for a few frames (the list's scroll is animated, and may start a few frames late), or
     * stood still for [UNMOVED_MILLIS] (nothing had to move), or after [PLACE_MAX_MILLIS] in any case, [placed] is said.
     */
    override fun placeFor(field: SpiralPostField, placed: () -> Unit) {
        removeCallbacks(watchPlace)
        placedField = Rect(field.left, field.top, field.right, field.bottom)
        awaitsMove = !isViewer
        if (!isViewer) {
            val room = if (keyboardHeight() > 0) 0 else expectedKeyboard()
            requestRectangleOnScreen(Rect(field.left, field.top - room, field.right, field.bottom), true)
        }
        placing = placed
        placingSince = SystemClock.uptimeMillis()
        placingTop = topInWindow()
        stillFrames = 0
        hasMoved = false
        postOnAnimation(watchPlace)
    }

    /**
     * Whether [field] can stay in sight in the list once the keyboard is open, from the space measured now: the list's place in the window
     * ([listPlace]), the keyboard's height now or as expected ([expectedKeyboard]) and the navigation bar's. A viewer always can, and so
     * can a row outside a room's timeline (no list place), which is placed as it always was, and any row on a phone held upright
     * ([isPortraitDisplay]): there a row is placed as before whatever its field (a tall text area, the app in split screen).
     */
    override fun fitsAboveKeyboard(field: SpiralPostField): Boolean {
        if (isViewer || isPortraitDisplay()) return true
        val list = listPlace?.takeIf { it.isKnown } ?: return true
        val now = keyboardHeight()
        return fieldFitsAboveKeyboard(
            fieldHeight = field.bottom - field.top,
            listTop = list.top,
            listBottom = list.bottom,
            keyboardNow = now,
            keyboardExpected = if (now > 0) now else expectedKeyboard(),
            navigationBar = navigationBarHeight(),
        )
    }

    /** Where the timeline's list shows in the window, its layout's word; none outside a room's timeline. */
    var listPlace: SpiralPostListPlace? = null

    /** Whether the display stands upright now, whatever part of it the app's window has (split screen); a test's own. */
    @VisibleForTesting
    internal var isPortraitDisplay: () -> Boolean = {
        val display = context.getSystemService(WindowManager::class.java)?.maximumWindowMetrics?.bounds
        if (display != null) display.height() > display.width() else resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
    }

    /** The navigation bar's part of the window's bottom now, in pixels; a test's own. */
    @VisibleForTesting
    internal var navigationBarHeight: () -> Int = { rootWindowInsets?.getInsets(WindowInsets.Type.navigationBars())?.bottom ?: 0 }

    // The keyboard this window's height last saw, else as much as a phone keyboard takes at least
    private fun expectedKeyboard(): Int =
        keyboardMemory.expected(rootView.height, atLeast = (KEYBOARD_AT_LEAST_DP * resources.displayMetrics.density).roundToInt())

    override fun bringIntoSight(place: SpiralPostField) {
        // A viewer shows all of its post
        if (!isViewer) requestRectangleOnScreen(Rect(place.left, place.top, place.right, place.bottom), true)
    }

    override fun keepInSight(keep: Boolean) {
        val observer = viewTreeObserver
        observer.removeOnPreDrawListener(stayInSight)
        keptAtKeyboard = NOT_KEPT
        if (!keep) {
            placedField = null
            return
        }
        // From the keyboard as it is now (still closed, as the row was just placed): at each frame its height changes (it may open at
        // once), the row's field is brought back in sight
        keptAtKeyboard = keyboardHeight()
        observer.addOnPreDrawListener(stayInSight)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val sink = touchSink ?: return false
        // The rest of a held gesture is the chat's: kept here, never forwarded
        if (event.actionMasked != MotionEvent.ACTION_DOWN && event.downTime == heldGesture) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) heldGesture = null
            return true
        }
        val outcome = gesture.onEvent(
            actionMasked = event.actionMasked,
            downTime = event.downTime,
            x = event.x,
            y = event.y,
            forward = { SpiralPostTouch.of(event).let { touch -> sink.onTouch(touch).also { if (it) lastForwarded = touch } } },
            cancel = { sink.onTouch(SpiralPostTouch.of(event).cancelled()) },
        )
        val went = outcome == SpiralPostGesture.Outcome.Went
        followHold(event, went)
        // Seen after the list (Compose's last pass), but within its slop and before a row's swipe (three slops): a sideways drag stays here
        if (went && event.actionMasked == MotionEvent.ACTION_MOVE && gesture.isSideways(event.x, event.y)) holdSideways()
        // A tap that reached the post gives its window the input focus, so a field the tap reached takes the keyboard; a drag the list
        // took doesn't, nor a tap whose end the post never had
        if (went && event.actionMasked == MotionEvent.ACTION_UP) focusPost()
        return outcome != SpiralPostGesture.Outcome.Passed
    }

    /**
     * A screen reader's finger exploring the post (TalkBack's touch exploration reaches the app's window, never the post's): forwarded to the
     * post's window, where its page finds the node under the finger. Never handed on to the surface here, whose own hover would put the
     * screen reader on the whole post instead.
     */
    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        // A mouse's hover is no reader's finger: the page never hears of it
        val sink = hoverSink?.takeIf { isExplorable && context.isReaderExploring() } ?: return false
        return sink.onHover(SpiralPostHover.of(event))
    }

    /** A finger that went down on the post in its row and stays still opens the message's actions after [HOLD_MILLIS]; nothing else does. */
    private fun followHold(event: MotionEvent, went: Boolean) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(hold)
                heldGesture = null
                if (!went || isViewer || onHold == null) return
                holdX = event.x
                holdY = event.y
                postDelayed(hold, HOLD_MILLIS)
            }
            MotionEvent.ACTION_MOVE -> if (!went || hypot(event.x - holdX, event.y - holdY) > holdSlop) removeCallbacks(hold)
            else -> removeCallbacks(hold)
        }
    }

    override fun takeInput() = focusPost()

    override val hasInput: Boolean get() = surfaceView.hasFocus()

    /**
     * Gives the post's window the input focus. A touch on the app's window takes it from the post's (the system moves the focus to the
     * window touched, and every touch here is the app's), and a SurfaceView grants it to its window again only as its own focus changes:
     * one that has it already lets it go to [focusPark], inside the row, and takes it back. The SurfaceView is focusable only from here
     * until it loses the focus, so neither a key nor a screen reader ever stops on it.
     */
    private fun focusPost() {
        if (surfaceView.hasFocus()) {
            focusPark.isFocusable = true
            focusPark.isFocusableInTouchMode = true
            focusPark.requestFocus()
        }
        surfaceView.isFocusable = true
        surfaceView.isFocusableInTouchMode = true
        surfaceView.requestFocus()
        focusPark.isFocusable = false
    }

    /**
     * A view of the app's (the room's composer) took the focus from the post's surface while the post's window had the input. The system
     * gives the input back to the app's window only some frames later (measured: 30 ms; longer on a busy phone), so the keyboard that view
     * asked for as it took the focus was refused («not served»). It is asked for again once the app's window has the input back, if that
     * view still has the focus, takes text and opens the keyboard on focus (plan «two narrow focus rules», (2)): a person's tap on that view
     * brings the input back however long the phone takes. Not when a sheet or a dialog of the app's has the input as the focus moves:
     * that focus is room code's, and the window gets the input back only as the sheet closes, no reason for a keyboard then (plan :547).
     * Nor after [REASK_WITHIN_MILLIS]: the shade or another app's window had it, and the person comes back to no keyboard.
     */
    private val askKeyboardForFocused: Runnable = Runnable {
        stopAskingKeyboard()
        val focused = rootView.findFocus()?.takeIf { it.onCheckIsTextEditor() && (it as? TextView)?.showSoftInputOnFocus != false }
            ?: return@Runnable
        if (anotherWindowHasInput()) {
            Timber.d("A focus moved off a post while a sheet or a dialog of the app's has the input: no keyboard is asked for")
            return@Runnable
        }
        // Still that view, still taking text: a Compose field's view keeps the focus after its field let go
        val show = {
            if (focused.isFocused && focused.onCheckIsTextEditor()) context.getSystemService(InputMethodManager::class.java)?.showSoftInput(focused, 0)
        }
        if (hasWindowFocus()) {
            show()
            return@Runnable
        }
        val asking = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (!hasFocus) return@OnWindowFocusChangeListener
            stopAskingKeyboard()
            // After the input method's own start on the window's focus
            post(show)
        }
        viewTreeObserver.addOnWindowFocusChangeListener(asking)
        askingKeyboard = asking
        postDelayed(giveUpAskingKeyboard, REASK_WITHIN_MILLIS)
    }

    private val giveUpAskingKeyboard = Runnable {
        if (askingKeyboard != null) Timber.d("The app's window didn't get the input back soon after a focus moved: no keyboard is asked for")
        stopAskingKeyboard()
    }

    // Waiting for the app's window to have the input, to ask for the keyboard of the view that took the focus from the post
    private var askingKeyboard: ViewTreeObserver.OnWindowFocusChangeListener? = null

    private fun stopAskingKeyboard() {
        removeCallbacks(giveUpAskingKeyboard)
        askingKeyboard?.let(viewTreeObserver::removeOnWindowFocusChangeListener)
        askingKeyboard = null
    }

    /** Whether another window of the app's (a sheet, a dialog) has the input now; a test's own. */
    @VisibleForTesting
    internal var anotherWindowHasInput: () -> Boolean = {
        WindowInspector.getGlobalWindowViews().any { it !== rootView && it.hasWindowFocus() }
    }

    /** The post's surface: for a test of where the focus goes. */
    @VisibleForTesting
    internal val postSurface: View get() = surfaceView

    private fun newSurfaceView() = SurfaceView(context).also {
        // Below Android 16 a cleared row makes a new one: the viewer's keeps its place above the rows', and a screen reader's view of it
        if (isViewer) it.setZOrderMediaOverlay(true)
        it.importantForAccessibility = explorability()
        // Focused, a SurfaceView hands the input focus to the window it embeds (the post's), and takes it back when it loses it. Focusable
        // only while focusPost gave it the focus
        it.isFocusable = false
        it.setOnFocusChangeListener { view, hasFocus ->
            tellKeyboardOver()
            if (!hasFocus) {
                view.isFocusableInTouchMode = false
                view.isFocusable = false
                // Read now: the post's window held the input as a view of the app's took the focus
                if (!hasWindowFocus() && !isClearing) post(askKeyboardForFocused)
            }
        }
        addView(it, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }
}

/** Where a row's touches go (AD68 (1)): whether the touch went to the post's app. */
fun interface SpiralPostTouchSink {
    fun onTouch(touch: SpiralPostTouch): Boolean
}

/** Whether a screen reader explores the screen by touch (TalkBack): its finger hovers, and its double-tap acts for it. */
internal fun Context.isReaderExploring(): Boolean = getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true

/**
 * Whether any accessibility service is on (TalkBack, Switch Access, Voice Access, …): each acts on a post's nodes for the person, whose
 * action on the post through it is their touch (operator, 2026-12-09).
 */
internal fun Context.isAssistiveOn(): Boolean = getSystemService(AccessibilityManager::class.java)?.isEnabled == true

/** Where a screen reader's exploring finger on a row goes (TalkBack inside a live post): whether it went to the post's app. */
fun interface SpiralPostHoverSink {
    fun onHover(hover: SpiralPostHover): Boolean
}

// The row keeps nothing in sight
private const val NOT_KEPT = -1

/**
 * What a phone keyboard takes at least, with its row of suggestions, before one was seen in a window of this height: two fifths of a
 * landscape window fall short of it (measured on the emulator: 686 of 1,080 pixels, 261 dp).
 */
private const val KEYBOARD_AT_LEAST_DP = 240f

/** How long a finger held still on a post opens the message's actions (iOS `SpiralAppSurface`: 0.5 s), and how far it may move (10 dp). */
internal const val HOLD_MILLIS = 500L
internal const val HOLD_SLOP_DP = 10f

/**
 * Whether a row placed for a field [waited] milliseconds ago is where it goes: it moved ([hasMoved]) and has stood still for
 * [STILL_FRAMES] since, or it stood still for [UNMOVED_MILLIS] (nothing had to move; the list's scroll starts within a few frames of the
 * ask, so a row that hasn't moved yet isn't placed by three still frames alone), or it needed no move ([awaitsMove] false: a viewer), or
 * [PLACE_MAX_MILLIS] passed in any case.
 */
internal fun isPlaced(stillFrames: Int, hasMoved: Boolean, awaitsMove: Boolean, waited: Long): Boolean {
    val isStill = stillFrames >= STILL_FRAMES && (hasMoved || !awaitsMove || waited >= UNMOVED_MILLIS)
    return isStill || waited >= PLACE_MAX_MILLIS
}

private const val STILL_FRAMES = 3
private const val UNMOVED_MILLIS = 150L
internal const val PLACE_MAX_MILLIS = 500L

/**
 * How soon after a focus moved off a post the app's window must have the input back for the keyboard to be asked for again, when no window
 * of the app's had it meanwhile (the shade, another app's): long past a busy phone's return of the input to a person's tap (plan :547).
 */
internal const val REASK_WITHIN_MILLIS = 3_000L
