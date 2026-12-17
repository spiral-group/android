/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import androidx.annotation.StringRes
import io.element.android.libraries.designsystem.spiral.Spark
import io.element.android.libraries.spiral.strings.SpiralStrings

internal enum class StartSlide(
    @StringRes val title: Int,
    @StringRes val subtitle: Int,
    val spark: Spark,
) {
    Privacy(
        title = SpiralStrings.screen_start_slide_privacy_title,
        subtitle = SpiralStrings.screen_start_slide_privacy_subtitle,
        spark = Spark.Shield,
    ),
    Calls(
        title = SpiralStrings.screen_start_slide_calls_title,
        subtitle = SpiralStrings.screen_start_slide_calls_subtitle,
        spark = Spark.Translate,
    ),
    Assistant(
        title = SpiralStrings.screen_start_slide_assistant_title,
        subtitle = SpiralStrings.screen_start_slide_assistant_subtitle,
        spark = Spark.Point,
    ),
    Games(
        title = SpiralStrings.screen_start_slide_games_title,
        subtitle = SpiralStrings.screen_start_slide_games_subtitle,
        spark = Spark.Joy,
    ),
}
