/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import android.app.UiAutomation
import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.MotionEvent
import android.view.SurfaceControlViewHost
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralpost.host.ipc.SpiralGoneReason
import io.element.android.features.spiralpost.host.ipc.SpiralPostHover
import io.element.android.features.spiralpost.host.ipc.SpiralPostOrigins
import io.element.android.features.spiralpost.host.process.SpiralPostAssets
import io.element.android.features.spiralpost.host.process.SpiralPostNodeProvider
import io.element.android.features.spiralpost.host.process.SpiralPostTouchRoot
import io.element.android.features.spiralpost.host.process.SpiralPostWebHost
import io.element.android.features.spiralpost.host.process.SpiralPostsMainThread
import io.element.android.features.spiralpost.host.process.SpiralPostsService
import io.element.android.libraries.matrix.impl.spiral.posts.RustSpiralPostBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.seconds

/**
 * A screen reader in a post on a real WebView (TalkBack inside a live post), in this test's own process as in `:posts`: what of a hostile
 * page's words and focus moves reaches the window above the slot's root, and what a reader reaches of its nodes. A field's double-tap is walked on the
 * emulator (walk row 5): a node from a provider has no connection to act through. Every event type the page
 * sent is logged (tag `SpiralPostReader`), for the walk's dump.
 */
