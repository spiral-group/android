/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.webkit.WebView
import androidx.annotation.RequiresApi
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay
import timber.log.Timber

/**
 * A post's WebView (TalkBack inside a live post): WebView itself, with what a screen reader reaches of its page passed through
 * [SpiralPostNodeProvider], which tells the slot of every action a screen reader takes on the page ([onReaderAction]) and keeps the page's
 * nodes inside the post's frame.
 */
@RequiresApi(SpiralPostPlay.MIN_SDK)
@SuppressLint("ViewConstructor")
internal class SpiralPostWebView(context: Context) : WebView(context), SpiralExploredPage {
    /**
     * A screen reader's action on one of the page's nodes ([AccessibilityNodeInfo]'s `ACTION_*`), told before the page performs it, with the
     * field it lands on (in the view's pixels) when it is a double-tap or text into one of the page's fields, and, for a scroll, whether it
     * is of the node the reader's focus is on.
     */
    var onReaderAction: ((action: Int, field: Rect?, isOnReaderFocus: Boolean) -> Unit)? = null

    /** The page refused a screen reader's move it was told of ([onReaderAction]): it moved the reader nowhere. */
    var onReaderMoveRefused: (() -> Unit)? = null

    /**
     * A screen reader's swipe landed where the list doesn't show the post (under the room's bar, past the list's end): the place, in the
     * view's pixels, the list is to bring into sight, as a list does for its own items a reader moves to.
     */
    var onReaderSight: ((place: Rect) -> Unit)? = null

    /**
     * A screen reader's swipe through the page is under way ([SpiralPostNodeProvider.move]): the page's own focus events wait in the slot's
     * root until it ends, so the reader hears only where it lands. Told once more, landed or not, as it ends.
     */
    var readerMoves: SpiralReaderMoveHold = SpiralReaderMoveHold.None
        set(value) {
            // Out of its slot (retired, or another page in its place): a swipe waiting for its scroll is over
            wrapped?.readerElsewhere()
            field = value
        }

    /** Where a screen reader's place is kept when the page removes the node their focus is on ([SpiralPostNodeProvider.lost]): the slot's root. */
    var readerPlace: SpiralReaderPlaceKeep = SpiralReaderPlaceKeep.None

    // WebView's own provider and its wrapper, made again only when WebView hands out another
    private var wrapped: SpiralPostNodeProvider? = null

    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider? {
        val inner = super.getAccessibilityNodeProvider() ?: return null
        wrapped?.takeIf { it.inner === inner }?.let { return it }
        val provider = SpiralPostNodeProvider(
            inner = inner,
            frame = { frameOf(IntArray(2).also(::getLocationOnScreen)) },
            box = { IntArray(2).also(::getLocationOnScreen).let { Rect(it[0], it[1], it[0] + width, it[1] + height) } },
            frameInWindow = { frameOf(IntArray(2).also(::getLocationInWindow)) },
            onAction = { action, field, isOnReaderFocus -> onReaderAction?.invoke(action, field, isOnReaderFocus) },
            onMoveRefused = { onReaderMoveRefused?.invoke() },
            onSight = { onReaderSight?.invoke(it) },
            nodeKey = { AccessibilityNodeInfo(this, it) },
            moves = object : SpiralReaderMoveHold {
                override fun begin() = readerMoves.begin()

                override fun end(landed: Boolean) = readerMoves.end(landed)
            },
            place = object : SpiralReaderPlaceKeep {
                override fun canKeep() = readerPlace.canKeep()

                override fun keep() = readerPlace.keep()
            },
        )
        wrapped = provider
        return provider
    }

    /**
     * A screen reader's finger on the post (plan «Hardening (hardening 12's lane…)», (1)): a swipe waiting for its scroll landed nowhere the
     * reader heard. WebView tells a screen reader of a node under the finger only when it isn't the node it last told of, and forgets that
     * node only as the reader's focus leaves it; the node touched last holds the reader's focus still, so a second touch on it would say
     * nothing. As the finger comes to the node that holds the focus, its focus is cleared first: WebView forgets it, and the touch is told
     * as any other. Anywhere else (the post's padding, another node) the focus stays where it is until the page tells of another node.
     */
    override fun explored(x: Float, y: Float, isEnter: Boolean) {
        (accessibilityNodeProvider as? SpiralPostNodeProvider)?.explored(x, y, isEnter)
    }

    override fun scrolledWhileHeld() {
        wrapped?.pageScrolled()
    }

    /**
     * Which of the post's pixel rows the app shows, the rest under the room's bar or past the list's end (plan «a hostile post under
     * TalkBack», (3)): the frame a screen reader keeps to is that part.
     */
    var shownRows: IntRange = ALL_ROWS

