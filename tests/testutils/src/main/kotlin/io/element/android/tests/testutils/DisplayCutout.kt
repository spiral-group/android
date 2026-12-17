/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.testutils

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Gives the content set under test a display cutout of [px] on its left side, and nothing else: a phone with a camera hole, turned to
 * landscape. Compose's `WindowInsets.displayCutout` reads it; the system bars stay at none.
 */
@OptIn(ExperimentalTestApi::class)
fun <A : ComponentActivity> AndroidComposeUiTest<A>.giveLeftDisplayCutout(px: Int) {
    runOnUiThread {
        val composeView = activity!!.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(px, 0, 0, 0))
            .build()
        ViewCompat.dispatchApplyWindowInsets(composeView, insets)
    }
    waitForIdle()
}
