/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight

/** Spark is a picture beside words that say the same, so it has no description of its own. */
@Composable
fun SparkImage(
    spark: Spark,
    modifier: Modifier = Modifier,
) {
    Image(
        painter = painterResource(spark.drawable),
        contentDescription = null,
        modifier = modifier,
    )
}

@PreviewsDayNight
@Composable
internal fun SparkImagePreview() = ElementPreview {
    Row {
        Spark.entries.forEach { SparkImage(spark = it, modifier = Modifier.size(64.dp)) }
    }
}
