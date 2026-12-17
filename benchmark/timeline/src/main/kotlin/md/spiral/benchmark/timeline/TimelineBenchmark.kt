/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package md.spiral.benchmark.timeline

import android.content.Intent
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMacrobenchmarkApi
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

internal const val PACKAGE = "md.spiral.messenger.dev.benchmark"
internal const val MAIN_ACTIVITY_CLASS = "io.element.android.x.MainActivity"
private const val TIMEOUT_MS = 20_000L

/**
 * `-e spiral.compiled yes`: the app is compiled already (`cmd package compile -m speed-profile -f <package>`, after its first start
 * installed the profile), and is left as it is. For a phone whose system keeps a broadcast from an app that isn't running, as
 * HyperOS does: `Partial()` asks profileinstaller by one, and fails there.
 */
@OptIn(ExperimentalMacrobenchmarkApi::class)
private val compilation: CompilationMode
    get() = if (InstrumentationRegistry.getArguments().getString("spiral.compiled") == "yes") CompilationMode.Ignore() else CompilationMode.Partial()

/** Ten, or `-e spiral.iterations <n>`: a slow phone takes over a minute for each. */
private val iterations: Int
    get() = InstrumentationRegistry.getArguments().getString("spiral.iterations")?.toInt() ?: 10

/** The room the seed made with 500 events (W3 § 18's mix): its name in the chat list. */
private const val ROOM_500 = "Bench R500"

/** A room of texts with an interactive post after every fourth: the catalogue's templates, running in their rows. */
private const val ROOM_POSTS = "Bench Posts"
private const val TIMELINE = "timeline"
private const val FEED = "spiral_feed-list"
private val ANIMATION_SCALES = listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")

