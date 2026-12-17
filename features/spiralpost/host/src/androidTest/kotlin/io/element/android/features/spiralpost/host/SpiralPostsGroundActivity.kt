/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.SurfaceView
import android.widget.FrameLayout

/** A window with one SurfaceView below it, as a post's row has (`SpiralPostRowView`), for the test of the slot's ground. */
class SpiralPostsGroundActivity : Activity() {
    lateinit var surface: SurfaceView
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        surface = SurfaceView(this)
        setContentView(FrameLayout(this).apply { addView(surface, FrameLayout.LayoutParams(SIZE, SIZE, Gravity.CENTER)) })
    }

    companion object {
        const val SIZE = 400
    }
}
