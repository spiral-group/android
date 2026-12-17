/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.post

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.element.android.features.spiralpost.api.SpiralPostTimeline

/**
 * The post a template's page tries (I7 § 1.4, «The live card»): one timeline of its own, from [timelines], whose one slot is borrowed
 * within the phone's budget. It follows the page's lifecycle: paused (the app resigned, another screen over it) the post stops, resumed
 * it starts again on the same page, and the page gone it is closed. No picture of the last run is kept: the page shows the still.
 */
class CatalogLiveCard(timelines: SpiralPostTimeline.Factory) : DefaultLifecycleObserver {
    /** The timeline the page's post plays in, for `LocalSpiralPostTimeline`. */
    val timeline: SpiralPostTimeline = timelines.create(SpiralPostTimeline.Cap.One)

    override fun onResume(owner: LifecycleOwner) = timeline.setCovered(false)

    override fun onPause(owner: LifecycleOwner) = timeline.setCovered(true)

    override fun onDestroy(owner: LifecycleOwner) = timeline.close()
}
