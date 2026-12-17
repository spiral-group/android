/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.posts

import androidx.compose.foundation.focusGroup
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.bumble.appyx.core.node.Node
import io.element.android.features.spiralpost.api.SpiralPostTimeline
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

/**
 * A timeline screen's live posts (W9 § 4.1, § 4.5.7, § 4.5.11): one per node (room, thread, pinned), covered while another screen is over
 * it, a flow above it shows the media viewer over it ([overlaysCovering]) or the app is away, closed with the node, so no post outlives the
 * timeline it ran in.
 */
internal fun Node.spiralPostTimeline(factory: SpiralPostTimeline.Factory): SpiralPostTimeline {
    val timeline = factory.create(SpiralPostTimeline.Cap.Phone)
    val cover = SpiralPostCoverState(timeline::setCovered)
    lifecycle.addObserver(object : DefaultLifecycleObserver {
        override fun onCreate(owner: LifecycleOwner) {
            overlaysCovering(this@spiralPostTimeline).onEach(cover::overlaid).launchIn(lifecycleScope)
        }

        override fun onStart(owner: LifecycleOwner) = cover.started(true)

        override fun onStop(owner: LifecycleOwner) = cover.started(false)

        override fun onDestroy(owner: LifecycleOwner) = timeline.close()
    })
    return timeline
}

/**
 * The screen's own content while a post is open full screen over it (W9 § 4.8): out of a screen reader's and a keyboard's reach, as out of
 * sight, so nothing typed or said can land in the room under the viewer.
 */
internal fun Modifier.underPostViewer(isViewerOpen: Boolean): Modifier = if (isViewerOpen) {
    clearAndSetSemantics {}
        .focusProperties {
            canFocus = false
            onEnter = { cancelFocusChange() }
        }
        .focusGroup()
} else {
    this
}
