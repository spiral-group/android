/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package md.spiral.benchmark.timeline

import android.content.Intent
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

private const val STARTUP_ITERATIONS = 10
private const val STARTUP_TIMEOUT_MS = 20_000L

/**
 * A cold start's time to the first frame (TTID) and to the first screen's content (TTFD: the chats' rows or the start screen, where the
 * app calls `reportFullyDrawn`), cold-start-research.md § 5 row 7. It measures the app as it is on the device, signed in or not: sign
 * the `benchmark` build in by hand, or leave it signed out, before the run; the JSON says which by the test's name only, so keep the
 * runs apart. `Partial()` is what a Play install has (the libraries' profiles), `None()` the floor.
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    private val shell = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val savedScales = mutableMapOf<String, String>()

    /** The system's default animation scales, as a phone has them (see TimelineBenchmark), and put back after. */
    @Before
    fun defaultAnimationScales() {
        listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale").forEach { name ->
            savedScales[name] = shell.executeShellCommand("settings get global $name").trim()
            shell.executeShellCommand("settings put global $name 1.0")
        }
    }

    @After
    fun restoreAnimationScales() {
        savedScales.forEach { (name, value) ->
            shell.executeShellCommand(if (value == "null") "settings delete global $name" else "settings put global $name $value")
        }
    }

    @Test
    fun coldStartPartial() = coldStart(CompilationMode.Partial())

    @Test
    fun coldStartNone() = coldStart(CompilationMode.None())

    private fun coldStart(compilationMode: CompilationMode) = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        iterations = STARTUP_ITERATIONS,
        startupMode = StartupMode.COLD,
        compilationMode = compilationMode,
        setupBlock = { pressHome() },
    ) {
        startActivityAndWait(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(PACKAGE, MAIN_ACTIVITY_CLASS))
        val first = device.wait(Until.findObject(By.res(Pattern.compile("home_tab_chats|spiral_start-sign_in"))), STARTUP_TIMEOUT_MS)
        checkNotNull(first) { "neither the chats nor the start screen came" }
        device.waitForIdle()
    }
}
