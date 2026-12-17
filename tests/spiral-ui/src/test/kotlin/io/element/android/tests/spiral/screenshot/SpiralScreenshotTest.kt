/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:Suppress("DEPRECATION")

package io.element.android.tests.spiral.screenshot

import android.content.res.Configuration
import android.os.LocaleList
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.cash.paparazzi.TestName
import com.android.resources.NightMode
import com.android.resources.ScreenOrientation
import com.google.testing.junit.testparameterinjector.TestParameter
import com.google.testing.junit.testparameterinjector.TestParameterInjector
import com.google.testing.junit.testparameterinjector.TestParameterValuesProvider
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.matrix.ui.media.contentvalidation.LocalEventContentValidationState
import io.element.android.libraries.matrix.ui.media.contentvalidation.NoopEventContentValidationCache
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import sergio.sastre.composable.preview.scanner.android.AndroidComposablePreviewScanner
import sergio.sastre.composable.preview.scanner.android.AndroidPreviewInfo
import sergio.sastre.composable.preview.scanner.core.preview.ComposablePreview
import java.util.Locale

/** How a preview is drawn. [night] says whether night previews are drawn too. */
enum class Variant(
    val fontScale: Float = 1f,
    val rtl: Boolean = false,
    val widthDp: Int? = null,
    val locale: String = "en",
    val night: Boolean = false,
) {
    Base(night = true),
    Fs200(fontScale = 2f),
    Rtl(rtl = true, locale = "fa"),
    W320(widthDp = 320, fontScale = 1.3f),
    Uk(locale = "uk"),
}

data class Case(val preview: ComposablePreview<AndroidPreviewInfo>, val variant: Variant) {
    val isNight = preview.previewInfo.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    override fun toString() = listOfNotNull(
        preview.methodName,
        preview.previewInfo.name.ifEmpty { null },
        preview.previewIndex?.toString(),
        variant.name
    ).joinToString("_")
}

/**
 * The previews whose name starts with one of `-Pspiral.preview` (comma separated), in each of `-Pspiral.variants`.
 * Without a name nothing is drawn: upstream has 3,000 previews, and Spiral's references are recorded when its screens are
 * approved. Sorted by the preview's class and the case's name, so that every JVM cuts the same list into the same shards.
 */
object Cases {
    val all: List<Case> by lazy {
        val names = System.getProperty("spiral.preview").orEmpty().split(",").filter { it.isNotBlank() }
        if (names.isEmpty()) return@lazy emptyList()
        // Compose's font scale table, taken before any case draws (FontScales)
        FontScales.reset()
        val variants = System.getProperty("spiral.variants").orEmpty().ifBlank { "base" }.split(",")
            .flatMap { name -> if (name == "all") Variant.entries else Variant.entries.filter { it.name.equals(name, ignoreCase = true) } }
        AndroidComposablePreviewScanner()
            .scanPackageTrees("io.element.android")
            .getPreviews()
            .filter { preview -> names.any { preview.methodName.startsWith(it) } && !preview.methodName.endsWith("A11yPreview") }
            .flatMap { preview -> variants.map { Case(preview, it) } }
            .filter { !it.isNight || it.variant.night }
            .sortedWith(compareBy({ it.preview.declaringClass }, { it.toString() }))
    }

    /** One JUnit class per shard, as Gradle hands whole classes to its forks (round-robin over up to [SHARDS]): a third each. */
    const val SHARDS = 3
}

/**
 * The cases of one shard: every [Cases.SHARDS]th of the sorted list, so that each case falls into exactly one. A shard with none
 * (fewer cases than shards) has one `null`, skipped: a parameter with no value fails its whole class.
 */
abstract class ShardCases(private val shard: Int) : TestParameterValuesProvider() {
    override fun provideValues(context: Context): List<Case?> = Cases.all.filterIndexed { i, _ -> i % Cases.SHARDS == shard }.ifEmpty { listOf(null) }
}

object CaseProvider0 : ShardCases(0)

object CaseProvider1 : ShardCases(1)

object CaseProvider2 : ShardCases(2)

class SpiralScreenshotTest0(@TestParameter(valuesProvider = CaseProvider0::class) case: Case?) : SpiralScreenshotTest(case)

class SpiralScreenshotTest1(@TestParameter(valuesProvider = CaseProvider1::class) case: Case?) : SpiralScreenshotTest(case)

class SpiralScreenshotTest2(@TestParameter(valuesProvider = CaseProvider2::class) case: Case?) : SpiralScreenshotTest(case)

/** Draws one case against its reference; the shards above are its classes. */
@RunWith(TestParameterInjector::class)
abstract class SpiralScreenshotTest(
    private val shardCase: Case?,
) {
    private val case: Case get() = checkNotNull(shardCase)
    private val info get() = case.preview.previewInfo
    private val fontScale get() = case.variant.fontScale * info.fontScale

    @get:Rule
    val paparazzi = if (shardCase == null) {
        Paparazzi()
    } else {
        val device = DeviceConfig.NEXUS_5
        val pxPerDp = device.density.dpiValue / 160f
        Paparazzi(
            deviceConfig = device.copy(
                screenWidth = (case.variant.widthDp ?: info.widthDp.takeIf { it >= 0 })?.let { (it * pxPerDp).toInt() } ?: device.screenWidth,
                screenHeight = info.heightDp.takeIf { it >= 0 }?.let { (it * pxPerDp).toInt() } ?: device.screenHeight,
                nightMode = if (case.isNight) NightMode.NIGHT else NightMode.NOTNIGHT,
                orientation = if (info.device.contains("landscape")) ScreenOrientation.LANDSCAPE else ScreenOrientation.PORTRAIT,
                layoutDirection = if (case.variant.rtl) com.android.resources.LayoutDirection.RTL else com.android.resources.LayoutDirection.LTR,
                locale = case.variant.locale,
                fontScale = fontScale,
                softButtons = false,
            ),
            supportsRtl = case.variant.rtl,
            maxPercentDifference = 0.0,
        )
    }

    @Test
    fun snapshot() {
        assumeTrue("this shard has no case", shardCase != null)
        FontScales.reset()
        val locale = Locale.forLanguageTag(case.variant.locale)
        Locale.setDefault(locale)
        // The module too: several have a RootViewPreview.
        val module = case.preview.declaringClass.removePrefix("io.element.android.").split(".").take(2).joinToString("-")
        testName.set(paparazzi, TestName("spiral", "${module}_" + case.preview.methodName.removeSuffix("Preview"), case.toString().substringAfter("_")))
        paparazzi.snapshot {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalDensity provides Density(LocalDensity.current.density, fontScale),
                LocalLayoutDirection provides if (case.variant.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                LocalConfiguration provides Configuration().apply {
                    setLocales(LocaleList(locale))
                    uiMode = info.uiMode
                },
                LocalEventContentValidationState provides NoopEventContentValidationCache(),
            ) {
                ElementTheme {
                    Box(modifier = Modifier.background(ElementTheme.colors.bgCanvasDefault)) {
                        case.preview()
                    }
                }
            }
        }
    }

    private companion object {
        // Paparazzi names a picture after the test; the preview's name says more.
        val testName: java.lang.reflect.Field = Paparazzi::class.java.getDeclaredField("testName").apply { isAccessible = true }
    }
}
