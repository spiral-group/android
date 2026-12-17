/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.tests.spiral.a11y

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import com.google.testing.junit.testparameterinjector.TestParameter
import com.google.testing.junit.testparameterinjector.TestParameterValuesProvider
import io.element.android.libraries.matrix.ui.media.contentvalidation.LocalEventContentValidationState
import io.element.android.libraries.matrix.ui.media.contentvalidation.NoopEventContentValidationCache
import io.element.android.tests.testutils.robolectric.RobolectricTestParameter
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/**
 * The accessibility rules A1–A8 ([a11yFindings]) on every day preview of `:tests:spiral-ui` ([SpiralPreviews]), Element's too:
 * a Spiral preview's known failures are in `a11y-exceptions.txt`, Element's in `a11y-exceptions-element.txt`. Day previews only,
 * as night draws the same tree; at font scale 1.0 and 2.0, or at the preview's own font scale when it sets one, and in its own
 * locale.
 *
 * The window is a phone's: the preview's width (360 dp by default) and its height (800 dp by default) at every font scale, so a
 * screen cut at 200 % on a phone is cut here too. Only a preview smaller than a phone, a component's sample, grows with the text,
 * up to a phone's height; and a sample that stacks a component's cases in one column ([StackedSamples]) gets a window tall enough
 * for all of them, as the app shows them in a scrolling list.
 *
 * Its cases run in three classes, [SpiralA11yTest0] to [SpiralA11yTest2], one JVM each (`-Pspiral.forks`, 3).
 *
 * `-Pspiral.a11yPackages=io.element.android.features.home.impl,…` (the lane gate: its modules' namespaces) checks only the previews
 * those modules declare. A known failure ([KnownFailure]) that names no finding fails here, one whose preview is gone fails
 * [SpiralA11yKnownFailuresTest].
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class SpiralA11yTest(
    val case: String,
) : RobolectricTestParameter() {
    @Test
    fun check() {
        assumeTrue("the lane's modules declare no preview", case != SpiralA11yCases.NONE)
        val (key, scaleText) = case.split("@")
        val fontScale = scaleText.toFloat()
        val preview = SpiralPreviews.byKey.getValue(key)
        val info = preview.previewInfo
        val width = info.widthDp.takeIf { it > 0 } ?: PHONE_WIDTH_DP
        val height = when {
            StackedSamples.isStacked(preview) -> StackedSamples.STACKED_HEIGHT_DP
            info.heightDp <= 0 -> PHONE_HEIGHT_DP
            info.heightDp < PHONE_HEIGHT_DP -> minOf((info.heightDp * fontScale).toInt(), PHONE_HEIGHT_DP)
            else -> info.heightDp
        }
        // Android's order of qualifiers: the language before the sizes
        val locale = info.locale.takeIf { LOCALE_QUALIFIER.matches(it) }?.let { "$it-" }.orEmpty()
        RuntimeEnvironment.setQualifiers("+${locale}w${width}dp-h${height}dp")
        // The configuration's scale too, so that a view's text (AndroidView) grows as Compose's does
        RuntimeEnvironment.setFontScale(fontScale)
        runAndroidComposeUiTest<ComponentActivity> {
            setContent {
                CompositionLocalProvider(
                    LocalInspectionMode provides true,
                    LocalDensity provides Density(LocalDensity.current.density, fontScale),
                    LocalEventContentValidationState provides NoopEventContentValidationCache(),
                ) { preview() }
            }
            waitForIdle()
            val found = a11yFindings(cutsText = fontScale > 1f, isScreen = fillsWindow())
            val known = KnownFailure.all.filter { it.preview == key && it.fontScale == fontScale }
            val unexpected = found.filter { f -> known.none { it.matches(f) } }
            // A finding a screen has twice (two like buttons, each too small) is listed twice: each line names one of them
            val unmatched = known.groupBy { it.key }.values.filter { same -> found.count { same.first().matches(it) } != same.size }.flatten()
            dump(key, fontScale, unexpected)
            if (unexpected.isNotEmpty() || unmatched.isNotEmpty()) {
                fail(
                    buildString {
                        append(case)
                        unexpected.forEach { append("\n  ${it.rule} «${it.label}» «${it.text}»: ${it.detail}") }
                        unmatched.forEach { append("\n  a known failure whose lines don't name as many findings: ${it.line}") }
                    }
                )
            }
        }
    }

    /**
     * With `-Pspiral.a11yDump=<file>`, the unexpected findings are appended to the file as known-failure lines with an empty reason,
     * Element's marked `element:`: what a reader turns into the lists after an upstream sync, never copied in unread.
     */
    private fun dump(key: String, fontScale: Float, findings: List<Finding>) {
        val file = System.getProperty("spiral.a11yDump")?.takeIf { it.isNotEmpty() } ?: return
        if (findings.isEmpty()) return
        val whose = if (SpiralPreviews.isSpirals(SpiralPreviews.byKey.getValue(key))) "spiral:" else "element:"
        val lines = findings.joinToString("") { f ->
            listOf(key, "$fontScale", f.rule, f.label, f.text, "").joinToString("|") { it.replace("\n", "\\n") }.let { "$whose$it\n" }
        }
        synchronized(SpiralA11yTest::class.java) { java.io.File(file).appendText(lines) }
    }

    private companion object {
        const val PHONE_WIDTH_DP = 360
        const val PHONE_HEIGHT_DP = 800
        val LOCALE_QUALIFIER = Regex("""[a-z]{2,3}(-r[A-Z]{2})?""")
    }
}

/**
 * `key@fontScale` of every case, sorted; with `-Pspiral.a11yPackages`, only those of the previews the named modules declare. Each of
 * [SHARDS] classes takes every [SHARDS]th of the sorted list, so that each case falls into exactly one, whatever JVM builds the list.
 */
object SpiralA11yCases {
    val all: List<String> by lazy {
        val packages = System.getProperty("spiral.a11yPackages")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
        SpiralPreviews.byKey
            .filterValues { packages == null || SpiralPreviews.declaredIn(it, packages) }
            .flatMap { (key, preview) -> SpiralPreviews.fontScales(preview).map { "$key@$it" } }
            .sorted()
    }

    const val NONE = "none"
    const val SHARDS = 3
}

/** The cases of one shard; [SpiralA11yCases.NONE] when it has none, as a parameter with no value fails the whole class. */
abstract class SpiralA11yShard(private val shard: Int) : TestParameterValuesProvider() {
    override fun provideValues(context: Context): List<String> =
        SpiralA11yCases.all.filterIndexed { i, _ -> i % SpiralA11yCases.SHARDS == shard }.ifEmpty { listOf(SpiralA11yCases.NONE) }
}

object SpiralA11yShard0 : SpiralA11yShard(0)

object SpiralA11yShard1 : SpiralA11yShard(1)

object SpiralA11yShard2 : SpiralA11yShard(2)

@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpiralA11yTest0(@TestParameter(valuesProvider = SpiralA11yShard0::class) case: String) : SpiralA11yTest(case)

@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpiralA11yTest1(@TestParameter(valuesProvider = SpiralA11yShard1::class) case: String) : SpiralA11yTest(case)

@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpiralA11yTest2(@TestParameter(valuesProvider = SpiralA11yShard2::class) case: String) : SpiralA11yTest(case)