/**
 * W3 § 18's scenarios that need nothing new from the server during the run: G1 and G2 (fling), G6 (open a room, warm and cold).
 * The account is signed in by hand once, and the room opened and scrolled to its start once before, so that its events are in the
 * SDK's store (BASELINE.md, How).
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class TimelineBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    private val shell = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val savedScales = mutableMapOf<String, String>()

    /** Whether this test's process has run its scenario once unmeasured (see [warmUp]). */
    private var warmedUp = false

    /**
     * The system's default animation scales, as a phone has them: the emulators' scripts set them to 0 (emu.py prepare), and a room
     * opens with an animation that a scale of 0 skips. Set before Macrobenchmark starts the app, and put back after.
     */
    @Before
    fun defaultAnimationScales() {
        ANIMATION_SCALES.forEach { name ->
            savedScales[name] = shell.executeShellCommand("settings get global $name").trim()
            shell.executeShellCommand("settings put global $name 1.0")
            check(shell.executeShellCommand("settings get global $name").trim() == "1.0") { "$name isn't 1.0" }
        }
    }

    @After
    fun restoreAnimationScales() {
        savedScales.forEach { (name, value) ->
            shell.executeShellCommand(if (value == "null") "settings delete global $name" else "settings put global $name $value")
        }
    }

    /** G6 warm: the process lives, the chat list is on screen; from the tap on the room until it has settled. */
    @Test
    fun openRoomWarm() = openRoom(coldProcess = false)

    /** G6 cold: the same in a process started for this iteration, so the room is opened for the first time in it. */
    @Test
    fun openRoomCold() = openRoom(coldProcess = true)

    /** G1: five screens up and down in an open room, warm. */
    @Test
    fun flingWarm() = fling(coldProcess = false)

    /** G2: the same in a process started for this iteration, the first pass over the rows. */
    @Test
    fun flingCold() = fling(coldProcess = true)

    /** The same flings through a chat with interactive posts, warm. */
    @Test
    fun flingPostsWarm() = fling(coldProcess = false, room = ROOM_POSTS)

    /** The same in a process started for this iteration, so every post starts for the first time in it. */
    @Test
    fun flingPostsCold() = fling(coldProcess = true, room = ROOM_POSTS)

    /** The Feed's list, flung five screens down and up, warm. */
    @Test
    fun flingFeedWarm() = flingFeed(coldProcess = false)

    /** The same in a process started for this iteration. */
    @Test
    fun flingFeedCold() = flingFeed(coldProcess = true)

    // Not Macrobenchmark's StartupMode.COLD, which kills the process between the setup and the measured block: here only the tap or
    // the flings are measured, so a cold iteration kills the process at the start of its setup and starts it there.

    private fun openRoom(coldProcess: Boolean) = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(
            OpenRoomMetric(),
            TraceSectionMetric("Choreographer#doFrame%", TraceSectionMetric.Mode.Sum, label = "mainThreadFrames"),
            FrameTimingMetric(),
        ),
        iterations = iterations,
        startupMode = null,
        compilationMode = compilation,
        setupBlock = {
            if (!coldProcess) warmUp { openRoom(ROOM_500) }
            startAtChatList(coldProcess)
        },
    ) {
        openRoom(ROOM_500)
    }

    private fun fling(coldProcess: Boolean, room: String = ROOM_500) = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = iterations,
        startupMode = null,
        compilationMode = compilation,
        setupBlock = {
            if (!coldProcess) {
                warmUp {
                    openRoom(room)
                    flingFiveScreens()
                }
            }
            startAtChatList(coldProcess)
            openRoom(room)
        },
    ) {
        flingFiveScreens()
    }

    private fun flingFeed(coldProcess: Boolean) = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = iterations,
        startupMode = null,
        compilationMode = compilation,
        setupBlock = {
            if (!coldProcess) {
                warmUp {
                    openFeed()
                    flingFeedFiveScreens()
                }
            }
            startAtChatList(coldProcess)
            openFeed()
        },
    ) {
        flingFeedFiveScreens()
    }

    /**
     * A warm test's first iteration would be a cold one: CompilationMode.Partial kills the app while it installs the profile
     * (`Killing process` in the log, before the first setup). So the first setup runs the scenario once in the new process, unmeasured.
     */
    private fun MacrobenchmarkScope.warmUp(scenario: MacrobenchmarkScope.() -> Unit) {
        if (warmedUp) return
        startAtChatList(coldProcess = false)
        scenario()
        warmedUp = true
    }

    private fun MacrobenchmarkScope.flingFiveScreens() {
        repeat(5) { fling(TIMELINE, Direction.UP) }
        repeat(5) { fling(TIMELINE, Direction.DOWN) }
        device.waitForIdle()
    }

    private fun MacrobenchmarkScope.flingFeedFiveScreens() {
        repeat(5) { fling(FEED, Direction.DOWN) }
        repeat(5) { fling(FEED, Direction.UP) }
        device.waitForIdle()
    }

    private fun MacrobenchmarkScope.openFeed() {
        val tab = device.wait(Until.findObject(By.res("home_tab_feed")), TIMEOUT_MS) ?: error("no Feed tab")
        tab.click()
        check(device.wait(Until.hasObject(By.res("spiral_feed-post")), TIMEOUT_MS) == true) { "the Feed showed no post" }
        device.waitForIdle()
    }

    /** The list is looked up for each fling: with animations on, the node found before one goes stale while the room recomposes. */
    private fun MacrobenchmarkScope.fling(tag: String, direction: Direction, attempt: Int = 1) {
        val list = device.wait(Until.findObject(By.res(tag)), TIMEOUT_MS) ?: error("no $tag on screen")
        try {
            list.setGestureMargin(device.displayWidth / 5)
            list.fling(direction)
        } catch (e: StaleObjectException) {
            // Stale before the gesture began (the node is read for its bounds first), so nothing was flung yet
            if (attempt == 3) throw e
            fling(tag, direction, attempt + 1)
        }
    }

    private fun MacrobenchmarkScope.startAtChatList(coldProcess: Boolean) {
        if (coldProcess) killProcess()
        pressHome()
        // By its component: on API 37 `am start` resolves no launcher intent that names only the package (Activity not started,
        // unable to resolve Intent), the debug build's neither
        startActivityAndWait(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(PACKAGE, MAIN_ACTIVITY_CLASS))
        // A warm start comes back to the room the last iteration left open
        if (device.wait(Until.hasObject(By.res("timeline")), 1_000L) == true) device.pressBack()
        check(device.wait(Until.hasObject(By.res("home_tab_chats")), TIMEOUT_MS) == true) { "the chat list didn't come" }
    }

    private fun MacrobenchmarkScope.openRoom(name: String) {
        val row = device.wait(Until.findObject(By.descStartsWith(name)), TIMEOUT_MS) ?: error("no \"$name\" in the chat list")
        row.click()
        check(device.wait(Until.hasObject(By.res("message_bubble")), TIMEOUT_MS) == true) { "\"$name\" showed no message" }
        device.waitForIdle()
    }
}
