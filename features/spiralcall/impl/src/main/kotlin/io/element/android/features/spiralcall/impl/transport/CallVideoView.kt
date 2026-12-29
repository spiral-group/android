/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.transport

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import io.livekit.android.renderer.SurfaceViewRenderer
import io.livekit.android.renderer.TextureViewRenderer
import kotlinx.coroutines.CompletableDeferred
import livekit.org.webrtc.RendererCommon
import livekit.org.webrtc.VideoSink

/**
 * Draws [video]: our own front camera [mirror]ed, a camera filling its frame ([fill]), a screen fitting it. The renderer is
 * released when it leaves the screen (W7 § 10.4). [isOverlay]: a small picture over another one, our own over the peer's.
 * The big picture is a SurfaceView, whose surface the window composes outside the view tree; the small one is a TextureView,
 * drawn inside it: above the big one (two SurfaceViews let the one made last cover the other, and our picture vanished
 * under the peer's) and clipped to its rounded corners, which a SurfaceView ignores.
 *
 * One view per video: the renderer joins the track once, when made, and leaves it when the view goes or another video takes
 * its place (LiveKit keeps every sink it is given, so adding it at each update drew the track once more each time).
 */
@Composable
fun CallVideoView(
    video: CallVideo,
    mirror: Boolean,
    fill: Boolean,
    modifier: Modifier = Modifier,
    isOverlay: Boolean = false,
    onFirstFrame: (() -> Unit)? = null,
) {
    onFirstFrame?.let { FirstFrame(video, it) }
    val scaling = if (fill) RendererCommon.ScalingType.SCALE_ASPECT_FILL else RendererCommon.ScalingType.SCALE_ASPECT_FIT
    key(video, isOverlay) {
        if (isOverlay) {
            AndroidView(
                factory = { context ->
                    TextureViewRenderer(context).also { renderer ->
                        video.initTextureRenderer(renderer)
                        video.addSink(renderer)
                    }
                },
                update = { renderer ->
                    renderer.setMirror(mirror)
                    renderer.setScalingType(scaling)
                },
                onRelease = { renderer -> release(video, renderer, renderer::release) },
                modifier = modifier,
            )
        } else {
            AndroidView(
                factory = { context ->
                    SurfaceViewRenderer(context).also { renderer ->
                        video.initRenderer(renderer)
                        renderer.setEnableHardwareScaler(true)
                        video.addSink(renderer)
                    }
                },
                update = { renderer ->
                    renderer.setMirror(mirror)
                    renderer.setScalingType(scaling)
                },
                onRelease = { renderer -> release(video, renderer, renderer::release) },
                modifier = modifier,
            )
        }
    }
}

/** A track can be there with no picture yet: its camera still starts, or its key is on the way. Listened to until the first frame only. */
@Composable
private fun FirstFrame(video: CallVideo, onFirstFrame: () -> Unit) {
    val tell by rememberUpdatedState(onFirstFrame)
    LaunchedEffect(video) {
        val frame = CompletableDeferred<Unit>()
        val sink = VideoSink { frame.complete(Unit) }
        video.addSink(sink)
        try {
            frame.await()
        } finally {
            video.removeSink(sink)
        }
        tell()
    }
}

private fun release(video: CallVideo, sink: VideoSink, releaseRenderer: () -> Unit) {
    video.removeSink(sink)
    releaseRenderer()
}
