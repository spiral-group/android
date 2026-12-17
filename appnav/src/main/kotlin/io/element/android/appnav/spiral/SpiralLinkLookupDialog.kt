/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** A modal «Loading…» only when the server takes more than half a second, so a quick answer shows nothing. */
@Composable
fun SpiralLinkLookupDialog(lookup: SpiralLinkLookup) {
    val isRunning by lookup.isRunning.collectAsState()
    if (!isRunning) return
    var isShown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(DIALOG_DELAY)
        isShown = true
    }
    if (isShown) {
        ProgressDialog(
            text = stringResource(CommonStrings.common_loading),
            showCancelButton = true,
            onDismissRequest = lookup::cancel,
        )
    }
}

private val DIALOG_DELAY = 500.milliseconds
