/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.transport

import io.livekit.android.renderer.SurfaceViewRenderer
import io.livekit.android.renderer.TextureViewRenderer
import io.livekit.android.room.track.VideoTrack
import livekit.org.webrtc.VideoSink

/**
 * A video to draw (W7 § 4.10, § 9): one track of the call's room, ours or a peer's. Opaque above the transport: a renderer is
 * readied for the room ([initRenderer], [initTextureRenderer]), then joins the track ([addSink]) and leaves it ([removeSink]).
 */
class CallVideo internal constructor(
    internal val initRenderer: (SurfaceViewRenderer) -> Unit,
    internal val initTextureRenderer: (TextureViewRenderer) -> Unit,
    internal val addSink: (VideoSink) -> Unit,
    internal val removeSink: (VideoSink) -> Unit,
) {
    internal constructor(
        track: VideoTrack,
        initRenderer: (SurfaceViewRenderer) -> Unit,
        initTextureRenderer: (TextureViewRenderer) -> Unit,
    ) : this(initRenderer, initTextureRenderer, track::addRenderer, track::removeRenderer)
}
