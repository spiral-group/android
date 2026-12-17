/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import android.graphics.Rect
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Assert.assertThrows
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * What a screen reader reaches of a post's page (TalkBack inside a live post): every node inside the post's frame, and every action told to
 * the slot before the page performs it.
 */
class SpiralPostNodeProviderTest : RobolectricTest() {
    private val nodeBounds = mutableMapOf<Int, Rect>()
    private val editable = mutableSetOf<Int>()
    private val live = mutableMapOf<Int, String?>()
    private val performed = mutableListOf<Int>()
    private val refused = mutableSetOf<Int>()
    private var refusedMoves = 0

    // The places the list was asked to bring into sight, in the view's pixels
    private val sights = mutableListOf<Rect>()

    // The page's elements in its order, for a swipe through it; where WebView put the reader's focus; the whole place of a node WebView
    // cut to its page
    private val order = mutableListOf<Int>()
    private var focused: Int? = null
    private val unclipped = mutableMapOf<Int, Rect>()

    // The words a node says, and the nodes the reader's focus was put on by id
    private val words = mutableMapOf<Int, String>()
    private val focusedById = mutableListOf<Int>()
    private val clickable = mutableSetOf<Int>()

    // Nodes WebView says aren't seen (`isVisibleToUser`), and how many nodes were read of it
    private val unseen = mutableSetOf<Int>()
    private var reads = 0

    // The role WebView names a node by (`AccessibilityNodeInfo.chromeRole`)
    private val roles = mutableMapOf<Int, String>()
    private val host = View(RuntimeEnvironment.getApplication())

    // WebView's provider, faked: nodes with the bounds a page gave them
    private val inner = object : AccessibilityNodeProvider() {
        override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? {
            reads++
            val bounds = nodeBounds[virtualViewId] ?: return null
            return AccessibilityNodeInfo(host, virtualViewId).also {
                it.setBoundsInScreen(bounds)
                unclipped[virtualViewId]?.let { whole ->
                    it.extras.putInt("AccessibilityNodeInfo.unclippedLeft", whole.left)
                    it.extras.putInt("AccessibilityNodeInfo.unclippedTop", whole.top)
                    it.extras.putInt("AccessibilityNodeInfo.unclippedRight", whole.right)
                    it.extras.putInt("AccessibilityNodeInfo.unclippedBottom", whole.bottom)
                }
                it.isVisibleToUser = virtualViewId !in unseen
                it.isEditable = virtualViewId in editable
                words[virtualViewId]?.let { said -> it.contentDescription = said }
                it.isClickable = virtualViewId in clickable
                roles[virtualViewId]?.let { role -> it.extras.putCharSequence("AccessibilityNodeInfo.chromeRole", role) }
                if (virtualViewId in live) {
                    it.liveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                    it.text = live[virtualViewId]
                }
            }
        }

        override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
            performed += action
            check(!isThrowing) { "WebView threw" }
            if (action == AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS) focusedById += virtualViewId
            if (action in refused) return false
            // As WebView: a swipe puts the reader's focus on the next or previous element from the node named, whatever its place
            val step = when (action) {
                AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT -> 1
                AccessibilityNodeInfo.ACTION_PREVIOUS_HTML_ELEMENT -> -1
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> 0
                else -> return true
            }
            if (order.isEmpty()) return true
            val next = order.getOrNull(order.indexOf(virtualViewId) + step) ?: return false
            focused = next
            return true
        }