    /** Where the page shows, from its corner at [location], as the page's nodes count their bounds: the part of it the app shows. */
    private fun frameOf(location: IntArray) = shownFrame(location[0], location[1], width, height, shownRows)
}

/**
 * WebView's accessibility provider, kept to the post: every action is told first ([onAction]), with the field it lands on; every node is
 * clipped to the post's [frame] on the screen, the part of the view's [box] the app shows; and a live region speaks only within its
 * budget ([liveRegions]). A page can place a node anywhere (an absolute button far outside, a label under the composer); clipped, its
 * focus ring stays inside the post, and a node wholly outside it is no stop at all.
 */
@RequiresApi(SpiralPostPlay.MIN_SDK)
internal class SpiralPostNodeProvider(
    val inner: AccessibilityNodeProvider,
    private val frame: () -> Rect,
    private val box: () -> Rect,
    private val frameInWindow: () -> Rect,
    private val onAction: (action: Int, field: Rect?, isOnReaderFocus: Boolean) -> Unit,
    private val onMoveRefused: () -> Unit,
    private val onSight: (place: Rect) -> Unit,
    private val nodeKey: (virtualViewId: Int) -> AccessibilityNodeInfo,
    private val moves: SpiralReaderMoveHold = SpiralReaderMoveHold.None,
    private val place: SpiralReaderPlaceKeep = SpiralReaderPlaceKeep.None,
    private val liveRegions: SpiralLiveRegionBudget = SpiralLiveRegionBudget(SystemClock::uptimeMillis),
    private val later: Handler = Handler(Looper.getMainLooper()),
) : AccessibilityNodeProvider() {
    // A swipe landed on a node WebView is to scroll into the view, its focus event held until it did ([ScrollWait])
    private var waiting: ScrollWait? = null

    // The nodes just outside the view WebView couldn't scroll in ([ScrollWait]): a swipe passes them at once, until one is seen inside the
    // view (a slow scroll, the page changed), when it is forgotten
    private val unscrollable = mutableSetOf<Int>()

    // The page's nodes a reader's service read lately, each with where it showed then, the latest read last; and the highest id read: a
    // node the page makes later has a higher one ([lost])
    private val seen = object : LinkedHashMap<Int, Rect>(SEEN_NODES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Rect>?) = size > SEEN_NODES
    }
    private var newest = Int.MIN_VALUE

    // Every action of the reader's, their finger and a swipe's landing count up: a place kept for them waits on none of these ([lost])
    private var readerActs = 0

    override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? =
        inner.createAccessibilityNodeInfo(virtualViewId)?.also {
            keep(it, virtualViewId)
            saw(virtualViewId, it)
        }

    override fun findAccessibilityNodeInfosByText(text: String?, virtualViewId: Int): MutableList<AccessibilityNodeInfo>? =
        inner.findAccessibilityNodeInfosByText(text, virtualViewId)?.onEach { keep(it, node = null) }

    override fun findFocus(focus: Int): AccessibilityNodeInfo? = inner.findFocus(focus)?.also { keep(it, node = null) }

    override fun addExtraDataToAccessibilityNodeInfo(virtualViewId: Int, info: AccessibilityNodeInfo, extraDataKey: String?, arguments: Bundle?) =
        inner.addExtraDataToAccessibilityNodeInfo(virtualViewId, info, extraDataKey, arguments)

    override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
        // The window's own clear of the reader's focus as the page removed its node (`ViewRootImpl.handleWindowContentChangedEvent`), not the
        // reader leaving it, which clears a node still there
        val isGone = action == AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS && inner.createAccessibilityNodeInfo(virtualViewId) == null
        if (isGone) {
            val isDone = inner.performAction(virtualViewId, action, arguments)
            lost(virtualViewId)
            return isDone
        }
        readerActs++
        // Any other action of the reader's while a swipe waits for its scroll: the reader is elsewhere, the swipe landed nowhere they heard
        if (action !in SpiralPageSwipes) readerElsewhere()
        // Told before: WebView sends the focus event of a move while it performs it, and the slot lets it pass only once reached
        val field = if (action in SpiralFieldActivations) fieldAt(virtualViewId) else null
        onAction(action, field, action in SpiralReaderScrolls && isReaderFocus(virtualViewId))
        val isDone = if (action in SpiralPageSwipes) move(virtualViewId, action, arguments) else inner.performAction(virtualViewId, action, arguments)
        // A move the page refused moved nothing (the swipe out of it): no reach, or the page's focus() could pull the reader back
        if (!isDone && action in SpiralReaderMoves) onMoveRefused()
        return isDone
    }

    /**
     * A screen reader's swipe to the page's next or previous element. WebView's own page navigation ignores the clip, so a page's node
     * placed far outside the post (a fixed button 2,000 px below) would be read (plan «a hostile post under TalkBack», (1)): the swipe goes
     * on past every node the reader can't see, from where WebView put its focus, until one shows in the post ([reachOf]). One of the post
     * the list doesn't show (under the room's bar) is landed on too, and the list asked to bring it into sight ([onSight]), as it does for
     * its own items. The page's focus events wait meanwhile ([moves]), so only where the swipe lands is heard. A swipe that finds nothing
     * more the reader can see is refused, its focus back where it was, so the reader leaves the post; so is one past [MAX_SKIPPED] hidden
     * nodes, and one where WebView can't say where it put the focus or what the node is: whatever WebView stops telling, a hidden node is
     * never heard.
     */
    private fun move(from: Int, action: Int, arguments: Bundle?): Boolean {
        // A swipe before the last one's check: that one landed nowhere the reader heard
        readerElsewhere()
        moves.begin()
        var outcome: Outcome = Outcome.Refused
        try {
            outcome = pass(from, from, action, arguments, isPassingOutside = false)
        } finally {
            // Whatever WebView throws, the hold ends
            when (val it = outcome) {
                Outcome.Refused -> moves.end(landed = false)
                Outcome.Landed -> moves.end(landed = true)
                is Outcome.Scrolling -> ScrollWait(from, it, action, arguments).also { wait -> waiting = wait }.start()
            }
        }
        return outcome != Outcome.Refused
    }

    private sealed interface Outcome {
        data object Refused : Outcome

        data object Landed : Outcome

        /**
         * Landed on [node] outside the view, which WebView is to scroll into it if it can: told only once it did ([ScrollWait]), and the
         * list asked then to bring it into [sight].
         */
        data class Scrolling(val node: Int, val sight: Rect?) : Outcome
    }

    /**
     * One swipe's way from [at] on, past every node the reader can't see; [from] is where the reader's focus is, for a refusal. A node just
     * outside the view is passed too when WebView couldn't scroll it in before ([unscrollable]), and every one when [isPassingOutside], as a
     * swipe goes on from one ([ScrollWait]).
     */
    private fun pass(from: Int, at: Int, action: Int, arguments: Bundle?, isPassingOutside: Boolean): Outcome {
        val start = SystemClock.elapsedRealtimeNanos()
        var passed = 0
        var outcome: Outcome = Outcome.Refused
        try {
            var node = at
            for (skipped in 0..MAX_SKIPPED) {
                passed = skipped
                if (!inner.performAction(node, action, arguments)) {
                    // Nothing further: the page's focus back where the reader's is, when the swipe went past hidden nodes
                    if (node != from) refocus(from)
                    return outcome
                }
                val focus = inner.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
                // The frame the post's page runs in, or a page's whole document, is passed as a hidden node is: a swipe back from the
                // page's first node lands on it, silent, where the reader wants the row's stop before the post (plan «Hardening (hardening 12's
                // lane…)», (8))
                val reach = focus?.let { if (isFrame(it)) Reach.Hidden else reachOf(it) } ?: Reach.Unknown
                val next = focus?.takeIf { reach !is Reach.Unknown }?.let(::idOf)
                if (reach is Reach.Shows) {
                    if (!reach.isOutsideBox && next != null) unscrollable -= next
                    val isPassed = reach.isOutsideBox && next != null && (isPassingOutside || next in unscrollable)
                    if (!isPassed) {
                        outcome = if (reach.isOutsideBox && next != null) {
                            Outcome.Scrolling(next, reach.sight)
                        } else {
                            reach.sight?.let(onSight)
                            Outcome.Landed
                        }
                        return outcome
                    }
                }
                if (next == null) {
                    Timber.w("A screen reader's swipe through a post met a node WebView didn't describe: refused")
                    refocus(from)
                    return outcome
                }
                node = next
            }
            Timber.w("A post's page has more than $MAX_SKIPPED hidden nodes in a row: a swipe through them is refused")
            refocus(from)
            return outcome
        } finally {
            if (passed > 0) {
                val millis = (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0
                Timber.d("A screen reader's swipe went past $passed of a post's hidden nodes in %.1f ms, outcome: $outcome", millis)
            }
        }
    }

    /**
     * A swipe landed on [Outcome.Scrolling.node] just outside the view, as the page's scrolled content is: its focus event waits up to
     * [SCROLL_CHECK_MILLIS] for WebView to scroll it in, less when the page says it scrolled ([pageScrolled]). One WebView couldn't (a
     * `position: fixed` node placed just outside the post, plan «Hardening (hardening 12's lane…)», (5)) would be read with no ring: the
     * swipe goes on past it, and past every other node outside the view after it, and the node is remembered ([unscrollable]), so the next
     * swipe from where the reader is passes it at once, and is refused at once at the page's end: the reader leaves the post.
     */
    private inner class ScrollWait(
        private val from: Int,
        private val landing: Outcome.Scrolling,
        private val action: Int,
        private val arguments: Bundle?,
    ) : Runnable {
        fun start() = later.postDelayed(this, SCROLL_CHECK_MILLIS)

        /** The page said it scrolled: the swipe lands now if WebView scrolled the node in, or waits on. */
        fun early() = later.post { if (waiting === this) land() }

        /** The reader is elsewhere, or the page is gone: the swipe landed nowhere they heard. */
        fun drop() {
            later.removeCallbacks(this)
            waiting = null
            moves.end(landed = false)
        }

        // The time is up
        override fun run() {
            if (waiting !== this || land()) return
            waiting = null
            unscrollable += landing.node
            Timber.d("A screen reader's swipe landed on a post's node WebView couldn't scroll into it: it goes on past it")
            var outcome: Outcome = Outcome.Refused
            try {
                outcome = pass(from, landing.node, action, arguments, isPassingOutside = true)
            } finally {
                // Never another wait: every node outside the view is passed now
                if (outcome != Outcome.Refused) readerActs++
                moves.end(landed = outcome != Outcome.Refused)
                if (outcome == Outcome.Refused) onMoveRefused()
            }
        }

        // Landed when WebView scrolled the node into the view
        private fun land(): Boolean {
            val info = inner.createAccessibilityNodeInfo(landing.node)
            val whole = info?.extras?.unclipped() ?: info?.let { Rect().also(it::getBoundsInScreen) }
            if (whole == null || !Rect.intersects(whole, box())) return false
            later.removeCallbacks(this)
            waiting = null
            readerActs++
            landing.sight?.let(onSight)
            moves.end(landed = true)
            return true
        }
    }

    /** Whether WebView's reader's focus is on node [virtualViewId]. */
    private fun isReaderFocus(virtualViewId: Int): Boolean =
        inner.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.let(::idOf) == virtualViewId

    /** The page scrolled while a swipe through it was held: a swipe waiting for its scroll checks it now. */
    fun pageScrolled() {
        waiting?.early()
    }

    /** The reader's exploring finger at ([x], [y]) in the view's pixels ([SpiralPostWebView.explored]); [isEnter] as it comes to the page. */
    fun explored(x: Float, y: Float, isEnter: Boolean) {
        readerActs++
        readerElsewhere()
        if (isEnter) clearReaderFocusAt(x, y)
    }

    /** The reader is elsewhere (their finger, another action) or the page is gone: a swipe waiting for its scroll landed nowhere. */
    fun readerElsewhere() {
        waiting?.drop()
    }

    /**
     * Node [virtualViewId], read as [info]: where it shows in the page's view, for a place kept near it ([lost]); in the view, so the list
     * scrolled since takes no neighbour for it.
     */
    private fun saw(virtualViewId: Int, info: AccessibilityNodeInfo) {
        seen[virtualViewId] = inView(Rect().also(info::getBoundsInScreen))
        if (virtualViewId > newest) newest = virtualViewId
    }

    /** [onScreen] in the page's view ([box]). */
    private fun inView(onScreen: Rect): Rect {
        val box = box()
        return Rect(onScreen).apply { offset(-box.left, -box.top) }
    }

    /**
     * The page removed node [gone], which the reader's focus was on (plan «Hardening (hardening 12's lane…)», (2)): the window cleared
     * their focus, and TalkBack would put it back on what it last focused outside the post (the room's Back), so the reader loses their
     * place. Their focus goes to the post's node nearest where [gone] showed instead ([keepPlace]), unless the reader acts first: a swipe
     * waiting for its scroll is waited for, and keeps no place when it lands; a focus the page moved itself (a quiz's next question) stands.
     */
    private fun lost(gone: Int) {
        val where = seen.remove(gone) ?: inView(frame())
        val acts = readerActs
        later.post { keepPlace(where, acts) }
    }

    private fun keepPlace(where: Rect, acts: Int) {
        if (readerActs != acts) return
        if (waiting != null) {
            later.postDelayed({ keepPlace(where, acts) }, SCROLL_CHECK_MILLIS)
            return
        }
        // The root's limits first, so a place it wouldn't keep costs no node read
        if (!place.canKeep()) {
            Timber.d("A post's page removed the node a screen reader was on: not kept, too soon or the reader hasn't acted since")
            return
        }
        if (isFocusShown()) {
            Timber.d("A post's page removed the node a screen reader was on: the page put their focus on another node itself")
            return
        }
        val start = SystemClock.elapsedRealtimeNanos()
        val near = nearest(where)
        val millis = (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0
        // The root lets this focus of the page's through now, at most one a second, and none again until the reader acts
        val isKept = near != null && place.keep() && inner.performAction(near, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        val outcome = if (isKept) "kept on the nearest node" else "not kept"
        Timber.d("A post's page removed the node a screen reader was on: %s (looked in %.1f ms)", outcome, millis)
    }

    /**
     * The id of the post's node a reader may stop on nearest to [where]: of the nodes read lately ([seen]) and those the page made since
     * (the ids after [newest]: Chromium numbers a new node after every old one), the one closest to it, the smallest of those that
     * overlap it, so a node made in its place comes before the node around it, which comes before the post's frame.
     */
    private fun nearest(where: Rect): Int? {
        // Of no id read yet, none made since; past the last id, none either
        val made = if (newest == Int.MIN_VALUE || newest > Int.MAX_VALUE - NEW_NODES) emptyList() else (newest + 1..newest + NEW_NODES).toList()
        val stops = (seen.keys.toList() + made).mapNotNull { id -> stopAt(id)?.let { bounds -> Triple(id, gap(bounds, where), bounds) } }
        return stops.minWithOrNull(compareBy({ it.second }, { it.third.width().toLong() * it.third.height() }))?.first
    }

    /** Where node [id] shows in the post, when it is one a reader may stop on; it is read again ([saw]), and forgotten when it is gone. */
    private fun stopAt(id: Int): Rect? {
        val info = inner.createAccessibilityNodeInfo(id)
        if (info == null) {
            seen.remove(id)
            return null
        }
        clip(info)
        saw(id, info)
        return inView(Rect().also(info::getBoundsInScreen)).takeIf { isShown(info) && isStop(info) }
    }

    /** Whether [info], cut to the post ([clip]), shows in it. */
    private fun isShown(info: AccessibilityNodeInfo): Boolean {
        val bounds = Rect().also(info::getBoundsInScreen)
        return info.isVisibleToUser && !bounds.isEmpty && Rect.intersects(bounds, frame())
    }

    /**
     * Whether WebView's reader's focus is on a stop of the page that is there and shows: the page moved it there itself. Not its frame or
     * document, where WebView may put it when the page's focus falls to the document as the node goes: the place is kept then.
     */
    private fun isFocusShown(): Boolean {
        val node = inner.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.let(::idOf) ?: return false
        val info = inner.createAccessibilityNodeInfo(node) ?: return false
        clip(info)
        return isShown(info) && !isFrame(info) && isStop(info)
    }

    /**
     * The reader's focus taken off the page's node that holds it, when their finger touches that node at ([x], [y]) in the view's pixels:
     * WebView forgets the node a finger last touched while it holds the focus. Anywhere else (the post's padding) the focus stays.
     */
    private fun clearReaderFocusAt(x: Float, y: Float) {
        val focus = inner.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY) ?: return
        val box = box()
        val bounds = Rect().also(focus::getBoundsInScreen)
        if (!bounds.contains(box.left + x.toInt(), box.top + y.toInt())) return
        val node = idOf(focus) ?: return
        inner.performAction(node, AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null)
    }

    /** Whether [node] is a page's frame or whole document, as WebView names its role: no stop for a swipe ([pass]). */
    private fun isFrame(node: AccessibilityNodeInfo): Boolean = node.extras.getCharSequence(CHROME_ROLE)?.toString() in SpiralFrameRoles

    /** Whether a reader stops on [info]: it has words, or is a control, or WebView says a screen reader may focus it. */
    private fun isStop(info: AccessibilityNodeInfo): Boolean =
        !info.text.isNullOrBlank() || !info.contentDescription.isNullOrBlank() || info.isClickable || info.isScreenReaderFocusable

    private fun refocus(node: Int) {
        inner.performAction(node, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
    }

    private sealed interface Reach {
        /**
         * The reader may land on it; [sight] is the place in the view's pixels the list is to bring into sight first, if any; [isOutsideBox]
         * when it lies outside the view, for WebView to scroll in.
         */
        data class Shows(val sight: Rect? = null, val isOutsideBox: Boolean = false) : Reach

        data object Hidden : Reach

        data object Unknown : Reach
    }

    /**
     * Whether a screen reader may land on [node]. It may when it shows in the post's frame. One in the view's box but outside the rows the
     * app shows (under the room's bar, past the list's end) is the post's too: the list brings it into sight. One outside the box is the
     * page's scrolled content, which WebView scrolls to the view's nearest edge as it focuses it, when it lies within one view's size past
     * the box; where that edge doesn't show, the list brings it into sight too. WebView reports a node's whole place, beyond what shows, as
     * `unclipped` extras; a node that doesn't show and has none is [Reach.Unknown].
     */
    private fun reachOf(node: AccessibilityNodeInfo): Reach {
        val frame = frame()
        val bounds = Rect().also(node::getBoundsInScreen)
        if (!bounds.isEmpty && Rect.intersects(bounds, frame)) return Reach.Shows()
        val whole = node.extras.unclipped() ?: return Reach.Unknown
        // A node of no size has no place for the reader's ring, wherever it is: no stop, as [clip] makes it (plan «Hardening (hardening
        // 12's lane…)», (5))
        if (whole.isEmpty) return Reach.Hidden
        if (Rect.intersects(whole, frame)) return Reach.Shows()
        val box = box()
        val near = Rect(box.left - box.width(), box.top - box.height(), box.right + box.width(), box.bottom + box.height())
        if (!Rect.intersects(whole, near)) return Reach.Hidden
        // Where it will show in the view: where it is, or at the edge WebView scrolls it to
        val place = Rect(whole)
        if (place.left < box.left) place.offsetTo(box.left, place.top)
        if (place.right > box.right) place.offsetTo(maxOf(box.left, box.right - place.width()), place.top)
        if (place.top < box.top) place.offsetTo(place.left, box.top)
        if (place.bottom > box.bottom) place.offsetTo(place.left, maxOf(box.top, box.bottom - place.height()))
        if (!place.intersect(box)) return Reach.Hidden
        return Reach.Shows(sight = place.takeUnless { frame.contains(it) }?.apply { offset(-box.left, -box.top) }, isOutsideBox = !Rect.intersects(whole, box))
    }

    /**
     * The id WebView knows [node] by, for the next step of a swipe: a node is equal to the key of the same id ([nodeKey]), and the key's
     * hash grows by 31 with the id (`AccessibilityNodeInfo.hashCode`), so the id is read back from the hash and checked by equality. None
     * when the check fails.
     */
    private fun idOf(node: AccessibilityNodeInfo): Int? {
        val id = (node.hashCode() - nodeKey(0).hashCode()) * INVERSE_OF_31
        return id.takeIf { nodeKey(it) == node }
    }

    /** The field node [virtualViewId] is, in the view's pixels, cut to the post; none for a node that takes no text or shows outside. */
    private fun fieldAt(virtualViewId: Int): Rect? {
        val info = inner.createAccessibilityNodeInfo(virtualViewId)?.takeIf { it.isEditable } ?: return null
        val bounds = Rect().also(info::getBoundsInScreen)
        if (!bounds.intersect(frame())) return null
        // The frame is the part shown, which may start below the view's top: the view's own pixels are counted from its box
        val box = box()
        return bounds.apply { offset(-box.left, -box.top) }
    }

    /**
     * [info] cut to the post, and its live region within the budget. [node] is its id when read by id, as a screen reader reads the node an
     * event names; a node found otherwise (by text, as the focus) has no id here to keep its words by and is never spoken by itself.
     */
    private fun keep(info: AccessibilityNodeInfo, node: Int?) {
        if (node != null && node in unscrollable && Rect.intersects(Rect().also(info::getBoundsInScreen), box())) unscrollable -= node
        clip(info)
        // Read where the reader explores it, but never spoken by itself past the budget
        if (info.liveRegion == View.ACCESSIBILITY_LIVE_REGION_NONE) return
        if (node == null || !liveRegions.speaks(node, info.text ?: info.contentDescription)) info.liveRegion = View.ACCESSIBILITY_LIVE_REGION_NONE
    }

    private fun clip(info: AccessibilityNodeInfo) {
        val frame = frame()
        val bounds = Rect().also(info::getBoundsInScreen)
        // A node of no size is no stop: WebView presses one far outside its page flat onto the page's edge, where the frame holds it
        if (bounds.isEmpty) {
            bounds.set(frame.left, frame.top, frame.left, frame.top)
            info.isVisibleToUser = false
        } else if (frame.contains(bounds)) {
            return
        }
        val isInside = bounds.intersect(frame)
        if (!isInside) {
            bounds.set(frame.left, frame.top, frame.left, frame.top)
            info.isVisibleToUser = false
        }
        info.setBoundsInScreen(bounds)
        // The same cut in the window's terms
        val inWindow = Rect().also(info::getBoundsInWindow)
        val windowFrame = frameInWindow()
        if (!inWindow.intersect(windowFrame)) inWindow.set(windowFrame.left, windowFrame.top, windowFrame.left, windowFrame.top)
        info.setBoundsInWindow(inWindow)
    }
}

/** The squared distance between [a] and [b]: none when they overlap. */
private fun gap(a: Rect, b: Rect): Long {
    val dx = maxOf(0, maxOf(a.left, b.left) - minOf(a.right, b.right)).toLong()
    val dy = maxOf(0, maxOf(a.top, b.top) - minOf(a.bottom, b.bottom)).toLong()
    return dx * dx + dy * dy
}

/** WebView's whole place of a node, beyond what shows: its `unclipped` extras, when it gave them. */
private fun Bundle.unclipped(): Rect? {
    val keys = listOf("Left", "Top", "Right", "Bottom").map { "AccessibilityNodeInfo.unclipped$it" }
    if (keys.any { !containsKey(it) }) return null
    val (left, top, right, bottom) = keys.map { getInt(it) }
    return Rect(left, top, right, bottom)
}

/** Every pixel row of a post: all of it shows. */
internal val ALL_ROWS = Int.MIN_VALUE until Int.MAX_VALUE

/**
 * Which of a slot's pixel rows the app shows, as the main process last said ([rows]), kept for the slot's page and for the next page
 * attached in its place ([view]), which starts with them rather than with all of the post.
 */
@RequiresApi(SpiralPostPlay.MIN_SDK)
internal class SpiralPostShownRows {
    var rows: IntRange = ALL_ROWS
        set(value) {
            field = value
            view?.shownRows = value
        }

    var view: SpiralPostWebView? = null
        set(value) {
            field = value
            value?.shownRows = rows
        }
}

/** The part of a post of [width] × [height] at ([left], [top]) whose pixel [rows] show; none of it when none of them do. */
internal fun shownFrame(left: Int, top: Int, width: Int, height: Int, rows: IntRange): Rect {
    val first = rows.first.coerceIn(0, height)
    val end = (rows.last + 1L).coerceIn(first.toLong(), height.toLong()).toInt()
    return Rect(left, top + first, left + width, top + end)
}

/**
 * At most this many hidden nodes in a row are passed by one swipe, about 50 ms (measured on the emulator at rest: 301 in 22–38 ms); past
 * it the swipe is refused rather than hold the reader longer, or land on a hidden node.
 */
internal const val MAX_SKIPPED = 400

/** Where WebView names a node's role in its extras. */
private const val CHROME_ROLE = "AccessibilityNodeInfo.chromeRole"

/**
 * The roles WebView gives a page's frame and its whole document (measured, API 37: a swipe back from a post's first node lands on its
 * `iframe`, silent): a swipe passes them.
 */
internal val SpiralFrameRoles = setOf("iframe", "iframePresentational", "rootWebArea", "webView")

/** How many of a post's nodes read lately are kept with where they showed, for a place kept near one the page removed. */
internal const val SEEN_NODES = 512

/** How many ids after the highest read are looked at for the nodes the page made since, for a place kept near one it removed. */
internal const val NEW_NODES = 128

/** How long a swipe's landing outside the view waits for WebView to scroll it in, its focus event held (the emulator: within a frame or two). */
internal const val SCROLL_CHECK_MILLIS = 250L

/** 31's inverse modulo 2³²: `AccessibilityNodeInfo.hashCode` multiplies the id by 31. */
private const val INVERSE_OF_31 = -1_108_378_657

/** A screen reader's swipe through a page, element by element: what [SpiralPostNodeProvider.move] keeps to what the reader can see. */
internal val SpiralPageSwipes = setOf(AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT, AccessibilityNodeInfo.ACTION_PREVIOUS_HTML_ELEMENT)

/**
 * Where a screen reader's place is kept when the page removes the node their focus is on (the slot's root): whether the page's next focus
 * move may reach the reader now ([keep]), however long ago they reached the post.
 */
internal interface SpiralReaderPlaceKeep {
    /** Whether a place would be kept now, asked before the post's nodes are read for it; [keep] still decides. */
    fun canKeep(): Boolean

    fun keep(): Boolean

    object None : SpiralReaderPlaceKeep {
        override fun canKeep() = false

        override fun keep() = false
    }
}

/** A page a screen reader explores in a slot ([SpiralPostTouchRoot]): [SpiralPostWebView]. */
internal interface SpiralExploredPage {
    /** The reader's exploring finger at ([x], [y]) in the page's own pixels; [isEnter] as it comes to the page. */
    fun explored(x: Float, y: Float, isEnter: Boolean)

    /** The page scrolled while a swipe through it was held ([SpiralReaderMoveHold]). */
    fun scrolledWhileHeld()
}

/** Where the page's focus events wait while a screen reader's swipe goes past nodes the reader can't see (the slot's root). */
internal interface SpiralReaderMoveHold {
    fun begin()

    /** The swipe ended: on a node the reader can see ([landed]), whose focus event is said now, or nowhere. */
    fun end(landed: Boolean)

    object None : SpiralReaderMoveHold {
        override fun begin() = Unit

        override fun end(landed: Boolean) = Unit
    }
}

/**
 * A page's live regions, which a screen reader speaks by itself as their words change (a post is hostile input, and its words reach the
 * reader as if they were the app's): new words at most every [SpiralPostTouchRoot.Limits.ANNOUNCE_EVERY_MILLIS], none longer than
 * [SpiralPostTouchRoot.Limits.MAX_ANNOUNCEMENT], as the page's announcements. Decided as the reader's service reads the node a change
 * names: an event's node can't be read before it is sent. A region read again with its words unchanged stays as it was; any change, back
 * to words it said before too, is new words; a region with no words of its own (its children's change) counts each time it is read.
 */
@RequiresApi(SpiralPostPlay.MIN_SDK)
internal class SpiralLiveRegionBudget(private val nowMillis: () -> Long) {
    // Each region's words at its last read, and whether they were let speak, for the regions read lately
    private val lastRead = object : LinkedHashMap<Int, Pair<String, Boolean>>(KEPT_REGIONS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Pair<String, Boolean>>?) = size > KEPT_REGIONS
    }
    private var spokeAt = Long.MIN_VALUE

    /** Whether region [node], read with [words], may speak them by itself. */
    fun speaks(node: Int, words: CharSequence?): Boolean {
        val said = words?.toString().orEmpty()
        // Read again unchanged, a region is as it was: a reader's service reads a node again without its words changing
        lastRead[node]?.takeIf { said.isNotEmpty() && it.first == said }?.let { return it.second }
        val now = nowMillis()
        val isEarly = spokeAt != Long.MIN_VALUE && now - spokeAt in 0 until SpiralPostTouchRoot.Limits.ANNOUNCE_EVERY_MILLIS
        val speaks = said.length <= SpiralPostTouchRoot.Limits.MAX_ANNOUNCEMENT && !isEarly
        if (speaks) spokeAt = now
        if (said.isNotEmpty()) lastRead[node] = said to speaks
        return speaks
    }

    private companion object {
        const val KEPT_REGIONS = 16
    }
}

/**
 * The actions of a screen reader's that stand for a touch: what TalkBack's double-tap (and double-tap and hold) do to a page's node, text
 * the reader typed or dictated into a field, a scroll or a slider's step (a swipe on a control). Not an input focus, which a screen reader
 * may move as it only reads.
 */
internal val SpiralReaderActivations = setOf(
    AccessibilityNodeInfo.ACTION_CLICK,
    AccessibilityNodeInfo.ACTION_LONG_CLICK,
    AccessibilityNodeInfo.ACTION_SET_TEXT,
    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
    android.R.id.accessibilityActionSetProgress,
)

/**
 * A screen reader's scrolls: the person's under Switch Access or Voice Access, which move no reader's focus; under TalkBack only on the
 * node its focus is on (a swipe up or down on a slider), never the page scrolled on as it reads ([SpiralPostTouchAdmission.readerAction]).
 */
internal val SpiralReaderScrolls = setOf(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)

/** The activations that, landing on a field, open its keyboard as a tap into it does. */
internal val SpiralFieldActivations = setOf(AccessibilityNodeInfo.ACTION_CLICK, AccessibilityNodeInfo.ACTION_SET_TEXT)

/**
 * The actions a screen reader moves its own focus through a page with: a swipe to the next or previous element, by element or by
 * character, word or line. WebView moves the reader's focus itself on them, and says so as the page's focus move (measured: a swipe on
 * from a page's node is `ACTION_NEXT_HTML_ELEMENT`, whose focus event TalkBack follows).
 */
internal val SpiralReaderMoves = setOf(
    AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,
    AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT,
    AccessibilityNodeInfo.ACTION_PREVIOUS_HTML_ELEMENT,
    AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY,
    AccessibilityNodeInfo.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY,
)

/**
 * Whether a screen reader's [action] means the reader reached the post themselves, so its page may move their focus a moment: their
 * focus put on one of its nodes or moved through it ([SpiralReaderMoves]), or an activation. Never their focus taken off it, nor
 * anything else.
 */
internal fun isReaderReach(action: Int): Boolean = action in SpiralReaderMoves || action in SpiralReaderActivations
