/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.textcomposer

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Whether the composer offers its "+". False in an interactive post's generation thread opened over a room (I6 § 2.2 step 7): it attaches
 * nothing there, as iOS ignores a thread sheet's attachments (RFC:1834-1838).
 */
@Suppress("CompositionLocalAllowlist") // Set once by the thread's screen; a parameter would run through every upstream composer call
val LocalSpiralComposerAttaches = staticCompositionLocalOf { true }
