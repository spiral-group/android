/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.element.android.features.spiralcall.core.TrackSource
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.transport.CallVideo
import io.element.android.features.spiralcall.impl.transport.CallVideoView

/**
 * The picture of [source] in call [id], fetched by [videoOf] each time it comes on screen: a camera turned off leaves the
 * screen, and turned on again fetches its video anew. A camera fills its frame, a shared screen fits it whole (W7 § 9).
 */
@Composable
internal fun SessionVideo(
    id: String?,
    source: VideoSource,
    look: VideoLook,
    modifier: Modifier = Modifier,
    videoOf: suspend (callId: String, source: VideoSource) -> CallVideo?,
) {
    val fetch by rememberUpdatedState(videoOf)
    val video by produceState<CallVideo?>(null, id, source) { value = id?.let { fetch(it, source) } }
    val fill = source.source != TrackSource.SCREEN_SHARE_VIDEO
    if (look.meanwhile == null) {
        video?.let { CallVideoView(it, mirror = look.mirror, fill = fill, modifier = modifier, isOverlay = look.inFrame) }
    } else {
        var isHere by remember(video) { mutableStateOf(false) }
        Box(modifier, propagateMinConstraints = true) {
            video?.let { CallVideoView(it, mirror = look.mirror, fill = fill, isOverlay = look.inFrame, onFirstFrame = { isHere = true }) }
            if (!isHere) look.meanwhile.invoke()
        }
    }
}