        override fun findFocus(focus: Int): AccessibilityNodeInfo? = when {
            isFocusUnknown -> null
            // As WebView may: a node gone still named where the focus was
            isFocusStale -> focused?.let { createAccessibilityNodeInfo(it) ?: AccessibilityNodeInfo(host, it) }
            else -> focused?.let(::createAccessibilityNodeInfo)
        }
    }

    private val moves = mutableListOf<String>()

    private val told = mutableListOf<Int>()
    private val fields = mutableListOf<Rect?>()

    // Each action told, with whether it was on the node the reader's focus is on
    private val toldOnFocus = mutableListOf<Boolean>()
    private var frame = Rect(0, 500, 1_000, 1_100)

    // The view's whole box on the screen, of which the frame is the part shown; all of it unless a test hides some
    private var box: Rect? = null

    // A WebView that stops saying where its focus is, or names its nodes otherwise than by their keys
    private var isFocusUnknown = false
    private var isFocusStale = false
    private var isThrowing = false
    private var keyView = host
    private var now = 10_000L
    private val provider = SpiralPostNodeProvider(
        inner = inner,
        frame = { Rect(frame) },
        box = { Rect(box ?: frame) },
        frameInWindow = { Rect(frame) },
        onAction = { action, field, isOnReaderFocus ->
            told += action
            fields += field
            toldOnFocus += isOnReaderFocus
        },
        onMoveRefused = { refusedMoves++ },
        onSight = { sights += it },
        nodeKey = { AccessibilityNodeInfo(keyView, it) },
        moves = object : SpiralReaderMoveHold {
            override fun begin() {
                moves += "begin"
            }

            override fun end(landed: Boolean) {
                moves += if (landed) "landed on $focused" else "nowhere"
            }
        },
        place = object : SpiralReaderPlaceKeep {
            override fun canKeep() = mayKeep

            override fun keep(): Boolean {
                keeps++
                return mayKeep
            }
        },
        liveRegions = SpiralLiveRegionBudget { now },
    )

    // How often the root was asked to keep the reader's place, and whether it lets it
    private var keeps = 0
    private var mayKeep = true

    private fun boundsOf(id: Int) = Rect().also(provider.createAccessibilityNodeInfo(id)!!::getBoundsInScreen)

    @Test
    fun `a node inside the post is as the page made it`() {
        nodeBounds[1] = Rect(100, 600, 300, 700)
        assertThat(boundsOf(1)).isEqualTo(Rect(100, 600, 300, 700))
        assertThat(provider.createAccessibilityNodeInfo(1)!!.isVisibleToUser).isTrue()
    }

    @Test
    fun `a node partly outside the post is cut to it, so its focus ring stays inside`() {
        // A label the page put under the composer
        nodeBounds[2] = Rect(100, 1_000, 300, 1_400)
        assertThat(boundsOf(2)).isEqualTo(Rect(100, 1_000, 300, 1_100))
    }

    @Test
    fun `a node wholly outside the post is no stop`() {
        // An absolute button far above, over another message
        nodeBounds[3] = Rect(100, 0, 300, 100)
        val info = provider.createAccessibilityNodeInfo(3)!!
        assertThat(info.isVisibleToUser).isFalse()
        assertThat(Rect().also(info::getBoundsInScreen).isEmpty).isTrue()
    }

    @Test
    fun `every action is told to the slot before the page performs it`() {
        nodeBounds[1] = Rect(100, 600, 300, 700)
        assertThat(provider.performAction(1, AccessibilityNodeInfo.ACTION_CLICK, null)).isTrue()
        provider.performAction(1, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        assertThat(told).containsExactly(AccessibilityNodeInfo.ACTION_CLICK, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS).inOrder()
        assertThat(performed).containsExactly(AccessibilityNodeInfo.ACTION_CLICK, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS).inOrder()
        // Only the ones that stand for a touch count as the reader's touch
        assertThat(AccessibilityNodeInfo.ACTION_CLICK in SpiralReaderActivations).isTrue()
        assertThat(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS in SpiralReaderActivations).isFalse()
        // A swipe on a list or a slider is a touch too; the input focus, which a reader moves as they only read, is not
        assertThat(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD in SpiralReaderActivations).isTrue()
        assertThat(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD in SpiralReaderActivations).isTrue()
        assertThat(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id in SpiralReaderActivations).isTrue()
        assertThat(AccessibilityNodeInfo.ACTION_FOCUS in SpiralReaderActivations).isFalse()
    }

    @Test
    fun `a move the page refuses takes back the reach it was told, an activation never does`() {
        nodeBounds[1] = Rect(100, 600, 300, 700)
        // WebView's focus, where a swipe that went somewhere lands
        focused = 1
        // The swipe on from a page's last node: WebView finds no next one
        refused += AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT
        assertThat(provider.performAction(1, AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT, null)).isFalse()
        assertThat(told).containsExactly(AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT)
        assertThat(refusedMoves).isEqualTo(1)
        refused.clear()
        assertThat(provider.performAction(1, AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT, null)).isTrue()
        assertThat(refusedMoves).isEqualTo(1)
        refused += AccessibilityNodeInfo.ACTION_CLICK
        provider.performAction(1, AccessibilityNodeInfo.ACTION_CLICK, null)
        assertThat(refusedMoves).isEqualTo(1)
    }

    private fun swipe(from: Int, action: Int = AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT) = provider.performAction(from, action, null)

    @Test
    fun `a swipe goes on past the page's nodes far outside the post to the next one inside, both ways`() {
        // A hostile page's buttons far above and far below, between two inside (plan «a hostile post under TalkBack», (1))
        nodeBounds[1] = Rect(100, 600, 300, 700)
        listOf(2, 3, 4).forEach { nodeBounds[it] = Rect(100, 1_100, 300, 1_100) }
        unclipped[2] = Rect(100, 5_000, 300, 5_060)
        unclipped[3] = Rect(100, 5_100, 300, 5_160)
        unclipped[4] = Rect(100, -2_000, 300, -1_940)
        nodeBounds[5] = Rect(100, 800, 300, 900)
        order += listOf(1, 2, 3, 4, 5)
        assertThat(swipe(1)).isTrue()
        assertThat(focused).isEqualTo(5)
        assertThat(swipe(5, AccessibilityNodeInfo.ACTION_PREVIOUS_HTML_ELEMENT)).isTrue()
        assertThat(focused).isEqualTo(1)
        // Only where each swipe landed is said
        assertThat(moves).containsExactly("begin", "landed on 5", "begin", "landed on 1").inOrder()
        assertThat(refusedMoves).isEqualTo(0)
    }

    @Test
    fun `a swipe with nothing more the reader can see is refused, the page's focus back where it was`() {
        nodeBounds[1] = Rect(100, 600, 300, 700)
        nodeBounds[2] = Rect(100, 1_100, 300, 1_100)
        unclipped[2] = Rect(100, 5_000, 300, 5_060)
        order += listOf(1, 2)
        focused = 1
        assertThat(swipe(1)).isFalse()
        assertThat(focused).isEqualTo(1)
        assertThat(moves).containsExactly("begin", "nowhere").inOrder()
        // The reader leaves the post: the reach the swipe opened is taken back
        assertThat(refusedMoves).isEqualTo(1)
    }

    @Test
    fun `a swipe past more hidden nodes than a swipe may pass is refused, never landing on one of them`() {
        // A hostile page's empty nodes ahead of a far-off button
        nodeBounds[1] = Rect(100, 600, 300, 700)
        val hidden = (2..MAX_SKIPPED + 2).toList()
        hidden.forEach {
            nodeBounds[it] = Rect(100, 1_100, 300, 1_100)
            unclipped[it] = Rect(100, 9_000 + it, 300, 9_010 + it)
        }
        nodeBounds[MAX_SKIPPED + 3] = Rect(100, 800, 300, 900)
        order += listOf(1) + hidden + (MAX_SKIPPED + 3)
        assertThat(swipe(1)).isFalse()
        assertThat(focused).isEqualTo(1)
        assertThat(moves).containsExactly("begin", "nowhere").inOrder()
        assertThat(refusedMoves).isEqualTo(1)
    }

    @Test
    fun `a swipe lands on the part of the post the list hides and has the list bring it into sight, both ways`() {
        // The post's top half under the room's bar
        box = Rect(0, 500, 1_000, 1_100)
        frame = Rect(0, 800, 1_000, 1_100)
        nodeBounds[1] = Rect(100, 900, 300, 1_000)
        nodeBounds[3] = Rect(100, 820, 300, 880)
        // Under the bar: in the view's box, not shown
        nodeBounds[2] = Rect(100, 800, 300, 800)
        unclipped[2] = Rect(100, 600, 300, 700)
        order += listOf(2, 3, 1)
        assertThat(swipe(1, AccessibilityNodeInfo.ACTION_PREVIOUS_HTML_ELEMENT)).isTrue()
        assertThat(focused).isEqualTo(3)
        assertThat(sights).isEmpty()
        assertThat(swipe(3, AccessibilityNodeInfo.ACTION_PREVIOUS_HTML_ELEMENT)).isTrue()
        assertThat(focused).isEqualTo(2)
        assertThat(sights).containsExactly(Rect(100, 100, 300, 200))
        // Its bottom past the list's end: the next row there is brought up
        sights.clear()
        frame = Rect(0, 500, 1_000, 800)
        nodeBounds[4] = Rect(100, 600, 300, 700)
        nodeBounds[5] = Rect(100, 800, 300, 800)
        unclipped[5] = Rect(100, 900, 300, 950)
        order.clear()
        order += listOf(4, 5)
        assertThat(swipe(4)).isTrue()
        assertThat(focused).isEqualTo(5)
        assertThat(sights).containsExactly(Rect(100, 400, 300, 450))
        assertThat(refusedMoves).isEqualTo(0)
    }

    @Test
    fun `a swipe lands on the page's scrolled content past the view, brought into sight where the list hides the view's edge`() {
        // A thin strip of a post taller than the list shown at its bottom: WebView scrolls the page's next row to the view's bottom,
        // under the composer, so the list brings it up
        box = Rect(0, 500, 1_000, 1_700)
        frame = Rect(0, 1_650, 1_000, 1_700)
        nodeBounds[4] = Rect(100, 1_660, 300, 1_690)
        nodeBounds[5] = Rect(100, 1_700, 300, 1_700)
        unclipped[5] = Rect(100, 2_200, 300, 2_260)
        order += listOf(4, 5)
        assertThat(swipe(4)).isTrue()
        assertThat(focused).isEqualTo(5)
        // Asked only once WebView scrolled it in
        assertThat(sights).isEmpty()
        unclipped[5] = Rect(100, 1_640, 300, 1_700)
        settle()
        assertThat(sights).containsExactly(Rect(100, 1_140, 300, 1_200))
        // All of the post shown: scrolled in, the row shows, and nothing moves
        sights.clear()
        box = Rect(0, 500, 1_000, 1_100)
        frame = Rect(box)
        nodeBounds[6] = Rect(100, 1_100, 300, 1_100)
        unclipped[6] = Rect(100, 1_150, 300, 1_200)
        order.clear()
        order += listOf(5, 6)
        focused = 5
        assertThat(swipe(5)).isTrue()
        assertThat(focused).isEqualTo(6)
        unclipped[6] = Rect(100, 1_050, 300, 1_100)
        settle()
        assertThat(sights).isEmpty()
        assertThat(moves.last()).isEqualTo("landed on 6")
    }

    @Test
    fun `a swipe is refused wherever WebView doesn't say where it went or what the node is`() {
        nodeBounds[1] = Rect(100, 600, 300, 700)
        // A hidden node with no whole place given
        nodeBounds[2] = Rect(100, 1_100, 300, 1_100)
        nodeBounds[3] = Rect(100, 800, 300, 900)
        order += listOf(1, 2, 3)
        focused = 1
        assertThat(swipe(1)).isFalse()
        assertThat(focused).isEqualTo(1)
        // No focus said
        unclipped[2] = Rect(100, 5_000, 300, 5_060)
        isFocusUnknown = true
        assertThat(swipe(1)).isFalse()
        isFocusUnknown = false
        assertThat(focused).isEqualTo(1)
        // A node not named by its key
        keyView = View(RuntimeEnvironment.getApplication())
        assertThat(swipe(1)).isFalse()
        assertThat(focused).isEqualTo(1)
        assertThat(refusedMoves).isEqualTo(3)
        // Told as WebView describes it, the same swipe lands
        keyView = host
        assertThat(swipe(1)).isTrue()
        assertThat(focused).isEqualTo(3)
    }

    @Test
    fun `a field double-tapped in a post whose top the list hides is told in the view's own pixels`() {
        box = Rect(0, 500, 1_000, 1_100)
        frame = Rect(0, 800, 1_000, 1_100)
        nodeBounds[1] = Rect(100, 900, 300, 1_000)
        editable += 1
        provider.performAction(1, AccessibilityNodeInfo.ACTION_CLICK, null)
        assertThat(fields).containsExactly(Rect(100, 400, 300, 500))
    }

    @Test
    fun `a swipe lands on the page's scrolled content just past the post's edge, which WebView scrolls into it`() {
        nodeBounds[1] = Rect(100, 600, 300, 1_050)
        // The list's next row, below the post's bottom by less than the post's height
        nodeBounds[2] = Rect(100, 1_100, 300, 1_100)
        unclipped[2] = Rect(100, 1_100, 300, 1_180)
        order += listOf(1, 2)
        assertThat(swipe(1)).isTrue()
        assertThat(focused).isEqualTo(2)
        // Heard once WebView scrolled it in
        assertThat(moves).containsExactly("begin").inOrder()
        unclipped[2] = Rect(100, 1_020, 300, 1_100)
        settle()
        assertThat(moves).containsExactly("begin", "landed on 2").inOrder()
    }

    @Test
    fun `a swipe goes on past a node just outside the post that WebView can't scroll in, as a fixed one, never heard on it`() {
        // A `position: fixed` button just below the post, between two inside (plan «Hardening (hardening 12's lane…)», (5))
        nodeBounds[1] = Rect(100, 600, 300, 700)
        nodeBounds[2] = Rect(100, 1_100, 300, 1_100)
        unclipped[2] = Rect(100, 1_180, 300, 1_220)
        nodeBounds[3] = Rect(100, 800, 300, 900)
        order += listOf(1, 2, 3)
        assertThat(swipe(1)).isTrue()
        settle()
        assertThat(focused).isEqualTo(3)
        assertThat(moves).containsExactly("begin", "landed on 3").inOrder()
        assertThat(refusedMoves).isEqualTo(0)
        // Remembered: the next swipe passes it at once, never waiting
        moves.clear()
        focused = 1
        assertThat(swipe(1)).isTrue()
        assertThat(focused).isEqualTo(3)
        assertThat(moves).containsExactly("begin", "landed on 3").inOrder()
    }

    @Test
    fun `a swipe from a post's last node past a fixed one just outside it comes to nothing, and the next leaves the post at once`() {
        // The page's last element an off-canvas sheet just under the post (the review of hardening 13, 1)
        nodeBounds[1] = Rect(100, 600, 300, 700)
        nodeBounds[2] = Rect(100, 1_100, 300, 1_100)
        unclipped[2] = Rect(100, 1_180, 300, 1_220)
        order += listOf(1, 2)
        // The first waits for a scroll that never comes: nothing heard, the reader's focus back where it was, the reach taken back
        assertThat(swipe(1)).isTrue()
        settle()
        assertThat(focused).isEqualTo(1)
        assertThat(moves).containsExactly("begin", "nowhere").inOrder()
        assertThat(refusedMoves).isEqualTo(1)
        // The next is refused there and then, as at any page's end, and the screen reader goes on out of the post
        moves.clear()
        assertThat(swipe(1)).isFalse()
        assertThat(focused).isEqualTo(1)
        assertThat(moves).containsExactly("begin", "nowhere").inOrder()
        assertThat(refusedMoves).isEqualTo(2)
        settle()
        assertThat(moves).hasSize(2)
    }

    @Test
    fun `a swipe goes on past every node outside the post after one WebView couldn't scroll in, never landing on one`() {
        // Two fixed buttons just below the post, then one inside (the review of hardening 13, 2)
        nodeBounds[1] = Rect(100, 600, 300, 700)
        listOf(2, 3).forEach { nodeBounds[it] = Rect(100, 1_100, 300, 1_100) }
        unclipped[2] = Rect(100, 1_180, 300, 1_220)
        unclipped[3] = Rect(100, 1_240, 300, 1_280)
        nodeBounds[4] = Rect(100, 800, 300, 900)
        order += listOf(1, 2, 3, 4)
        assertThat(swipe(1)).isTrue()
        settle()
        assertThat(focused).isEqualTo(4)
        assertThat(moves).containsExactly("begin", "landed on 4").inOrder()
        // With nothing after them the swipe comes to nothing
        moves.clear()
        nodeBounds[5] = Rect(100, 1_100, 300, 1_100)
        unclipped[5] = Rect(100, 1_300, 300, 1_340)
        order.clear()
        order += listOf(4, 5, 3)
        focused = 4
        assertThat(swipe(4)).isTrue()
        settle()
        assertThat(focused).isEqualTo(4)
        assertThat(moves).containsExactly("begin", "nowhere").inOrder()
        assertThat(refusedMoves).isEqualTo(1)
    }

    @Test
    fun `a swipe lands as soon as the page says it scrolled to where it landed`() {
        nodeBounds[1] = Rect(100, 600, 300, 700)
        nodeBounds[2] = Rect(100, 1_100, 300, 1_100)
        unclipped[2] = Rect(100, 1_100, 300, 1_180)
        order += listOf(1, 2)
        assertThat(swipe(1)).isTrue()
        // A scroll that hasn't reached it yet: the swipe waits on
        provider.pageScrolled()
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(moves).containsExactly("begin")
        unclipped[2] = Rect(100, 1_020, 300, 1_100)
        provider.pageScrolled()
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(moves).containsExactly("begin", "landed on 2").inOrder()
        settle()
        assertThat(moves).hasSize(2)
    }

    @Test
    fun `the reader's finger or other action while a swipe waits for its scroll leaves that one unheard, and done`() {
        nodeBounds[1] = Rect(100, 600, 300, 700)
        nodeBounds[2] = Rect(100, 1_100, 300, 1_100)
        unclipped[2] = Rect(100, 1_180, 300, 1_220)
        order += listOf(1, 2)
        assertThat(swipe(1)).isTrue()
        provider.performAction(1, AccessibilityNodeInfo.ACTION_CLICK, null)
        assertThat(moves).containsExactly("begin", "nowhere").inOrder()
        // The finger, or the page leaving its slot
        moves.clear()
        focused = 1
        assertThat(swipe(1)).isTrue()
        provider.readerElsewhere()
        assertThat(moves).containsExactly("begin", "nowhere").inOrder()
        // Nothing more of either: no swipe goes on later past it
        settle()
        assertThat(moves).hasSize(2)
        assertThat(refusedMoves).isEqualTo(0)
    }

    @Test
    fun `a swipe WebView throws in ends its hold`() {
        nodeBounds[1] = Rect(100, 600, 300, 700)
        order += listOf(1)
        isThrowing = true
        assertThrows(IllegalStateException::class.java) { swipe(1) }
        assertThat(moves).containsExactly("begin", "nowhere").inOrder()
    }

    @Test
    fun `the reader's focus is cleared only as their finger comes to the node that holds it, never on the post's padding`() {
        // «Vote» holds the focus (the review of hardening 13, 3)
        nodeBounds[1] = Rect(100, 600, 300, 700)
        focused = 1
        provider.explored(50f, 50f, isEnter = true)
        // The finger moving on over it: told as WebView tells it
        provider.explored(150f, 150f, isEnter = false)
        assertThat(performed).doesNotContain(AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS)
        provider.explored(150f, 150f, isEnter = true)
        assertThat(performed).containsExactly(AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS)
    }

    @Test
    fun `the reader's finger on the post while a swipe waits for its scroll leaves that one unheard`() {
        nodeBounds[1] = Rect(100, 600, 300, 700)
        nodeBounds[2] = Rect(100, 1_100, 300, 1_100)
        unclipped[2] = Rect(100, 1_180, 300, 1_220)
        order += listOf(1, 2)
        assertThat(swipe(1)).isTrue()
        provider.explored(150f, 150f, isEnter = false)
        assertThat(moves).containsExactly("begin", "nowhere").inOrder()
        settle()
        assertThat(moves).hasSize(2)
    }

    @Test
    fun `a node WebView once couldn't scroll in is waited for again once seen inside the post, as a slow scroll's`() {
        // An honest row whose scroll once took longer than the wait
        nodeBounds[1] = Rect(100, 600, 300, 700)
        nodeBounds[2] = Rect(100, 1_100, 300, 1_100)
        unclipped[2] = Rect(100, 1_180, 300, 1_220)
        nodeBounds[3] = Rect(100, 800, 300, 900)
        order += listOf(1, 2, 3)
        assertThat(swipe(1)).isTrue()
        settle()
        assertThat(focused).isEqualTo(3)
        // Seen inside the post, as the reader reads it there
        nodeBounds[2] = Rect(100, 1_020, 300, 1_060)
        unclipped[2] = Rect(100, 1_020, 300, 1_060)
        provider.createAccessibilityNodeInfo(2)
        // Outside again: the next swipe waits for its scroll, as for any row, and lands on it
        nodeBounds[2] = Rect(100, 1_100, 300, 1_100)
        unclipped[2] = Rect(100, 1_180, 300, 1_220)
        moves.clear()
        focused = 1
        assertThat(swipe(1)).isTrue()
        assertThat(focused).isEqualTo(2)
        unclipped[2] = Rect(100, 1_020, 300, 1_060)
        settle()
        assertThat(moves).containsExactly("begin", "landed on 2").inOrder()
        // So is one a swipe lands on inside the post
        unclipped[2] = Rect(100, 1_180, 300, 1_220)
        moves.clear()
        focused = 1
        assertThat(swipe(1)).isTrue()
        settle()
        assertThat(focused).isEqualTo(3)
        nodeBounds[2] = Rect(100, 1_020, 300, 1_060)
        unclipped[2] = Rect(100, 1_020, 300, 1_060)
        focused = 1
        assertThat(swipe(1)).isTrue()
        assertThat(focused).isEqualTo(2)
        nodeBounds[2] = Rect(100, 1_100, 300, 1_100)
        unclipped[2] = Rect(100, 1_180, 300, 1_220)
        moves.clear()
        focused = 1
        assertThat(swipe(1)).isTrue()
        assertThat(moves).containsExactly("begin")
        settle()
    }

    @Test
    fun `a swipe while the last one waits for its scroll leaves that one unheard`() {
        nodeBounds[1] = Rect(100, 600, 300, 700)
        nodeBounds[2] = Rect(100, 1_100, 300, 1_100)
        unclipped[2] = Rect(100, 1_180, 300, 1_220)
        order += listOf(1, 2)
        assertThat(swipe(1)).isTrue()
        assertThat(swipe(1, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)).isTrue()
        swipe(1)
        unclipped[2] = Rect(100, 1_020, 300, 1_100)
        settle()
        assertThat(moves).containsExactly("begin", "nowhere", "begin", "landed on 2").inOrder()
    }

    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SCROLL_CHECK_MILLIS + 50))

    @Test
    fun `a swipe back from the page's first node leaves the post, never landing on the frame the page runs in`() {
        // The shell's document, the post's frame in it, then the post's own nodes (plan «Hardening (hardening 12's lane…)», (8))
        nodeBounds[20] = Rect(0, 500, 1_000, 1_100)
        roles[20] = "rootWebArea"
        nodeBounds[21] = Rect(0, 500, 1_000, 1_100)
        roles[21] = "iframe"
        nodeBounds[1] = Rect(100, 600, 300, 700)
        nodeBounds[2] = Rect(100, 800, 300, 900)
        order += listOf(20, 21, 1, 2)
        focused = 1
        assertThat(swipe(1, AccessibilityNodeInfo.ACTION_PREVIOUS_HTML_ELEMENT)).isFalse()
        // The page's focus back where the reader's is, nothing heard: TalkBack goes on to the row's stop before the post
        assertThat(focused).isEqualTo(1)
        assertThat(refusedMoves).isEqualTo(1)
        assertThat(moves).containsExactly("begin", "nowhere").inOrder()
        // From the second node back to the first, and on from the frame into the page, as before
        focused = 2
        assertThat(swipe(2, AccessibilityNodeInfo.ACTION_PREVIOUS_HTML_ELEMENT)).isTrue()
        assertThat(focused).isEqualTo(1)
        focused = 21
        assertThat(swipe(21)).isTrue()
        assertThat(focused).isEqualTo(1)
    }

    // A post as a reader's service read it: its frame, a title, and the node the reader's focus is on
    private fun readPost() {
        nodeBounds[1] = Rect(0, 500, 1_000, 1_100)
        words[1] = "Spiral app"
        nodeBounds[2] = Rect(50, 520, 950, 580)
        words[2] = "Who's faster"
        nodeBounds[3] = Rect(300, 700, 700, 800)
        words[3] = "TAP!"
        (1..3).forEach { provider.createAccessibilityNodeInfo(it) }
    }

    private fun removeUnderFocus(node: Int) {
        nodeBounds.remove(node)
        // The window clears the reader's focus on a node gone (ViewRootImpl.handleWindowContentChangedEvent)
        provider.performAction(node, AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null)
    }

    @Test
    fun `a node the page removes under the reader's focus leaves it on the node the page made in its place`() {
        readPost()
        // The page's answer where the button was, a node it makes after every one it had
        nodeBounds[9] = Rect(250, 690, 750, 810)
        words[9] = "36942 ms"
        removeUnderFocus(3)
        settle()
        assertThat(keeps).isEqualTo(1)
        assertThat(focusedById).containsExactly(9)
        // The window's clear is no action of the reader's
        assertThat(told).isEmpty()
    }

    @Test
    fun `a node removed with nothing in its place leaves the reader's focus on the smallest node around it, else on the post's frame`() {
        readPost()
        // A panel around the button, a stop as a control; a node with no words, and one outside the post, both nearer
        nodeBounds[4] = Rect(200, 650, 800, 900)
        provider.createAccessibilityNodeInfo(4)
        nodeBounds[9] = Rect(300, 700, 700, 800)
        nodeBounds[10] = Rect(300, 1_150, 700, 1_200)
        words[10] = "outside"
        clickable += 4
        removeUnderFocus(3)
        settle()
        assertThat(focusedById).containsExactly(4)
        // The panel gone too: the post's frame
        focusedById.clear()
        mayKeep = true
        provider.performAction(1, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        focusedById.clear()
        removeUnderFocus(4)
        settle()
        assertThat(focusedById).containsExactly(1)
    }

    @Test
    fun `the reader leaving a node that is still there keeps no place`() {
        readPost()
        provider.performAction(3, AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null)
        settle()
        assertThat(keeps).isEqualTo(0)
        assertThat(focusedById).isEmpty()
    }

    @Test
    fun `a place the root doesn't let be kept moves no focus, and reads no node for it`() {
        readPost()
        mayKeep = false
        removeUnderFocus(3)
        reads = 0
        settle()
        assertThat(keeps).isEqualTo(0)
        assertThat(focusedById).isEmpty()
        assertThat(reads).isEqualTo(0)
    }

    @Test
    fun `a focus the page moved itself as it removed the reader's node stands`() {
        // A quiz: the reader's «Next» gone, the page's focus() on the next question
        readPost()
        nodeBounds[9] = Rect(250, 690, 750, 810)
        words[9] = "Question 2"
        nodeBounds[10] = Rect(50, 600, 950, 650)
        words[10] = "Which is larger?"
        focused = 10
        removeUnderFocus(3)
        settle()
        assertThat(focusedById).isEmpty()
        assertThat(keeps).isEqualTo(0)
        // A focus WebView still names on the node gone is no move of the page's
        nodeBounds[3] = Rect(300, 700, 700, 800)
        provider.createAccessibilityNodeInfo(3)
        focused = 3
        isFocusStale = true
        removeUnderFocus(3)
        settle()
        assertThat(focusedById).containsExactly(9)
        // Nor one on a node not shown
        isFocusStale = false
        focusedById.clear()
        nodeBounds[3] = Rect(300, 700, 700, 800)
        provider.createAccessibilityNodeInfo(3)
        nodeBounds[11] = Rect(300, 1_150, 700, 1_200)
        words[11] = "outside"
        focused = 11
        removeUnderFocus(3)
        settle()
        assertThat(focusedById).containsExactly(9)
    }

    @Test
    fun `a focus WebView put on the page's document as the node went keeps the reader's place`() {
        // The reader's button gone, the page's focus fallen to the document, and WebView's reader focus with it
        readPost()
        nodeBounds[20] = Rect(0, 500, 1_000, 1_100)
        roles[20] = "rootWebArea"
        words[20] = "Spiral app"
        nodeBounds[9] = Rect(250, 690, 750, 810)
        words[9] = "36942 ms"
        focused = 20
        removeUnderFocus(3)
        settle()
        assertThat(focusedById).containsExactly(9)
    }

    @Test
    fun `a place is kept where the node showed in the post, the list scrolled since`() {
        readPost()
        // The list scrolled the post 200 px up; the page's answer where the button was in it
        frame = Rect(0, 300, 1_000, 900)
        listOf(1, 2).forEach { nodeBounds[it]!!.offset(0, -200) }
        nodeBounds[9] = Rect(300, 500, 700, 600)
        words[9] = "36942 ms"
        // Where the button showed on the screen before: another of the page's nodes now
        nodeBounds[10] = Rect(300, 700, 700, 800)
        words[10] = "Neighbour"
        removeUnderFocus(3)
        settle()
        assertThat(focusedById).containsExactly(9)
    }

    @Test
    fun `a node not seen or of no size is no place to keep`() {
        readPost()
        nodeBounds[9] = Rect(300, 700, 700, 800)
        words[9] = "hidden"
        unseen += 9
        nodeBounds[10] = Rect(500, 750, 500, 750)
        words[10] = "no size"
        removeUnderFocus(3)
        settle()
        assertThat(focusedById).containsExactly(1)
    }

    @Test
    fun `the nodes looked through for a place are those read lately and the ids just after them`() {
        readPost()
        // A node made just past the ids looked at, smaller and in the button's place, and one at the last id looked at
        nodeBounds[3 + NEW_NODES + 1] = Rect(300, 700, 700, 800)
        words[3 + NEW_NODES + 1] = "too far"
        nodeBounds[3 + NEW_NODES] = Rect(200, 650, 800, 850)
        words[3 + NEW_NODES] = "made"
        removeUnderFocus(3)
        settle()
        assertThat(focusedById).containsExactly(3 + NEW_NODES)
    }

    @Test
    fun `a node read before the last few hundred is forgotten, and the look reads no more than it keeps`() {
        // In the button's place, read first; then the button, a panel around it, and more of the page's nodes than are kept
        nodeBounds[2] = Rect(300, 700, 700, 800)
        words[2] = "read long ago"
        nodeBounds[3] = Rect(300, 700, 700, 800)
        nodeBounds[4] = Rect(200, 650, 800, 850)
        words[4] = "panel"
        listOf(2, 3, 4).forEach { provider.createAccessibilityNodeInfo(it) }
        val others = 10_000 until 10_000 + SEEN_NODES - 2
        others.forEach {
            nodeBounds[it] = Rect(0, 1_000, 10, 1_010)
            provider.createAccessibilityNodeInfo(it)
        }
        removeUnderFocus(3)
        reads = 0
        settle()
        assertThat(focusedById).containsExactly(4)
        assertThat(reads).isAtMost(SEEN_NODES + NEW_NODES + 1)
    }

    @Test
    fun `a node removed while a swipe waits for its scroll keeps no place when the swipe goes on past it and lands`() {
        readPost()
        // The swipe waits on a node just outside the post WebView can't scroll in, then goes on to one inside
        order += listOf(3, 5, 6)
        nodeBounds[5] = Rect(100, 1_100, 300, 1_100)
        unclipped[5] = Rect(100, 1_100, 300, 1_180)
        nodeBounds[6] = Rect(100, 900, 300, 1_000)
        assertThat(swipe(3)).isTrue()
        removeUnderFocus(3)
        settle()
        settle()
        assertThat(moves).containsExactly("begin", "landed on 6").inOrder()
        assertThat(keeps).isEqualTo(0)
        assertThat(focusedById).isEmpty()
    }

    @Test
    fun `the reader's own action or finger before the place is kept wins`() {
        readPost()
        removeUnderFocus(3)
        provider.performAction(2, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        settle()
        assertThat(focusedById).containsExactly(2)
        assertThat(keeps).isEqualTo(0)
        nodeBounds[3] = Rect(300, 700, 700, 800)
        provider.createAccessibilityNodeInfo(3)
        removeUnderFocus(3)
        provider.explored(10f, 10f, isEnter = true)
        settle()
        assertThat(keeps).isEqualTo(0)
    }

    @Test
    fun `a node removed while a swipe waits for its scroll keeps no place when the swipe lands, and keeps it when it is refused`() {
        readPost()
        order += listOf(3, 5)
        nodeBounds[5] = Rect(100, 1_100, 300, 1_100)
        unclipped[5] = Rect(100, 1_100, 300, 1_180)
        assertThat(swipe(3)).isTrue()
        // The node the swipe left goes while the swipe waits: the window still has the reader's focus on it
        removeUnderFocus(3)
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(keeps).isEqualTo(0)
        unclipped[5] = Rect(100, 1_020, 300, 1_100)
        settle()
        assertThat(moves).containsExactly("begin", "landed on 5").inOrder()
        settle()
        assertThat(keeps).isEqualTo(0)
        assertThat(focusedById).isEmpty()
        // A swipe that comes to nothing: the reader is nowhere they heard, their place is kept
        nodeBounds[3] = Rect(300, 700, 700, 800)
        order.clear()
        order += listOf(3, 6)
        nodeBounds[6] = Rect(100, 1_100, 300, 1_100)
        unclipped[6] = Rect(100, 1_100, 300, 1_180)
        provider.createAccessibilityNodeInfo(3)
        assertThat(swipe(3)).isTrue()
        removeUnderFocus(3)
        settle()
        settle()
        assertThat(keeps).isEqualTo(1)
        // The refused swipe's own focus back where it was, then the place kept: on the post's frame, the button gone
        assertThat(focusedById.last()).isEqualTo(1)
    }

    @Test
    fun `a swipe passes a node of no size, inside the post or just past its edge, as no stop`() {
        // A zero-size button inside the post, one just below its edge, between two that show (plan «Hardening (hardening 12's lane…)», (5))
        nodeBounds[1] = Rect(100, 600, 300, 700)
        nodeBounds[2] = Rect(200, 800, 200, 800)
        unclipped[2] = Rect(200, 800, 200, 800)
        nodeBounds[3] = Rect(100, 1_100, 300, 1_100)
        unclipped[3] = Rect(100, 1_150, 300, 1_150)
        nodeBounds[4] = Rect(100, 900, 300, 1_000)
        order += listOf(1, 2, 3, 4)
        assertThat(swipe(1)).isTrue()
        assertThat(focused).isEqualTo(4)
        assertThat(moves).containsExactly("begin", "landed on 4").inOrder()
        assertThat(sights).isEmpty()
    }

    @Test
    fun `the frame a screen reader keeps to is the part of the post the app shows`() {
        // A tall post under the room's bar, its top 300 rows hidden; past the list's end; and all of it
        assertThat(shownFrame(18, 500, 760, 1_200, 300 until Int.MAX_VALUE)).isEqualTo(Rect(18, 800, 778, 1_700))
        assertThat(shownFrame(18, 500, 760, 1_200, 0 until 900)).isEqualTo(Rect(18, 500, 778, 1_400))
        assertThat(shownFrame(18, 500, 760, 1_200, Int.MIN_VALUE until Int.MAX_VALUE)).isEqualTo(Rect(18, 500, 778, 1_700))
        // None of it: no frame, so nothing of the page is a stop
        assertThat(shownFrame(18, 500, 760, 1_200, 1_500 until 1_800).isEmpty).isTrue()
        frame = Rect(18, 800, 778, 1_700)
        nodeBounds[1] = Rect(100, 600, 300, 700)
        assertThat(provider.createAccessibilityNodeInfo(1)!!.isVisibleToUser).isFalse()
    }

    @Test
    fun `a double-tap or text into a field tells where the field shows in the page, cut to the post`() {
        nodeBounds[1] = Rect(100, 600, 300, 700)
        nodeBounds[2] = Rect(100, 1_000, 300, 1_400)
        editable += setOf(1, 2)
        nodeBounds[3] = Rect(100, 600, 300, 700)
        provider.performAction(1, AccessibilityNodeInfo.ACTION_CLICK, null)
        provider.performAction(1, AccessibilityNodeInfo.ACTION_SET_TEXT, null)
        provider.performAction(2, AccessibilityNodeInfo.ACTION_CLICK, null)
        // A button, and a field the reader only put their focus on or held
        provider.performAction(3, AccessibilityNodeInfo.ACTION_CLICK, null)
        provider.performAction(1, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        provider.performAction(1, AccessibilityNodeInfo.ACTION_LONG_CLICK, null)
        assertThat(fields).containsExactly(Rect(100, 100, 300, 200), Rect(100, 100, 300, 200), Rect(100, 500, 300, 600), null, null, null).inOrder()
    }

    @Test
    fun `a node of no size is no stop, as WebView presses one far outside flat onto the post's edge`() {
        // WebView gives a node far outside its page no height at the page's edge: inside the post by its corners, a stop of no size
        nodeBounds[3] = Rect(18, 500, 160, 500)
        val info = provider.createAccessibilityNodeInfo(3)!!
        assertThat(info.isVisibleToUser).isFalse()
        // Nor one of no size well inside the post
        nodeBounds[4] = Rect(200, 700, 300, 700)
        assertThat(provider.createAccessibilityNodeInfo(4)!!.isVisibleToUser).isFalse()
    }

    @Test
    fun `a field wholly outside the post is no field`() {
        nodeBounds[1] = Rect(100, 0, 300, 100)
        editable += 1
        provider.performAction(1, AccessibilityNodeInfo.ACTION_CLICK, null)
        assertThat(fields).containsExactly(null)
    }

    private fun isLive(id: Int) = provider.createAccessibilityNodeInfo(id)!!.liveRegion != View.ACCESSIBILITY_LIVE_REGION_NONE

    @Test
    fun `a live region's new words are spoken at most every two seconds, as the page's announcements`() {
        nodeBounds[1] = Rect(100, 600, 300, 700)
        live[1] = "Score 1"
        assertThat(isLive(1)).isTrue()
        // The same words read again stay spoken
        assertThat(isLive(1)).isTrue()
        now += 100
        live[1] = "Score 2"
        assertThat(isLive(1)).isFalse()
        now += SpiralPostTouchRoot.Limits.ANNOUNCE_EVERY_MILLIS
        live[1] = "Score 3"
        assertThat(isLive(1)).isTrue()
    }

    @Test
    fun `a live region's words past an announcement's length are never spoken by themselves, and other nodes are as the page made them`() {
        nodeBounds[1] = Rect(100, 600, 300, 700)
        live[1] = "x".repeat(SpiralPostTouchRoot.Limits.MAX_ANNOUNCEMENT + 1)
        assertThat(isLive(1)).isFalse()
        nodeBounds[2] = Rect(100, 600, 300, 700)
        assertThat(provider.createAccessibilityNodeInfo(2)!!.text).isNull()
        assertThat(isLive(2)).isFalse()
    }

    @Test
    fun `a live region flipping back to words it said is held to the budget, as is another region saying them`() {
        nodeBounds[1] = Rect(100, 600, 300, 700)
        live[1] = "Yes"
        assertThat(isLive(1)).isTrue()
        now += 100
        live[1] = "No"
        assertThat(isLive(1)).isFalse()
        // A page flipping a region between words it already said: each flip is new words
        now += 100
        live[1] = "Yes"
        assertThat(isLive(1)).isFalse()
        assertThat(isLive(1)).isFalse()
        nodeBounds[2] = Rect(100, 600, 300, 700)
        live[2] = "Yes"
        assertThat(isLive(2)).isFalse()
        now += SpiralPostTouchRoot.Limits.ANNOUNCE_EVERY_MILLIS
        live[1] = "No"
        assertThat(isLive(1)).isTrue()
        // Read again unchanged, the words a reader was let hear stay spoken
        now += 100
        assertThat(isLive(1)).isTrue()
    }

    @Test
    fun `a live region with no words of its own speaks at most every two seconds, however often it changes`() {
        nodeBounds[1] = Rect(100, 600, 300, 700)
        live[1] = null
        assertThat(isLive(1)).isTrue()
        now += 100
        assertThat(isLive(1)).isFalse()
        now += SpiralPostTouchRoot.Limits.ANNOUNCE_EVERY_MILLIS
        assertThat(isLive(1)).isTrue()
    }

    @Test
    fun `a scroll is told as on the reader's node only on the node their focus is on`() {
        nodeBounds[1] = Rect(100, 600, 300, 700)
        nodeBounds[2] = Rect(0, 500, 1_000, 1_100)
        focused = 1
        // TalkBack scrolling the page that holds the reader's node, as it reads on
        provider.performAction(2, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null)
        // A swipe up on the slider the reader is on
        provider.performAction(1, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null)
        // Switch Access or Voice Access, with no reader's focus anywhere
        focused = null
        provider.performAction(1, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null)
        assertThat(toldOnFocus).containsExactly(false, true, false).inOrder()
    }
}