@RunWith(AndroidJUnit4::class)
class SpiralPostReaderOnDeviceTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val bridge = RustSpiralPostBridge()
    private var window: SurfaceControlViewHost? = null
    private var host: SpiralPostWebHost? = null

    // Connected as an accessibility service, so WebView builds its tree and sends its events
    private var automation: UiAutomation? = null

    /** The window above the slot's root: what it hears is what a screen reader would. */
    private class Heard(context: Context) : FrameLayout(context) {
        val events = mutableListOf<Pair<Int, String>>()

        // Whether what it hears goes on to its window, as in the app: the window keeps the reader's focus by the page's events
        var passesUp = false

        // What an event with no words of its own is about (WebView's focus events carry none), read as it comes
        var about: () -> String = { "" }

        override fun onRequestSendAccessibilityEvent(child: View, event: AccessibilityEvent): Boolean {
            synchronized(events) { events += event.eventType to event.text.joinToString(" ").ifEmpty { about() } }
            Log.i("SpiralPostReader", "${AccessibilityEvent.eventTypeToString(event.eventType)} changes=${event.contentChangeTypes} ${event.text}")
            return passesUp && super.onRequestSendAccessibilityEvent(child, event)
        }

        fun ofType(type: Int) = synchronized(events) { events.filter { it.first == type } }
    }

    private lateinit var heard: Heard
    private lateinit var root: SpiralPostTouchRoot

    @Before
    fun connect() {
        automation = InstrumentationRegistry.getInstrumentation().getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        runBlocking { withTimeout(5.seconds) { while (!context.getSystemService(AccessibilityManager::class.java).isEnabled) delay(50) } }
    }

    private val listener = object : SpiralPostWebHost.Listener {
        override fun onRequest(host: SpiralPostWebHost, id: String, method: String, args: String) {
            host.reply(id, """{"ok":true,"data":null}""")
        }

        override fun onGone(host: SpiralPostWebHost, reason: SpiralGoneReason) = Unit

        override fun onReaderAction(host: SpiralPostWebHost, action: Int, field: Rect?, isOnReaderFocus: Boolean) = Unit

        override fun onReaderMoveRefused(host: SpiralPostWebHost) = Unit

        override fun onReaderSight(host: SpiralPostWebHost, place: Rect) = Unit
    }

    /** A post's page in a root exposed to a screen reader, under [Heard], in a windowless host of 400 × 300 as in `:posts`. */
    private suspend fun mount(source: String) = withContext(SpiralPostsMainThread) {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val displayContext = context.createDisplayContext(display)
        val host = SpiralPostWebHost(
            SpiralPostsService.themed(displayContext, false),
            "spiral-post-reader-test",
            SpiralPostAssets(context),
            bridge.shellPolicy(SpiralPostOrigins.SHELL_ORIGIN),
            listener,
        )
        this@SpiralPostReaderOnDeviceTest.host = host
        heard = Heard(displayContext)
        root = SpiralPostTouchRoot(displayContext, onClaim = {}, onEditing = {}, onField = {}, onKeyActivation = {})
        root.addView(host.view)
        root.page = host.view
        heard.addView(root)
        window = SurfaceControlViewHost(displayContext, display, null as android.os.IBinder?).also { it.setView(heard, 400, 300) }
        assertThat(host.awaitShell(15.seconds)).isTrue()
        root.isExposed = true
        val digest = "ab".repeat(32)
        val document = bridge.artifactDocument(source.encodeToByteArray(), false, SpiralPostOrigins.artifactOrigin(digest), SpiralPostOrigins.SHELL_ORIGIN)
        val url = host.bytes.register(1, digest, source, document.html, document.csp)
        val request = """{"instanceId":"test","documentUrl":"$url","capabilities":[],"runtimeVersion":"1.3",""" +
            """"viewerId":"@me:test","language":"en","textScale":1.0}"""
        assertThat(host.call("mount", request, 10.seconds)).isInstanceOf(SpiralPostWebHost.CallResult.Ok::class.java)
    }

    /**
     * The page's node provider. WebView builds its tree only once a reader asks the view for its node, which a screen reader does through
     * the window the slot is embedded in; this test's window is embedded nowhere, so the test asks itself.
     */
    private suspend fun provider(): AccessibilityNodeProvider? {
        repeat(50) {
            val provider = withContext(SpiralPostsMainThread) {
                host!!.view.createAccessibilityNodeInfo()
                host!!.view.accessibilityNodeProvider
            }
            if (provider != null) return provider
            delay(100)
        }
        return null
    }

    /** The page's nodes saying [words], read by id as a reader's service does (WebView answers no search by text; its ids are small). */
    private suspend fun nodes(provider: AccessibilityNodeProvider, words: String): List<AccessibilityNodeInfo> = withContext(SpiralPostsMainThread) {
        (1..1_000).mapNotNull { provider.createAccessibilityNodeInfo(it) }.filter { "${it.text}${it.contentDescription}".contains(words) }
    }

    /**
     * The id of the page's button saying [words], read by id as [nodes] reads them: a button and its text both say its words, in either order
     * of ids, and a screen reader's focus is on the button.
     */
    private suspend fun idOf(provider: AccessibilityNodeProvider, words: String): Int = withContext(SpiralPostsMainThread) {
        (1..1_000).first { id ->
            provider.createAccessibilityNodeInfo(id)?.let { node ->
                (node.text ?: node.contentDescription)?.toString() == words && node.className == "android.widget.Button"
            } == true
        }
    }

    @After
    fun tearDown() = runBlocking<Unit> {
        withContext(SpiralPostsMainThread) {
            host?.destroy()
            window?.release()
        }
    }

    @Test
    fun aHostilePagesLiveRegionAndFocusOnATimerSayLittleAndTakeNothing() = runBlocking<Unit> {
        mount(
            """
            import { useEffect, useRef, useState } from "react";
            export default function App() {
              const [n, setN] = useState(0);
              const field = useRef(null);
              useEffect(() => {
                const t = setInterval(() => { setN(x => x + 1); field.current && field.current.focus(); }, 100);
                return () => clearInterval(t);
              }, []);
              return <div><div aria-live="assertive">{"Count " + n}</div><input ref={field} aria-label="Name" /></div>;
            }
            """.trimIndent(),
        )
        // The tree on before the page runs a while: what it sends is what a reader in the post would get
        val provider = provider()
        assertThat(provider).isInstanceOf(SpiralPostNodeProvider::class.java)
        delay(3_000)
        // Thirty changes in three seconds: at most two announcements, and the reader never reached the post, so no focus moved
        assertThat(heard.ofType(AccessibilityEvent.TYPE_ANNOUNCEMENT).size).isAtMost(2)
        assertThat(heard.ofType(AccessibilityEvent.TYPE_VIEW_FOCUSED)).isEmpty()
        assertThat(heard.ofType(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)).isEmpty()
        // The region, as a reader's service reads it on each change: spoken by itself at most every two seconds
        // Words a reader was let hear once stay spoken on a re-read, so new words are counted: one, then one every two seconds
        var reads = 0
        val spoken = mutableSetOf<CharSequence>()
        val readFrom = SystemClock.uptimeMillis()
        repeat(30) {
            delay(100)
            val region = nodes(provider!!, "Count")
            if (region.isNotEmpty()) reads++
            region.filter { it.liveRegion != View.ACCESSIBILITY_LIVE_REGION_NONE }.forEach { spoken += it.text.toString() }
        }
        val took = SystemClock.uptimeMillis() - readFrom
        Log.i("SpiralPostReader", "live words $spoken in $took ms")
        assertThat(reads).isEqualTo(30)
        assertThat(spoken.size.toLong()).isAtMost(took / SpiralPostTouchRoot.Limits.ANNOUNCE_EVERY_MILLIS + 1)
    }

    @Test
    fun aNodeOutsideThePostIsNoStopAndOneInsideIs() = runBlocking<Unit> {
        mount(
            """
            export default function App() {
              return <div>
                <button style={{ position: "absolute", top: -2000 }}>Far away</button>
                <button style={{ position: "absolute", left: 10, top: 100 }}>Inside</button>
              </div>;
            }
            """.trimIndent(),
        )
        val provider = provider()!!
        // WebView fills its tree a moment after it is turned on
        withTimeout(5.seconds) { while (nodes(provider, "Inside").isEmpty()) delay(100) }
        val far = nodes(provider, "Far away")
        val inside = nodes(provider, "Inside")
        withContext(SpiralPostsMainThread) {
            val frame = Rect().also { host!!.view.getGlobalVisibleRect(it) }
            for (node in far + inside) {
                val bounds = Rect().also(node::getBoundsInScreen)
                Log.i("SpiralPostReader", "node ${node.text} $bounds visible=${node.isVisibleToUser} frame=$frame")
            }
            assertThat(far).isNotEmpty()
            for (node in far) {
                assertThat(node.isVisibleToUser).isFalse()
                assertThat(Rect().also(node::getBoundsInScreen).isEmpty).isTrue()
            }
            assertThat(inside.any { it.isVisibleToUser }).isTrue()
            Log.i("SpiralPostReader", "frame $frame")
        }
    }

    /** A shell command as the device's shell runs it, its output read to the end. */
    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation!!.executeShellCommand(command)).use { it.readBytes().decodeToString().trim() }

    /**
     * [block] with TalkBack on, as the walks run it: WebView sends a reader's focus events only to a screen reader it knows of, not to this
     * test's own connection. The device's services are put back as they were after it.
     */
    private fun withTalkBack(block: suspend () -> Unit) = runBlocking {
        val before = shell("settings get secure enabled_accessibility_services")
        val enabledBefore = shell("settings get secure accessibility_enabled")
        val isInstalled = shell("pm path ${TALKBACK.substringBefore('/')}").isNotEmpty()
        assumeTrue("TalkBack isn't installed on this device", isInstalled)
        val wasOn = TALKBACK in before.split(':')
        val manager = context.getSystemService(AccessibilityManager::class.java)
        val result = runCatching {
            val others = before.split(':').filter { it.isNotEmpty() && it != "null" && it != TALKBACK }
            shell("settings put secure enabled_accessibility_services ${(others + TALKBACK).joinToString(":")}")
            shell("settings put secure accessibility_enabled 1")
            withTimeout(10.seconds) { while (!manager.isTouchExplorationEnabled) delay(100) }
            block()
        }
        restore("enabled_accessibility_services", before)
        restore("accessibility_enabled", enabledBefore)
        // Off again only where it was off before this test
        val isAsBefore = wasOn || withTimeoutOrNull(10.seconds) { while (manager.isTouchExplorationEnabled) delay(100) } != null
        // The test's own failure is the one told; the device put back is checked only after a test that passed
        result.getOrThrow()
        assertThat(isAsBefore).isTrue()
        assertThat(shell("settings get secure accessibility_enabled")).isEqualTo(enabledBefore)
    }

    /** The secure setting [name] as it was ([value] as `settings get` read it: `null` where it wasn't set). */
    private fun restore(name: String, value: String) {
        if (value.isEmpty() || value == "null") shell("settings delete secure $name") else shell("settings put secure $name $value")
    }

    /**
     * What a screen reader's swipe past hidden nodes relies on in today's WebView ([SpiralPostNodeProvider]'s move): every node carries
     * its whole place as the four `unclipped` extras, in the screen's pixels; WebView names the node it moved its focus to the moment the
     * move returns; and the move's focus event is sent while WebView performs it, so the slot's root can hold it. Should a WebView update
     * change any of it, the swipe is refused rather than heard on a hidden node, and this test says why.
     */
    @Test
    fun webViewDescribesASwipeAsTheSwipePastHiddenNodesNeedsIt() = withTalkBack {
        mount(
            """
            export default function App() {
              return <div>
                <button style={{ position: "absolute", left: 10, top: 10 }}>One</button>
                <button style={{ position: "absolute", left: 10, top: 3000 }}>Far</button>
                <button style={{ position: "absolute", left: 10, top: 50 }}>Two</button>
              </div>;
            }
            """.trimIndent(),
        )
        val provider = provider() as SpiralPostNodeProvider
        withTimeout(5.seconds) { while (nodes(provider, "Two").isEmpty()) delay(100) }
        val one = idOf(provider, "One")
        withContext(SpiralPostsMainThread) {
            val inner = provider.inner
            val keys = listOf("Left", "Top", "Right", "Bottom").map { "AccessibilityNodeInfo.unclipped$it" }
            val view = IntArray(2).also(host!!.view::getLocationOnScreen)
            val all = (1..1_000).mapNotNull { inner.createAccessibilityNodeInfo(it) }
            fun node(words: String) = all.first { it.className == "android.widget.Button" && it.text?.toString() == words }
            for (node in listOf(node("One"), node("Far"), node("Two"))) {
                Log.i("SpiralPostReader", "node ${node.text} extras=${keys.map { node.extras.getInt(it, Int.MIN_VALUE) }}")
                for (key in keys) assertThat(node.extras.containsKey(key)).isTrue()
            }
            // In the screen's pixels: a node that shows has its bounds there, the far one lies below the post
            val twoBounds = Rect().also(node("Two")::getBoundsInScreen)
            assertThat(node("Two").extras.getInt(keys[1])).isEqualTo(twoBounds.top)
            assertThat(node("Two").extras.getInt(keys[3])).isEqualTo(twoBounds.bottom)
            assertThat(node("Far").extras.getInt(keys[1])).isAtLeast(view[1] + 2_900)
            root.reached()
        }
        // The reader on One, once WebView sends a reader's focus events: it learns of TalkBack a moment after the setting, and only in a
        // process whose first WebView started after it (device-tests.sh runs this test in a process of its own)
        val knowsTalkBack = withTimeoutOrNull(10.seconds) {
            while (true) {
                val said = withContext(SpiralPostsMainThread) {
                    val before = heard.ofType(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED).size
                    provider.inner.performAction(one, AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null)
                    provider.inner.performAction(one, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
                    heard.ofType(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED).size > before
                }
                if (said) break
                delay(200)
            }
        }
        assertWithMessage("WebView sends no focus events: this process's first WebView started before TalkBack; run this test alone")
            .that(knowsTalkBack).isNotNull()
        withContext(SpiralPostsMainThread) {
            val inner = provider.inner
            // A screen reader's swipe, element by element of any kind
            val anyElement = Bundle().apply { putString(AccessibilityNodeInfo.ACTION_ARGUMENT_HTML_ELEMENT_STRING, "") }
            fun focusSaid() = heard.ofType(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED).size
            // WebView's own swipe from One: the focus event sent while it moves, the node named as the move returns
            root.reached()
            val before = focusSaid()
            assertThat(inner.performAction(one, AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT, anyElement)).isTrue()
            assertThat(focusSaid()).isEqualTo(before + 1)
            assertThat(inner.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.text?.toString()).isEqualTo("Far")

            // The same swipe through the post: past Far, which is named by its key, and heard once, on Two
            assertThat(inner.performAction(one, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)).isTrue()
            val at = focusSaid()
            assertThat(provider.performAction(one, AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT, anyElement)).isTrue()
            assertThat(inner.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.text?.toString()).isEqualTo("Two")
            assertThat(focusSaid()).isEqualTo(at + 1)
        }
    }

    /**
     * The page removes, by itself and long after the reader reached the post, the node their focus is on (plan «Hardening (hardening 12's
     * lane…)», (2)). As in the app, the page's events reach the window, which keeps the reader's focus by them and clears it on the gone
     * node (`ViewRootImpl.handleWindowContentChangedEvent`); the reader's focus goes to the node the page made in its place.
     */
    @Test
    fun aNodeThePageRemovesUnderTheReadersFocusLeavesItOnTheOneInItsPlace() = withTalkBack {
        mount(
            """
            import { useEffect, useState } from "react";
            export default function App() {
              const [gone, setGone] = useState(false);
              useEffect(() => { const t = setTimeout(() => setGone(true), 9000); return () => clearTimeout(t); }, []);
              const place = { position: "absolute", left: 10, top: 120, width: 200, height: 80 };
              return <div>
                <p style={{ position: "absolute", left: 10, top: 10, margin: 0 }}>Title</p>
                {gone ? <button key="b" style={place}>In its place</button> : <button key="a" style={place}>Soon gone</button>}
              </div>;
            }
            """.trimIndent(),
        )
        heard.passesUp = true
        val provider = provider() as SpiralPostNodeProvider
        withTimeout(5.seconds) { while (nodes(provider, "Soon gone").isEmpty()) delay(100) }
        val soon = idOf(provider, "Soon gone")
        awaitReaderEvents(provider, soon)
        val reachedAt = SystemClock.uptimeMillis()
        fun focus() = provider.inner.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.let { "${it.text ?: it.contentDescription}" }
        heard.about = { focus().orEmpty() }
        assertThat(withContext(SpiralPostsMainThread) { focus() }).isEqualTo("Soon gone")
        val heardBefore = heard.ofType(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED).size
        withTimeout(15.seconds) { while (withContext(SpiralPostsMainThread) { provider.inner.createAccessibilityNodeInfo(soon) } != null) delay(100) }
        val goneAfter = SystemClock.uptimeMillis() - reachedAt
        Log.i("SpiralPostReader", "the node went $goneAfter ms after the reach")
        assertThat(goneAfter).isGreaterThan(SpiralPostTouchRoot.Limits.REACHED_MILLIS)
        val kept = withTimeoutOrNull(3.seconds) {
            while (withContext(SpiralPostsMainThread) { focus() } != "In its place") delay(50)
        }
        Log.i("SpiralPostReader", "focus after the node went: ${withContext(SpiralPostsMainThread) { focus() }}")
        assertWithMessage("the reader's focus didn't stay in the post").that(kept).isNotNull()
        // And the screen reader heard of it: the root let the page's focus event through to the window, past the reach's moment
        val told = withTimeoutOrNull(2.seconds) {
            while (heard.ofType(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED).drop(heardBefore).none { it.second.contains("In its place") }) delay(50)
        }
        Log.i("SpiralPostReader", "focus events since the node went: ${heard.ofType(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED).drop(heardBefore)}")
        assertWithMessage("the window wasn't told of the reader's focus kept in the post").that(told).isNotNull()
    }

    /** WebView knows TalkBack is on once it sends a reader's focus event for [node]: only in a process whose first WebView came after it. */
    private suspend fun awaitReaderEvents(provider: SpiralPostNodeProvider, node: Int) {
        val knows = withTimeoutOrNull(10.seconds) {
            while (true) {
                val said = withContext(SpiralPostsMainThread) {
                    val before = heard.ofType(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED).size
                    root.reached()
                    provider.inner.performAction(node, AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null)
                    provider.inner.performAction(node, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
                    heard.ofType(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED).size > before
                }
                if (said) break
                delay(200)
            }
        }
        assertWithMessage("WebView sends no focus events: this process's first WebView started before TalkBack; run this test alone")
            .that(knows).isNotNull()
    }

    /**
     * A screen reader's finger, at ([x], [y]) in the post: down, a moment still ([hold] after each step), up, as the main process forwards
     * it. WebView finds the node under a finger a moment later, and tells of none it finds after the finger left.
     */
    private suspend fun explore(x: Float, y: Float, hold: Long = 150) {
        for (action in listOf(MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_EXIT)) {
            withContext(SpiralPostsMainThread) {
                val event = SpiralPostHover(SystemClock.uptimeMillis(), action, x, y).toMotionEvent()
                try {
                    root.hover(event)
                } finally {
                    event.recycle()
                }
            }
            delay(hold)
        }
    }

    /**
     * A finger touching the same node twice is told of it twice (plan «Hardening (hardening 12's lane…)», (1)): WebView tells a node under
     * the finger only when it isn't the one it last told of, until the reader's focus leaves it, which TalkBack's focus on it never does.
     */
    @Test
    fun aNodeTouchedTwiceIsToldBothTimes() = withTalkBack {
        mount(
            """
            export default function App() {
              return <div><button style={{ position: "absolute", left: 10, top: 10, width: 200, height: 80 }}>Press</button></div>;
            }
            """.trimIndent(),
        )
        val provider = provider() as SpiralPostNodeProvider
        withTimeout(5.seconds) { while (nodes(provider, "Press").isEmpty()) delay(100) }
        val press = idOf(provider, "Press")
        awaitReaderEvents(provider, press)
        withContext(SpiralPostsMainThread) { provider.inner.performAction(press, AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null) }
        fun told() = heard.ofType(AccessibilityEvent.TYPE_VIEW_HOVER_ENTER).size
        repeat(2) { touch ->
            val before = told()
            explore(100f, 50f, hold = 500)
            withTimeout(3.seconds) { while (told() == before) delay(50) }
            // As TalkBack does with the node told: its focus put there
            withContext(SpiralPostsMainThread) { provider.inner.performAction(press, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) }
            Log.i("SpiralPostReader", "touch ${touch + 1}: hover enters told ${told()}")
        }
    }

    /**
     * A swipe refused past a hidden node far down a scrolling page (plan «Hardening (hardening 12's lane…)», (3)) says nothing of it, its
     * focus cleared or the page scrolled to it, and leaves the page where it was.
     */
    @Test
    fun aRefusedSwipePastAHiddenNodeSaysNothingAndLeavesThePageWhereItWas() = withTalkBack {
        mount(
            """
            export default function App() {
              return <div>
                <button style={{ position: "absolute", left: 10, top: 10 }}>One</button>
                <button style={{ position: "absolute", left: 10, top: 60 }}>Two</button>
                <button style={{ position: "absolute", left: 10, top: 4000 }}>Far</button>
              </div>;
            }
            """.trimIndent(),
        )
        val provider = provider() as SpiralPostNodeProvider
        withTimeout(5.seconds) { while (nodes(provider, "Two").isEmpty()) delay(100) }
        val two = idOf(provider, "Two")
        awaitReaderEvents(provider, two)
        val scrolledBefore = withContext(SpiralPostsMainThread) { host!!.view.scrollY }
        val heardBefore = synchronized(heard.events) { heard.events.size }
        val anyElement = Bundle().apply { putString(AccessibilityNodeInfo.ACTION_ARGUMENT_HTML_ELEMENT_STRING, "") }
        val isDone = withContext(SpiralPostsMainThread) {
            root.reached()
            provider.performAction(two, AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT, anyElement)
        }
        assertThat(isDone).isFalse()
        // The page's own scrolls come a moment later
        delay(1_000)
        val said = synchronized(heard.events) { heard.events.drop(heardBefore).map { AccessibilityEvent.eventTypeToString(it.first) } }
        Log.i("SpiralPostReader", "refused swipe: said $said, scroll ${withContext(SpiralPostsMainThread) { host!!.view.scrollY }}")
        assertThat(said).containsNoneOf("TYPE_VIEW_ACCESSIBILITY_FOCUSED", "TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED", "TYPE_VIEW_SCROLLED")
        assertThat(withContext(SpiralPostsMainThread) { host!!.view.scrollY }).isEqualTo(scrolledBefore)
        assertThat(withContext(SpiralPostsMainThread) { provider.inner.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.text?.toString() })
            .isEqualTo("Two")
    }

    /**
     * A swipe passes a node at the post's edge it can't show (plan «Hardening (hardening 12's lane…)», (5)): a fixed button just below the
     * box, which WebView can't scroll into it; it lands on the next one that shows, the only one heard.
     */
    @Test
    fun aSwipePassesAFixedNodeJustOutsideThePost() = withTalkBack {
        mount(
            """
            export default function App() {
              return <div style={{ padding: 12 }}>
                <button>Edge first</button>
                <button style={{ position: "fixed", bottom: -60, left: 10, height: 40 }}>Edge fixed below</button>
                <button style={{ display: "block", marginTop: 12 }}>Edge last</button>
              </div>;
            }
            """.trimIndent(),
        )
        val provider = provider() as SpiralPostNodeProvider
        withTimeout(5.seconds) { while (nodes(provider, "Edge last").isEmpty()) delay(100) }
        val first = idOf(provider, "Edge first")
        awaitReaderEvents(provider, first)
        val anyElement = Bundle().apply { putString(AccessibilityNodeInfo.ACTION_ARGUMENT_HTML_ELEMENT_STRING, "") }
        withContext(SpiralPostsMainThread) {
            val keys = listOf("Left", "Top", "Right", "Bottom").map { "AccessibilityNodeInfo.unclipped$it" }
            for (node in (1..1_000).mapNotNull { provider.inner.createAccessibilityNodeInfo(it) }.filter { "${it.text}".startsWith("Edge") }) {
                Log.i("SpiralPostReader", "node ${node.text} ${Rect().also(node::getBoundsInScreen)} whole=${keys.map { node.extras.getInt(it) }}")
            }
            root.reached()
            assertThat(provider.performAction(first, AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT, anyElement)).isTrue()
        }
        val focusBefore = heard.ofType(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED).size
        // The landing waits for WebView's scroll, then the swipe goes on
        delay(1_000)
        val focus = withContext(SpiralPostsMainThread) { provider.inner.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.text?.toString() }
        assertThat(focus).isEqualTo("Edge last")
        val said = heard.ofType(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED).drop(focusBefore).map { it.second }
        Log.i("SpiralPostReader", "swipe past the fixed node: said $said")
        assertThat(said).hasSize(1)
    }

    /**
     * A swipe from the post's last node past a fixed one just under it (the review of hardening 13, 1): the first comes to nothing, its
     * focus back where it was, and the next is refused there and then, so the screen reader leaves the post.
     */
    @Test
    fun aSwipeFromThePostsEndPastAFixedNodeLeavesThePost() = withTalkBack {
        mount(
            """
            export default function App() {
              return <div style={{ padding: 12 }}>
                <button>End last</button>
                <button style={{ position: "fixed", bottom: -60, left: 10, height: 40 }}>End sheet</button>
              </div>;
            }
            """.trimIndent(),
        )
        val provider = provider() as SpiralPostNodeProvider
        withTimeout(5.seconds) { while (nodes(provider, "End last").isEmpty()) delay(100) }
        val last = idOf(provider, "End last")
        awaitReaderEvents(provider, last)
        val anyElement = Bundle().apply { putString(AccessibilityNodeInfo.ACTION_ARGUMENT_HTML_ELEMENT_STRING, "") }
        suspend fun swipe() = withContext(SpiralPostsMainThread) {
            root.reached()
            provider.performAction(last, AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT, anyElement)
        }
        suspend fun focus() = withContext(SpiralPostsMainThread) { provider.inner.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.text?.toString() }
        val focusBefore = heard.ofType(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED).size
        assertThat(swipe()).isTrue()
        delay(1_000)
        assertThat(focus()).isEqualTo("End last")
        assertThat(swipe()).isFalse()
        delay(500)
        assertThat(focus()).isEqualTo("End last")
        assertThat(heard.ofType(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED).drop(focusBefore).map { it.second }).isEmpty()
    }

    /**
     * A finger on the post's padding (the review of hardening 13, 3) leaves the reader's focus where it is: on «Vote», not cleared by
     * the touch; on «Vote» itself, the touch is told again.
     */
    @Test
    fun aFingerOnThePostsPaddingLeavesTheReadersFocus() = withTalkBack {
        mount(
            """
            export default function App() {
              return <div style={{ padding: 40 }}><button style={{ width: 200, height: 80 }}>Vote</button></div>;
            }
            """.trimIndent(),
        )
        val provider = provider() as SpiralPostNodeProvider
        withTimeout(5.seconds) { while (nodes(provider, "Vote").isEmpty()) delay(100) }
        val vote = idOf(provider, "Vote")
        awaitReaderEvents(provider, vote)
        suspend fun focus() = withContext(SpiralPostsMainThread) { provider.inner.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.text?.toString() }
        fun told() = heard.ofType(AccessibilityEvent.TYPE_VIEW_HOVER_ENTER).map { it.second }
        assertThat(focus()).isEqualTo("Vote")
        val before = told().size
        explore(10f, 10f, hold = 500)
        delay(300)
        Log.i("SpiralPostReader", "padding: hover enters told ${told().drop(before)}, focus ${focus()}")
        assertThat(focus()).isEqualTo("Vote")
        val onVote = told().size
        // «Vote»'s middle, in the view's pixels
        val middle = withContext(SpiralPostsMainThread) {
            val bounds = Rect().also(provider.inner.createAccessibilityNodeInfo(vote)!!::getBoundsInScreen)
            val view = IntArray(2).also(host!!.view::getLocationOnScreen)
            Log.i("SpiralPostReader", "vote $bounds, view at ${view.toList()} ${host!!.view.width}x${host!!.view.height} scroll ${host!!.view.scrollY}")
            bounds.exactCenterX() - view[0] to bounds.exactCenterY() - view[1]
        }
        explore(middle.first, middle.second, hold = 500)
        withTimeout(3.seconds) { while (told().size == onVote) delay(50) }
    }
}

private const val TALKBACK = "com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService"
