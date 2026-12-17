/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.timeline.item.event

import io.element.android.libraries.matrix.api.core.SendHandle
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.TimelineItemDebugInfo
import io.element.android.libraries.matrix.api.timeline.item.event.SendHandleProvider
import io.element.android.libraries.matrix.api.timeline.item.event.TimelineItemDebugInfoProvider

/**
 * One set of providers per event of a timeline, so that an event the SDK sends again equals the one before (A15 § 10.2): a receipt that
 * moves or an event re-sent unchanged then remakes no row. Each mapping points the event's set at the SDK's latest lazy provider [L], and
 * the same instances are handed out every time, so a row made from an earlier mapping still reads the event's current send handle and
 * debug info. The shield is no provider: the mapper reads it with each mapping, as a value of the event.
 *
 * A set lives as long as its event is in the timeline: [retainOnly] drops the ones that left, [clear] all of them when the timeline closes.
 * A row still on screen keeps its own set alive until it goes, as it kept the SDK's provider before.
 */
class StableEventProviders<L : Any>(
    private val readDebugInfo: (L) -> TimelineItemDebugInfo,
    private val readSendHandle: (L) -> SendHandle?,
) {
    inner class Providers internal constructor(lazyProvider: L) {
        @Volatile
        internal var lazyProvider: L = lazyProvider

        val debugInfo = TimelineItemDebugInfoProvider { readDebugInfo(this.lazyProvider) }
        val sendHandle = SendHandleProvider { readSendHandle(this.lazyProvider) }
    }

    private val providers = HashMap<UniqueId, Providers>()

    /** The number of events with a set. */
    val size: Int get() = synchronized(providers) { providers.size }

    /** The set of the event [uniqueId], made or kept, now reading [lazyProvider]. */
    fun pointAt(uniqueId: UniqueId, lazyProvider: L): Providers = synchronized(providers) {
        providers.getOrPut(uniqueId) { Providers(lazyProvider) }.also { it.lazyProvider = lazyProvider }
    }

    /**
     * Keeps the sets of the events in [items] only: the timeline after a batch of diffs. Every event there was mapped through [pointAt], so
     * there is a set for each, and more sets than events means some left: a set of ids is made only then, not on every receipt.
     */
    fun retainOnly(items: List<MatrixTimelineItem>) = synchronized(providers) {
        val events = items.count { it is MatrixTimelineItem.Event }
        if (providers.size > events) {
            val ids = items.mapNotNullTo(HashSet(events)) { (it as? MatrixTimelineItem.Event)?.uniqueId }
            providers.keys.retainAll(ids)
        }
    }

    fun clear() = synchronized(providers) { providers.clear() }
}
