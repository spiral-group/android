/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

/**
 * How a picture is drawn: [mirror]ed (our own front camera), and [inFrame]: in a rounded frame beside or over other pictures
 * (our own small one over the peer's, a group's tiles), which only a TextureView clips and keeps in order (CallVideoView).
 */
data class VideoLook(val mirror: Boolean, val inFrame: Boolean)
